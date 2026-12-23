package app.kpoparchive

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ReviewDraft(val url: String, val platform: String, val media: List<ExtractedMedia>, val defaultXPhotoSize: String, val videoQuality: String)

private val Ink: Color @Composable get() = MaterialTheme.colorScheme.background
private val Panel: Color @Composable get() = MaterialTheme.colorScheme.surface
private val Mint: Color @Composable get() = MaterialTheme.colorScheme.primary
private val Muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val previewHttp = okhttp3.OkHttpClient()

class MainActivity : ComponentActivity() {
    private lateinit var dao: ArchiveDao
    private val posts = mutableStateListOf<PostEntity>()
    private val images = mutableStateListOf<ImageEntity>()
    private var toast by mutableStateOf<String?>(null)
    private var hasSession by mutableStateOf(false)
    private var cookiePlatform by mutableStateOf("youtube")
    private var reviewDraft by mutableStateOf<ReviewDraft?>(null)
    private var xPhotoSize by mutableStateOf("orig")
    private var videoQuality by mutableStateOf("best")
    private var themeMode by mutableStateOf("system")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dao = (application as ArchiveApp).db.dao()
        hasSession = SessionVault(this, cookiePlatform).hasCookies
        xPhotoSize = getSharedPreferences("settings", MODE_PRIVATE).getString("xPhotoSize", "orig") ?: "orig"
        videoQuality = getSharedPreferences("settings", MODE_PRIVATE).getString("videoQuality", "best") ?: "best"
        themeMode = getSharedPreferences("settings", MODE_PRIVATE).getString("themeMode", "system") ?: "system"
        if (savedInstanceState == null) consumeShare(intent)
        lifecycleScope.launch { dao.posts().collect { posts.clear(); posts.addAll(it) } }
        lifecycleScope.launch { dao.images().collect { images.clear(); images.addAll(it) } }
        setContent {
            BumeTheme(themeMode) {
                val dark = when (themeMode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
                SideEffect {
                    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                }
                ArchiveUi(posts, images, toast, ::submit, ::retry, ::togglePost, ::chooseDestination, ::importCookies, ::clearCookies, hasSession, ::clearToast, xPhotoSize, ::updateXPhotoSize, reviewDraft, ::confirmReview, ::dismissReview, cookiePlatform, ::selectCookiePlatform, videoQuality, ::updateVideoQuality, themeMode, ::updateThemeMode)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.updates.checkIfDue()
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); consumeShare(intent) }
    private fun clearToast() { toast = null }
    private fun consumeShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            (intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT))?.let { shared ->
                submit(shared, "MEDIA")
            }
        }
    }

    private val app get() = application as ArchiveApp

    private fun submit(text: String, mode: String, reviewOnly: Boolean = false) {
        val urls = UrlInputPolicy.extract(text)
        if (urls.isEmpty()) { toast = "Paste an X, Instagram, YouTube, or TikTok link first"; return }
        if (reviewOnly && urls.size > 1) { toast = "Review one link at a time."; return }
        val batch = java.util.UUID.randomUUID().toString()
        val requests = urls.mapNotNull { url ->
            runCatching { queuePost(url, mode, xPhotoSize, videoQuality, batch) }
                .onFailure { toast = it.message ?: "Invalid link" }.getOrNull()
        }
        if (requests.isEmpty()) return
        if (!reviewOnly) {
            enqueue(requests, skipped = urls.size - requests.size)
            return
        }
        lifecycleScope.launch {
            try {
                val request = requests.single()
                val media = withContext(Dispatchers.IO) { request.resolve(app) }
                val post = request.identified(media)
                reviewDraft = ReviewDraft(post.url, post.platform, media, post.xPhotoSize, post.videoQuality)
            } catch (error: Exception) { toast = error.message ?: "Unable to preview media" }
        }
    }

    private fun enqueue(requests: List<PostEntity>, reviewed: List<ExtractedMedia>? = null, skipped: Int = 0) {
        val application = app
        application.queueScope.launch {
            val message = try {
                val added = application.submitBatch(requests, reviewed)
                val omitted = requests.size - added + skipped
                when {
                    added == 0 -> "Already in the queue"
                    omitted > 0 -> "Queued $added · Skipped $omitted invalid or active links"
                    reviewed != null -> "Queued ${reviewed.size} selected"
                    else -> "Queued $added ${if (added == 1) "post" else "posts"}"
                }
            } catch (error: Exception) { error.message ?: "Could not queue downloads" }
            withContext(Dispatchers.Main) { if (!isDestroyed) toast = message }
        }
    }

    private fun updateXPhotoSize(size: String) {
        xPhotoSize = size
        getSharedPreferences("settings", MODE_PRIVATE).edit().putString("xPhotoSize", size).apply()
    }

    private fun updateVideoQuality(quality: String) {
        videoQuality = quality
        getSharedPreferences("settings", MODE_PRIVATE).edit().putString("videoQuality", quality).apply()
    }

    private fun updateThemeMode(mode: String) {
        themeMode = mode
        getSharedPreferences("settings", MODE_PRIVATE).edit().putString("themeMode", mode).apply()
    }

    private fun confirmReview(selectedIndices: Set<Int>, photoSizes: Map<Int, String>, quality: String) {
        val draft = reviewDraft ?: return
        val selectedMedia = draft.media.mapIndexedNotNull { index, item ->
            if (index !in selectedIndices) null
            else if (draft.platform == "X" && item.mediaType == "IMAGE") {
                item.copy(url = ImageQualityPolicy.photoUrlAtSize(item.url, photoSizes[index] ?: draft.defaultXPhotoSize))
            } else item
        }
        if (selectedMedia.isEmpty()) { toast = "Select at least one item to archive"; return }
        enqueue(listOf(PostEntity(url = draft.url, platform = draft.platform, xPhotoSize = draft.defaultXPhotoSize,
            videoQuality = quality)), selectedMedia)
        reviewDraft = null
    }

    private fun dismissReview() { reviewDraft = null }

    private fun retry(post: PostEntity) {
        app.queueScope.launch {
            if (dao.retryPost(post.id) > 0) app.enqueue()
        }
    }

    private fun togglePost(post: PostEntity) {
        app.queueScope.launch {
            if (post.status == "PAUSED") {
                if (dao.resume(post.id) > 0) app.enqueue()
            } else dao.pause(post.id)
        }
    }

    private fun chooseDestination(uri: android.net.Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Exception) { }
        getSharedPreferences("settings", MODE_PRIVATE).edit().putString("tree", uri.toString()).apply()
        toast = "Destination folder saved for future downloads."
    }

    private fun importCookies(uri: android.net.Uri) {
        val service = cookiePlatform
        val vault = SessionVault(this, service)
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { input ->
                        val content = input.readBytes()
                        require(content.size <= 2_000_000) { "Cookie file is unexpectedly large" }
                        content
                    } ?: throw IllegalStateException("Could not read the selected cookie file")
                }
                withContext(Dispatchers.IO) { try { vault.importNetscapeCookies(bytes) } finally { bytes.fill(0) } }
                if (cookiePlatform == service) hasSession = true
                toast = "$service cookies encrypted and imported. Retry the link."
            } catch (error: Exception) {
                toast = error.message ?: "Could not import $service cookies"
            }
        }
    }

    private fun clearCookies() {
        val vault = SessionVault(this, cookiePlatform)
        lifecycleScope.launch(Dispatchers.IO) { vault.clear() }
        hasSession = false
        toast = "$cookiePlatform cookies removed from this app."
    }

    private fun selectCookiePlatform(platform: String) {
        cookiePlatform = platform
        hasSession = SessionVault(this, platform).hasCookies
    }
}

@Composable
private fun ArchiveUi(
    posts: List<PostEntity>, images: List<ImageEntity>, message: String?,
    submit: (String, String, Boolean) -> Unit, retry: (PostEntity) -> Unit,
    togglePost: (PostEntity) -> Unit, selectFolder: (android.net.Uri) -> Unit,
    importCookies: (android.net.Uri) -> Unit, removeCookies: () -> Unit,
    hasCookies: Boolean, clearMessage: () -> Unit,
    xPhotoSize: String, setXPhotoSize: (String) -> Unit,
    reviewDraft: ReviewDraft?, confirmReview: (Set<Int>, Map<Int, String>, String) -> Unit, dismissReview: () -> Unit,
    cookiePlatform: String, selectCookiePlatform: (String) -> Unit,
    videoQuality: String, updateVideoQuality: (String) -> Unit,
    themeMode: String, updateThemeMode: (String) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var text by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf("MEDIA") }
    val postsById by remember(posts) { derivedStateOf { posts.associateBy { it.id } } }
    val queue by remember(posts) { derivedStateOf { orderedQueue(posts) } }
    val filesByPost by remember(images) { derivedStateOf { images.groupBy { it.postId } } }
    var cookieMenu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val updates = (context.applicationContext as ArchiveApp).updates
    val updateAvailable by updates.available.collectAsState()
    val snackbars = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbars.showSnackbar(it); clearMessage() } }
    var folderName by remember {
        mutableStateOf(context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
            .getString("tree", null)?.let { DocumentFile.fromTreeUri(context, android.net.Uri.parse(it))?.name } ?: "Downloads / BuMe Downloader")
    }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { selectFolder(it); folderName = DocumentFile.fromTreeUri(context, it)?.name ?: "Selected folder" }
    }
    val cookiePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(importCookies) }
    val switchTheme = { updateThemeMode(if (colors.background == BumePaper) "dark" else "light") }
    Scaffold(
        containerColor = Ink,
        snackbarHost = { SnackbarHost(snackbars) },
        bottomBar = {
            NavigationBar(containerColor = Panel, tonalElevation = 0.dp) {
                listOf("Collect", "Queue", "History", "Settings").forEachIndexed { index, label ->
                    NavigationBarItem(selected = tab == index, onClick = { tab = index },
                        icon = { Icon(when(index) { 0 -> Icons.Default.AddCircleOutline; 1 -> Icons.Default.Downloading; 2 -> Icons.Default.History; else -> Icons.Default.Settings }, label) },
                        label = { Text(label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = colors.primary, selectedTextColor = colors.primary,
                            indicatorColor = colors.primaryContainer, unselectedIconColor = Muted, unselectedTextColor = Muted))
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                Text(when (tab) { 0 -> "BuMe Downloader"; 1 -> "Queue"; 2 -> "History"; else -> "Settings" },
                    style = if (tab == 0) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp, modifier = Modifier.weight(1f))
                if (tab == 0 && updateAvailable) {
                    IconButton(onClick = { tab = 3 }) {
                        BadgedBox(badge = { Badge() }) {
                            Icon(Icons.Default.SystemUpdate, "Update available", tint = Mint)
                        }
                    }
                }
                ThemeSwitch(switchTheme)
            }
            when (tab) {
                0 -> LazyColumn(Modifier.fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                    item {
                        CollectForm(text, { text = it }, selected, { selected = it }, xPhotoSize, setXPhotoSize,
                            videoQuality, updateVideoQuality, submit)
                    }
                    item {
                        Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Recent downloads", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { tab = 1 }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                val active = queue.count { it.status == "PENDING" || it.status == "DOWNLOADING" }
                                Text(if (active > 0) "$active active" else "View all")
                                Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    if (posts.isEmpty()) item { Text("No downloads yet", color = Muted, modifier = Modifier.padding(vertical = 8.dp)) }
                    items(queue, key = { it.id }) { post -> PostCard(post, filesByPost[post.id].orEmpty().sortedBy { it.position }, retry, togglePost) }
                }
                1 -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (posts.isEmpty()) item { EmptyArchive("No queued downloads", "Add links from the Collect tab.", Icons.Default.Downloading) }
                    items(queue, key = { it.id }) { post -> PostCard(post, filesByPost[post.id].orEmpty().sortedBy { it.position }, retry, togglePost) }
                }
                2 -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val saved = images.filter { it.state == "COMPLETE" || it.state == "DUPLICATE" }
                    if (saved.isEmpty()) item { EmptyArchive("No saved files", "Completed downloads will appear here.", Icons.Default.Collections) }
                    items(saved, key = { it.id }) { media ->
                        Surface(color = Panel, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, colors.outlineVariant)) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(when { media.mediaType == "AUDIO" -> Icons.Default.MusicNote; media.mediaType.startsWith("VIDEO") -> Icons.Default.PlayCircle; else -> Icons.Default.Image }, null, tint = Mint)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(media.filename, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    postsById[media.postId]?.publicationLine()?.let {
                                        Text(it, fontSize = 12.sp, color = Muted)
                                    }
                                    Text("Queued " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(media.createdAt)), color = Muted, fontSize = 11.sp)
                                }
                                if (media.outputUri != null) IconButton(onClick = {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW).setData(android.net.Uri.parse(media.outputUri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                                }) { Icon(Icons.Default.OpenInNew, "Open saved file", tint = Muted, modifier = Modifier.size(18.dp)) }
                            }
                        }
                    }
                }
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    SettingsPanel("App updates") { UpdateSettings(updates) }
                    SettingsPanel("Theme") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (mode, label) ->
                                FilterChip(selected = themeMode == mode, onClick = { updateThemeMode(mode) }, label = { Text(label) })
                            }
                        }
                    }
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        val permission = android.Manifest.permission.POST_NOTIFICATIONS
                        var enabled by remember { mutableStateOf(context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
                        val prompt = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { enabled = it }
                        if (!enabled) SettingsPanel("Download notifications") {
                            Text("Show download progress while BuMe is in the background.", color = Muted, fontSize = 12.sp)
                            OutlinedButton(onClick = { prompt.launch(permission) }) { Text("Allow notifications") }
                        }
                    }
                    SettingsPanel("Save location") {
                        Text(folderName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text("Every photo, video, and audio track gets its own file.", color = Muted, fontSize = 12.sp)
                        OutlinedButton(onClick = { treePicker.launch(null) }) { Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Choose a folder") }
                    }
                    SettingsPanel("Download quality") {
                        Text("YouTube & TikTok", fontWeight = FontWeight.SemiBold)
                        VideoQualityMenu(videoQuality, updateVideoQuality)
                        XSizeMenu(xPhotoSize, setXPhotoSize)
                        Text("Instagram downloads public media without cookies. YouTube Audio keeps the original audio format.", color = Muted, fontSize = 12.sp)
                    }
                    SettingsPanel("Connected sessions") {
                        Box {
                            OutlinedButton(onClick = { cookieMenu = true }) { Text("Cookies: ${serviceName(cookiePlatform)} ▾") }
                            DropdownMenu(expanded = cookieMenu, onDismissRequest = { cookieMenu = false }) {
                                listOf("youtube", "tiktok").forEach { service -> DropdownMenuItem(text = { Text(serviceName(service)) }, onClick = { selectCookiePlatform(service); cookieMenu = false }) }
                            }
                        }
                        Text(if (hasCookies) "Session saved securely on this device." else "Optional sessions for YouTube and TikTok only.", color = Muted, fontSize = 12.sp)
                        OutlinedButton(onClick = { cookiePicker.launch(arrayOf("text/plain", "application/octet-stream", "*/*")) }) {
                            Icon(Icons.Default.Key, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (hasCookies) "Replace cookies.txt" else "Import cookies.txt")
                        }
                        if (hasCookies) TextButton(onClick = removeCookies) { Text("Forget this session", color = colors.error) }
                        Text("Import a Netscape cookies.txt export for the selected service. Files are encrypted on your device.", color = Muted, fontSize = 11.sp)
                    }
                    Text("BuMe · Bulk Media Downloader", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 12.dp))
                }
            }
        }
    }
    reviewDraft?.let { ReviewDialog(it, confirmReview, dismissReview) }
}

private fun serviceName(service: String): String = when(service) { "youtube" -> "YouTube"; "tiktok" -> "TikTok"; else -> error("Unsupported cookie service") }

@Composable
private fun CollectForm(
    text: String, changeText: (String) -> Unit, mode: String, selectMode: (String) -> Unit,
    xSize: String, selectSize: (String) -> Unit, quality: String, selectQuality: (String) -> Unit,
    submit: (String, String, Boolean) -> Unit,
) {
    val audio = mode == "YOUTUBE_AUDIO"
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val links = remember(text) { UrlInputPolicy.extract(text) }
    val platforms = remember(links) { mediaPlatforms(links) }
    val valid = links.isNotEmpty() && platforms.size == links.size &&
        (!audio || platforms.all { it == "YOUTUBE" })
    val invalid = text.isNotBlank() && !valid
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            for ((key, title) in listOf("MEDIA" to "Media", "YOUTUBE_AUDIO" to "Audio")) {
                val chosen = mode == key
                val tint = if (chosen) Mint else Muted
                Column(Modifier.weight(1f).selectable(chosen, role = Role.Tab, onClick = { selectMode(key) })) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center) {
                        Icon(if (key == "MEDIA") Icons.Default.PermMedia else Icons.Default.MusicNote,
                            null, tint = tint, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(title, color = if (chosen) colors.onBackground else Muted, fontSize = 16.sp,
                            fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium)
                    }
                    HorizontalDivider(thickness = 2.dp, color = if (chosen) Mint else colors.outlineVariant)
                }
            }
        }
        TextField(value = text, onValueChange = changeText, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(if (audio) "Paste YouTube links" else "Paste one or more links", color = Muted) },
            trailingIcon = {
                if (text.isEmpty()) IconButton(onClick = {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val value = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                    if (!value.isNullOrBlank()) changeText(value.toString())
                    else android.widget.Toast.makeText(context, "No text to paste", android.widget.Toast.LENGTH_SHORT).show()
                }) { Icon(Icons.Default.ContentPaste, "Paste links", tint = Mint) }
                else IconButton(onClick = { changeText("") }) { Icon(Icons.Default.Close, "Clear links", tint = Muted) }
            },
            shape = RoundedCornerShape(12.dp), minLines = 2, maxLines = 4, isError = invalid,
            keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
            colors = TextFieldDefaults.colors(focusedContainerColor = Panel, unfocusedContainerColor = Panel,
                errorContainerColor = Panel, unfocusedIndicatorColor = Color.Transparent,
                focusedIndicatorColor = Mint, cursorColor = Mint))
        when {
            invalid -> Text(if (audio) "Audio accepts YouTube links only." else "Use links from X, Instagram, YouTube or TikTok.",
                color = colors.error, style = MaterialTheme.typography.bodyMedium)
            audio -> Text("YouTube audio · Best available", color = Muted, fontSize = 12.sp)
            links.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (platform in listOf("X", "INSTAGRAM", "YOUTUBE", "TIKTOK")) {
                    SocialIcon(platform, Muted, 17)
                }
                Text("Mixed links supported", fontSize = 12.sp, color = Muted)
            }
            else -> {
                if (links.size > 1) Text("${links.size} links · Saved in order", color = Muted, fontSize = 12.sp)
                if (platforms.singleOrNull()?.startsWith("INSTAGRAM") == true) {
                    Text("Instagram · Best available", color = Muted, fontSize = 12.sp)
                }
                if ("X" in platforms) XSizeMenu(xSize, selectSize)
                if (platforms.any { it == "YOUTUBE" || it == "TIKTOK" }) VideoQualityMenu(quality, selectQuality)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (links.size <= 1) OutlinedButton(onClick = {
                focus.clearFocus()
                submit(text, mode, true)
            }, enabled = valid, shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.weight(0.39f).heightIn(min = 48.dp)) {
                Icon(Icons.Default.Tune, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Review")
            }
            Button(onClick = {
                focus.clearFocus()
                submit(text, mode, false)
                changeText("")
            }, enabled = valid, shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = BumeCrimson, contentColor = BumePaper),
                contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.weight(0.61f).heightIn(min = 48.dp)) {
                Icon(Icons.Default.Download, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (audio) "Download audio" else "Download all")
            }
        }
    }
}

@Composable
private fun ThemeSwitch(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(if (Ink == BumePaper) Icons.Default.DarkMode else Icons.Default.LightMode, "Switch appearance", tint = Muted)
    }
}

@Composable
private fun XSizeMenu(size: String, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("X photos · ${xSizeLabel(size)}")
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf("orig", "4096x4096", "large", "medium", "small").forEach { value ->
                DropdownMenuItem(text = { Text(xSizeLabel(value)) }, onClick = { select(value); expanded = false })
            }
        }
    }
}

@Composable
private fun EmptyArchive(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = Muted, modifier = Modifier.size(34.dp))
        Text(title, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun SettingsPanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(title, color = Mint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

private fun videoQualityLabel(quality: String): String = if (quality == "best") "Best available" else "Up to ${quality}p"

@Composable
private fun VideoQualityMenu(quality: String, selectQuality: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("Video · ${videoQualityLabel(quality)}")
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf("best", "1080", "720").forEach { option ->
                DropdownMenuItem(text = { Text(videoQualityLabel(option)) }, onClick = { selectQuality(option); expanded = false })
            }
        }
    }
}

private fun xSizeLabel(size: String): String = when (size) {
    "orig" -> "Original"
    "4096x4096" -> "Up to 4096 × 4096"
    else -> size.replaceFirstChar { it.uppercase() }
}

@Composable
private fun SocialIcon(mode: String, tint: Color, size: Int = 24) {
    val resource = when (mode) {
        "X" -> R.drawable.social_twitter
        "YOUTUBE", "YOUTUBE_AUDIO" -> R.drawable.social_youtube
        "TIKTOK" -> R.drawable.social_tiktok
        else -> R.drawable.social_instagram
    }
    Icon(painterResource(resource), contentDescription = null, tint = tint, modifier = Modifier.size(size.dp))
}

@Composable
private fun ReviewDialog(draft: ReviewDraft, confirm: (Set<Int>, Map<Int, String>, String) -> Unit, dismiss: () -> Unit) {
    var selected by remember(draft) { mutableStateOf(draft.media.indices.toSet()) }
    var photoSizes by remember(draft) { mutableStateOf(draft.media.indices.associateWith { draft.defaultXPhotoSize }) }
    var quality by remember(draft) { mutableStateOf(draft.videoQuality) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Review ${draft.media.size} item${if (draft.media.size == 1) "" else "s"}") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PostEntity(url = draft.url, platform = draft.platform).identified(draft.media).publicationLine()?.let {
                    Text(it, color = Muted, fontSize = 13.sp)
                }
                if (draft.platform in listOf("YOUTUBE", "TIKTOK")) {
                    VideoQualityMenu(quality, { quality = it })
                    Text("Quality is applied when the download starts. Dimensions below describe the reviewed source. Portrait quality uses the shorter edge.", color = Muted, fontSize = 11.sp)
                }
                draft.media.forEachIndexed { index, item ->
                    val displayItem = if (draft.platform == "X" && item.mediaType == "IMAGE") {
                        item.copy(url = ImageQualityPolicy.photoUrlAtSize(item.url, photoSizes[index] ?: draft.defaultXPhotoSize))
                    } else item
                    Surface(color = Panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().clickable {
                        selected = if (index in selected) selected - index else selected + index
                    }) {
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (item.mediaType.startsWith("VIDEO")) {
                                Box(Modifier.size(72.dp, 64.dp), contentAlignment = Alignment.Center) { Icon(Icons.Default.PlayCircle, null, tint = Mint, modifier = Modifier.size(36.dp)) }
                            } else if (item.mediaType == "AUDIO") {
                                Box(Modifier.size(72.dp, 64.dp), contentAlignment = Alignment.Center) { Icon(Icons.Default.MusicNote, null, tint = Mint, modifier = Modifier.size(36.dp)) }
                            } else PreviewThumbnail(displayItem)
                            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                Text("${index + 1}. ${item.mediaType}", fontWeight = FontWeight.Medium, fontSize = 12.sp)
                                Text(if (item.mediaType == "AUDIO") "${item.extension.uppercase()} · Original audio stream" else "${item.extension.uppercase()} · ${item.width.takeIf { it > 0 }?.let { "${it}×${item.height}" } ?: "dimensions unavailable"}", color = Muted, fontSize = 10.sp)
                                if (draft.platform == "X" && item.mediaType == "IMAGE") {
                                    var sizeMenuExpanded by remember(draft, index) { mutableStateOf(false) }
                                    Box {
                                        TextButton(onClick = { sizeMenuExpanded = true }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
                                            Text("Size: ${xSizeLabel(photoSizes[index] ?: draft.defaultXPhotoSize)} ▾", color = Mint, fontSize = 11.sp)
                                        }
                                        DropdownMenu(expanded = sizeMenuExpanded, onDismissRequest = { sizeMenuExpanded = false }) {
                                            listOf("orig", "4096x4096", "large", "medium", "small").forEach { size ->
                                                DropdownMenuItem(text = { Text(xSizeLabel(size)) }, onClick = {
                                                    photoSizes = photoSizes + (index to size)
                                                    sizeMenuExpanded = false
                                                })
                                            }
                                        }
                                    }
                                } else if (item.mediaType.startsWith("VIDEO")) {
                                    Text(if (draft.platform in listOf("YOUTUBE", "TIKTOK")) videoQualityLabel(quality) else "Video size from source", color = Muted, fontSize = 10.sp)
                                } else if (item.mediaType == "AUDIO") {
                                    Text("Best available audio", color = Muted, fontSize = 10.sp)
                                } else {
                                    Text("Best available size", color = Muted, fontSize = 10.sp)
                                }
                            }
                            Checkbox(checked = index in selected, onCheckedChange = { checked ->
                                selected = if (checked) selected + index else selected - index
                            })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { confirm(selected, photoSizes, quality) }) { Text("Download selected") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        containerColor = Ink,
    )
}

@Composable
private fun PreviewThumbnail(item: ExtractedMedia) {
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, item.url, item.headersJson) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val builder = okhttp3.Request.Builder().url(item.url).header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
                item.headersJson?.let { json ->
                    val headers = org.json.JSONObject(json)
                    headers.keys().forEach { key -> headers.optString(key).takeIf(String::isNotBlank)?.let { builder.header(key, it) } }
                }
                previewHttp.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) null else response.body?.byteStream()?.use { stream ->
                        val sample = maxOf(item.width / 256, item.height / 256, 1)
                        var sampleSize = 1
                        while (sampleSize * 2 <= sample) sampleSize *= 2
                        android.graphics.BitmapFactory.decodeStream(stream, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSize })
                    }
                }
            }.getOrNull()
        }
    }
    if (bitmap != null) Image(bitmap!!.asImageBitmap(), contentDescription = "Image preview", modifier = Modifier.size(72.dp, 64.dp), contentScale = ContentScale.Crop)
    else Box(Modifier.size(72.dp, 64.dp), contentAlignment = Alignment.Center) { Icon(Icons.Default.Image, null, tint = Muted) }
}

@Composable
private fun PostCard(post: PostEntity, items: List<ImageEntity>, retry: (PostEntity) -> Unit, togglePost: (PostEntity) -> Unit) {
    var expanded by rememberSaveable(post.id) { mutableStateOf(false) }
    val failed = post.status == "FAILED" || post.status == "PARTIAL"
    val color = if (failed) MaterialTheme.colorScheme.error else Mint
    val finished = items.count { it.state == "COMPLETE" || it.state == "DUPLICATE" }
    val percent = progressPercent(items)
    val label = when (post.status) {
        "DOWNLOADING" -> if (items.isEmpty()) "Preparing" else "Downloading"
        "PENDING" -> "Queued"
        "PARTIAL" -> "Incomplete"
        else -> post.status.lowercase().replaceFirstChar { it.uppercase() }
    }
    val source = when (post.platform) {
        "INSTAGRAM_REEL" -> "Reel"
        "INSTAGRAM" -> "Instagram"
        "YOUTUBE" -> "YouTube"
        "YOUTUBE_AUDIO" -> "YT Audio"
        "TIKTOK" -> "TikTok"
        else -> post.platform
    }
    val progressText = if (items.isEmpty() || post.status == "CANCELLED") label else "$label · $percent%"
    Surface(color = Ink) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.fillMaxWidth().clickable(onClickLabel = if (expanded) "Hide files" else "Show files") {
                expanded = !expanded
            }.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SocialIcon(post.platform, if (post.active) color else Muted, 19)
                    Spacer(Modifier.width(8.dp))
                    Text(post.author ?: source, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(progressText, color = if (failed || post.active) color else Muted, fontSize = 11.sp)
                    Spacer(Modifier.width(5.dp))
                    Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        if (expanded) "Collapse download" else "Expand download", tint = Muted, modifier = Modifier.size(19.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(post.shortLink(),
                        color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (items.isNotEmpty()) {
                        Spacer(Modifier.width(10.dp))
                        Text("$finished/${items.size} saved", fontSize = 11.sp, color = Muted)
                    }
                }
                val bar = Modifier.fillMaxWidth().height(if (post.active) 5.dp else 3.dp)
                if (post.status == "DOWNLOADING" && items.isEmpty()) LinearProgressIndicator(modifier = bar, color = color)
                else LinearProgressIndicator(progress = { percent / 100f }, modifier = bar, color = if (post.status == "COMPLETE") MaterialTheme.colorScheme.outline else color)
            }
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    post.publicationLine()?.let { Text(it, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp) }
                    Text(post.url, color = Muted, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    post.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    if (post.active) {
                    val app = LocalContext.current.applicationContext as ArchiveApp
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { togglePost(post) }) {
                            Icon(if (post.status == "PAUSED") Icons.Default.PlayArrow else Icons.Default.Pause, null)
                            Text(if (post.status == "PAUSED") "Resume" else "Pause")
                        }
                        TextButton(onClick = { app.cancelDownload(post.id) },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                            Icon(Icons.Default.Close, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Cancel")
                        }
                        }
                    } else if (failed) {
                        TextButton(onClick = { retry(post) }) {
                            Icon(Icons.Default.Refresh, null)
                            Text(if (items.isEmpty()) "Retry link" else "Retry failed files")
                        }
                    }
                    for (item in items) {
                        val (symbol, description) = when {
                            item.mediaType.startsWith("VIDEO") -> Icons.Default.PlayCircle to "Video"
                            item.mediaType == "AUDIO" -> Icons.Default.MusicNote to "Audio"
                            else -> Icons.Default.Image to "Photo"
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(symbol, description, tint = Mint, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(item.filename, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(6.dp))
                            Text(if (item.state == "DOWNLOADING") "${item.progress}%" else item.state.lowercase().replaceFirstChar { it.uppercase() },
                                color = if (item.state == "FAILED") MaterialTheme.colorScheme.error else Muted, fontSize = 11.sp)
                        }
                        if (item.state == "DOWNLOADING") {
                            if (item.progress == 0) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Mint)
                            else LinearProgressIndicator(progress = { item.progress / 100f }, modifier = Modifier.fillMaxWidth(), color = Mint)
                        }
                        item.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 11.sp) }
                    }
                }
            }
        }
    }
}
