package app.kpoparchive

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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

private data class ReviewDraft(val url: String, val platform: String, val instagramMode: String, val media: List<ExtractedMedia>, val defaultXPhotoSize: String, val videoQuality: String)
private data class SourceOption(val title: String, val mode: String, val subtitle: String)

private val Ink: Color @Composable get() = MaterialTheme.colorScheme.background
private val Panel: Color @Composable get() = MaterialTheme.colorScheme.surface
private val Mint: Color @Composable get() = MaterialTheme.colorScheme.primary
private val Muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val previewHttp = okhttp3.OkHttpClient()

class MainActivity : ComponentActivity() {
    private lateinit var dao: ArchiveDao
    private lateinit var cookieVault: InstagramCookieVault
    private val posts = mutableStateListOf<PostEntity>()
    private val images = mutableStateListOf<ImageEntity>()
    private var toast by mutableStateOf<String?>(null)
    private var hasInstagramCookies by mutableStateOf(false)
    private var cookiePlatform by mutableStateOf("instagram")
    private var reviewDraft by mutableStateOf<ReviewDraft?>(null)
    private var xPhotoSize by mutableStateOf("orig")
    private var videoQuality by mutableStateOf("best")
    private var themeMode by mutableStateOf("system")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dao = (application as ArchiveApp).db.dao()
        cookieVault = InstagramCookieVault(this)
        hasInstagramCookies = cookieVault.hasCookies
        xPhotoSize = getSharedPreferences("settings", MODE_PRIVATE).getString("xPhotoSize", "orig") ?: "orig"
        videoQuality = getSharedPreferences("settings", MODE_PRIVATE).getString("videoQuality", "best") ?: "best"
        themeMode = getSharedPreferences("settings", MODE_PRIVATE).getString("themeMode", "system") ?: "system"
        consumeShare(intent)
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
                ArchiveUi(posts, images, toast, ::submit, ::retry, ::togglePost, ::chooseDestination, ::importInstagramCookies, ::clearInstagramCookies, hasInstagramCookies, ::clearToast, xPhotoSize, ::updateXPhotoSize, reviewDraft, ::confirmReview, ::dismissReview, cookiePlatform, ::selectCookiePlatform, videoQuality, ::updateVideoQuality, themeMode, ::updateThemeMode)
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); consumeShare(intent) }
    private fun clearToast() { toast = null }
    private fun consumeShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            (intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT))?.let { shared ->
                window.decorView.post { submit(shared, "POST") }
            }
        }
    }

    private fun submit(text: String, instagramMode: String, reviewOnly: Boolean = false) {
        val urls = UrlInputPolicy.extract(text)
        if (urls.isEmpty()) { toast = "Paste an X, Instagram, YouTube, or TikTok link first"; return }
        if (reviewOnly && urls.size > 1) { toast = "Review mode accepts one post at a time; bulk archive supports multiple links."; return }
        val requestedQuality = videoQuality
        lifecycleScope.launch {
            var added = 0
            for (url in urls) try {
                val uri = runCatching { android.net.Uri.parse(url) }.getOrNull()
                    ?: throw ExtractionException("Enter a valid post or video URL")
                val host = uri.host?.lowercase()?.removePrefix("www.").orEmpty()
                val isInstagram = host == "instagram.com" || host.endsWith(".instagram.com")
                val isYouTube = host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
                val isYouTubeAudio = isYouTube && instagramMode == "YOUTUBE_AUDIO"
                require(instagramMode != "YOUTUBE_AUDIO" || isYouTube) { "YouTube Audio accepts a YouTube link. Paste a video or Shorts URL." }
                val isTikTok = host == "tiktok.com" || host.endsWith(".tiktok.com")
                val path = uri.path.orEmpty().lowercase()
                val pathIsReel = path.split('/').any { it == "reel" || it == "reels" }
                val isReel = isInstagram && (pathIsReel || (instagramMode == "REEL" && path.split('/').any { it == "p" || it == "tv" }))
                val platform = when { isReel -> "INSTAGRAM_REEL"; isInstagram -> "INSTAGRAM"; isYouTubeAudio -> "YOUTUBE_AUDIO"; isYouTube -> "YOUTUBE"; isTikTok -> "TIKTOK"; else -> "X" }
                if (dao.activePost(url, platform) != null) {
                    toast = "This post is already active in the queue"
                    continue
                }
                val media = withContext(Dispatchers.IO) {
                    val service = when { isInstagram -> "instagram"; isYouTube -> "youtube"; isTikTok -> "tiktok"; else -> null }
                    val temporaryCookies = service?.let { InstagramCookieVault(this@MainActivity, it).createTemporaryCookieFile() }
                    try { PostExtractor.extract(url, if (isReel) "REEL" else "POST", temporaryCookies?.absolutePath, xPhotoSize, videoQuality = requestedQuality, youtubeAudio = isYouTubeAudio) }
                    finally { temporaryCookies?.delete() }
                }
                if (reviewOnly) {
                    reviewDraft = ReviewDraft(url, platform, if (isReel) "REEL" else "POST", media, xPhotoSize, requestedQuality)
                    return@launch
                }
                queueResolvedPost(url, platform, media, requestedQuality)
                added++
            } catch (error: Exception) {
                toast = error.message ?: "Unable to extract this post"
            }
            if (added > 0) toast = "Queued $added post${if (added == 1) "" else "s"}"
        }
    }

    private suspend fun queueResolvedPost(url: String, platform: String, media: List<ExtractedMedia>, quality: String) {
        val postId = dao.addPost(PostEntity(url = url, platform = platform, videoQuality = if (platform in listOf("YOUTUBE", "TIKTOK")) quality else "best"))
        if (postId < 0) throw IllegalStateException("Could not create an archive entry for this post")
        val sourceStem = when (platform) {
            "X" -> "x-${Regex("(?:status|statuses)/(\\d+)").find(url)?.groupValues?.get(1) ?: postId}"
            "YOUTUBE" -> "youtube-$postId"
            "YOUTUBE_AUDIO" -> "youtube-audio-$postId"
            "TIKTOK" -> "tiktok-$postId"
            else -> "instagram-${Regex("/(?:p|reel|reels|tv)/([^/?]+)").find(url)?.groupValues?.get(1) ?: postId}"
        }
        val stem = "$sourceStem-$postId"
        val rows = media.mapIndexed { index, item -> ImageEntity(
            postId = postId,
            position = index,
            sourceUrl = item.url,
            filename = "$stem-${(index + 1).toString().padStart(2, '0')}.${item.extension}",
            mediaType = item.mediaType,
            requestHeadersJson = item.headersJson,
            audioSourceUrl = item.audioUrl,
            audioHeadersJson = item.audioHeadersJson,
        ) }
        dao.addImages(rows)
        (application as ArchiveApp).enqueue(postId)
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
        lifecycleScope.launch {
            try {
                queueResolvedPost(draft.url, draft.platform, selectedMedia, quality)
                toast = "Queued ${selectedMedia.size} selected item${if (selectedMedia.size == 1) "" else "s"}"
            } catch (error: Exception) { toast = error.message ?: "Unable to queue selected media" }
            reviewDraft = null
        }
    }

    private fun dismissReview() { reviewDraft = null }

    private fun retry(image: ImageEntity) {
        lifecycleScope.launch { dao.retry(image.id); (application as ArchiveApp).enqueue(image.postId); toast = "Retry queued" }
    }

    private fun togglePost(post: PostEntity) {
        lifecycleScope.launch {
            if (post.status == "PAUSED") { dao.postState(post.id, "PENDING"); (application as ArchiveApp).enqueue(post.id); toast = "Post resumed" }
            else { dao.postState(post.id, "PAUSED"); toast = "Post paused" }
        }
    }

    private fun chooseDestination(uri: android.net.Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Exception) { }
        getSharedPreferences("settings", MODE_PRIVATE).edit().putString("tree", uri.toString()).apply()
        toast = "Destination folder saved for future downloads."
    }

    private fun importInstagramCookies(uri: android.net.Uri) {
        val service = cookiePlatform
        val vault = InstagramCookieVault(this, service)
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { input ->
                        val content = input.readBytes()
                        require(content.size <= 2_000_000) { "Cookie file is unexpectedly large" }
                        content
                    } ?: throw IllegalStateException("Could not read the selected cookie file")
                }
                withContext(Dispatchers.IO) { vault.importNetscapeCookies(bytes); bytes.fill(0) }
                if (cookiePlatform == service) hasInstagramCookies = true
                toast = "$service cookies encrypted and imported. Retry the link."
            } catch (error: Exception) {
                toast = error.message ?: "Could not import $service cookies"
            }
        }
    }

    private fun clearInstagramCookies() {
        val vault = InstagramCookieVault(this, cookiePlatform)
        lifecycleScope.launch(Dispatchers.IO) { vault.clear() }
        hasInstagramCookies = false
        toast = "$cookiePlatform cookies removed from this app."
    }

    private fun selectCookiePlatform(platform: String) {
        cookiePlatform = platform
        hasInstagramCookies = InstagramCookieVault(this, platform).hasCookies
    }
}

@Composable
private fun ArchiveUi(
    posts: List<PostEntity>, images: List<ImageEntity>, message: String?,
    submit: (String, String, Boolean) -> Unit, retry: (ImageEntity) -> Unit,
    togglePost: (PostEntity) -> Unit, selectFolder: (android.net.Uri) -> Unit,
    importCookies: (android.net.Uri) -> Unit, removeCookies: () -> Unit,
    hasCookies: Boolean, clearMessage: () -> Unit,
    xPhotoSize: String, setXPhotoSize: (String) -> Unit,
    reviewDraft: ReviewDraft?, confirmReview: (Set<Int>, Map<Int, String>, String) -> Unit, dismissReview: () -> Unit,
    cookiePlatform: String, selectCookiePlatform: (String) -> Unit,
    videoQuality: String, updateVideoQuality: (String) -> Unit,
    themeMode: String, updateThemeMode: (String) -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf("X") }
    var sizeMenu by remember { mutableStateOf(false) }
    var cookieMenu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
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
    val sources = listOf(
        SourceOption("X", "X", "Images and videos"), SourceOption("Instagram", "POST", "Images and videos"),
        SourceOption("Reels", "REEL", "Short videos"), SourceOption("YouTube", "YOUTUBE", "Videos and Shorts"),
        SourceOption("TikTok", "TIKTOK", "Short videos"), SourceOption("YT Audio", "YOUTUBE_AUDIO", "Audio only"),
    )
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
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                BumeLogo(Modifier.size(48.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("BuMe", style = MaterialTheme.typography.headlineMedium)
                    Text("BULK MEDIA DOWNLOADER", fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp, color = Muted)
                }
                IconButton(onClick = { updateThemeMode(if (colors.background == BumePaper) "dark" else "light") }) {
                    Icon(if (colors.background == BumePaper) Icons.Default.DarkMode else Icons.Default.LightMode, "Switch appearance", tint = Muted)
                }
            }
            when (tab) {
                0 -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    item {
                        Column(Modifier.padding(top = 8.dp, bottom = 2.dp)) {
                            Text("Multiple Socials", style = MaterialTheme.typography.headlineLarge)
                            Text("Customize each download or save in bulk", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            SectionLabel("01", "PICK A SOURCE")
                            sources.chunked(3).forEach { row ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    row.forEach { option -> SourceCard(option, selected == option.mode, Modifier.weight(1f)) { selected = option.mode } }
                                }
                            }
                        }
                    }
                    item {
                        Surface(color = Panel, shape = RoundedCornerShape(24.dp), border = BorderStroke(1.dp, colors.outlineVariant)) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                                SectionLabel("02", "ADD LINKS")
                                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp),
                                    placeholder = { Text("Paste one link or multiple spaced links", color = Muted, fontSize = 14.sp) },
                                    shape = RoundedCornerShape(16.dp), minLines = 2, maxLines = 5,
                                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Mint, unfocusedBorderColor = colors.outlineVariant, cursorColor = Mint))
                                if (selected in listOf("YOUTUBE", "TIKTOK")) VideoQualityMenu(videoQuality, updateVideoQuality)
                                if (selected == "YOUTUBE_AUDIO") Text("Best available audio. Original format, without conversion.", color = Muted, fontSize = 12.sp)
                                else Text("Multiple files are saved in order", color = Muted, fontSize = 12.sp)
                                Button(onClick = { submit(text, selected, false); text = "" }, enabled = text.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                    shape = RoundedCornerShape(15.dp), colors = ButtonDefaults.buttonColors(containerColor = BumeCrimson, contentColor = BumePaper)) {
                                    Icon(if (selected == "YOUTUBE_AUDIO") Icons.Default.MusicNote else Icons.Default.South, null, modifier = Modifier.size(19.dp))
                                    Spacer(Modifier.width(8.dp)); Text(if (selected == "YOUTUBE_AUDIO") "Download audio" else "Download all", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(onClick = { submit(text, selected, true) }, enabled = text.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(15.dp)) {
                                    Icon(Icons.Default.Tune, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Review & select items")
                                }
                            }
                        }
                    }
                    item { SectionLabel("03", "RECENT DOWNLOADS") }
                    if (posts.isEmpty()) item { EmptyArchive("No downloads yet", "Paste a link above to start downloading.", Icons.Default.CollectionsBookmark) }
                    items(posts.take(3), key = { it.id }) { post -> PostCard(post, images.filter { it.postId == post.id }, retry, togglePost) }
                }
                1 -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { PageIntro("Download queue", "Active and recent downloads") }
                    if (posts.isEmpty()) item { EmptyArchive("No queued downloads", "Add links from the Collect tab.", Icons.Default.Downloading) }
                    items(posts, key = { it.id }) { post -> PostCard(post, images.filter { it.postId == post.id }, retry, togglePost) }
                }
                2 -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { PageIntro("Download history", "Previously saved files") }
                    val saved = images.filter { it.state == "COMPLETE" || it.state == "DUPLICATE" }
                    if (saved.isEmpty()) item { EmptyArchive("No saved files", "Completed downloads will appear here.", Icons.Default.Collections) }
                    items(saved, key = { it.id }) { media ->
                        Surface(color = Panel, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, colors.outlineVariant)) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(when { media.mediaType == "AUDIO" -> Icons.Default.MusicNote; media.mediaType.startsWith("VIDEO") -> Icons.Default.PlayCircle; else -> Icons.Default.Image }, null, tint = Mint)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(media.filename, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(media.createdAt)), color = Muted, fontSize = 11.sp)
                                }
                                if (media.outputUri != null) IconButton(onClick = {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW).setData(android.net.Uri.parse(media.outputUri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                                }) { Icon(Icons.Default.OpenInNew, "Open saved file", tint = Muted, modifier = Modifier.size(18.dp)) }
                            }
                        }
                    }
                }
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    PageIntro("Settings", "")
                    SettingsPanel("APPEARANCE") {
                        Text("Theme", style = MaterialTheme.typography.titleLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (mode, label) ->
                                FilterChip(selected = themeMode == mode, onClick = { updateThemeMode(mode) }, label = { Text(label) })
                            }
                        }
                    }
                    SettingsPanel("SAVE LOCATION") {
                        Text(folderName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text("Every photo, video, and audio track gets its own file.", color = Muted, fontSize = 12.sp)
                        OutlinedButton(onClick = { treePicker.launch(null) }) { Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Choose a folder") }
                    }
                    SettingsPanel("DOWNLOAD QUALITY") {
                        Text("YouTube & TikTok", fontWeight = FontWeight.SemiBold)
                        VideoQualityMenu(videoQuality, updateVideoQuality)
                        Text("X photos", fontWeight = FontWeight.SemiBold)
                        Box {
                            OutlinedButton(onClick = { sizeMenu = true }) { Text("Image size: ${xSizeLabel(xPhotoSize)} ▾") }
                            DropdownMenu(expanded = sizeMenu, onDismissRequest = { sizeMenu = false }) {
                                listOf("orig", "4096x4096", "large", "medium", "small").forEach { size -> DropdownMenuItem(text = { Text(xSizeLabel(size)) }, onClick = { setXPhotoSize(size); sizeMenu = false }) }
                            }
                        }
                        Text("Instagram uses its best available rendition. YouTube Audio keeps the original audio format.", color = Muted, fontSize = 12.sp)
                    }
                    SettingsPanel("CONNECTED SESSIONS") {
                        Box {
                            OutlinedButton(onClick = { cookieMenu = true }) { Text("Cookies: ${serviceName(cookiePlatform)} ▾") }
                            DropdownMenu(expanded = cookieMenu, onDismissRequest = { cookieMenu = false }) {
                                listOf("instagram", "youtube", "tiktok").forEach { service -> DropdownMenuItem(text = { Text(serviceName(service)) }, onClick = { selectCookiePlatform(service); cookieMenu = false }) }
                            }
                        }
                        Text(if (hasCookies) "Session saved securely on this device." else "Some links need a signed-in browser session.", color = Muted, fontSize = 12.sp)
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

private fun serviceName(service: String): String = when(service) { "youtube" -> "YouTube"; "tiktok" -> "TikTok"; else -> "Instagram" }

@Composable
private fun SectionLabel(number: String, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(number, color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Text(title, color = Muted, fontSize = 10.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PageIntro(title: String, subtitle: String) {
    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        if (subtitle.isNotBlank()) Text(subtitle, color = Muted, fontSize = 13.sp)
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
    Surface(color = Panel, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
            content()
        }
    }
}

private fun videoQualityLabel(quality: String): String = if (quality == "best") "Best available" else "Up to ${quality}p"

@Composable
private fun VideoQualityMenu(quality: String, selectQuality: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text("Video quality: ${videoQualityLabel(quality)} ▾") }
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
private fun SocialIcon(mode: String, tint: Color) {
    val resource = when (mode) {
        "X" -> R.drawable.social_twitter
        "YOUTUBE", "YOUTUBE_AUDIO" -> R.drawable.social_youtube
        "TIKTOK" -> R.drawable.social_tiktok
        else -> R.drawable.social_instagram
    }
    Icon(painterResource(resource), contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
}

@Composable
private fun SourceCard(option: SourceOption, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val foreground = if (selected) colors.onPrimaryContainer else colors.onSurface
    Surface(onClick = onClick, color = if (selected) colors.primaryContainer else Panel,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant),
        shape = RoundedCornerShape(18.dp), modifier = modifier) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SocialIcon(option.mode, foreground)
                Spacer(Modifier.weight(1f))
                if (selected) Icon(Icons.Default.CheckCircle, "Selected source", tint = foreground, modifier = Modifier.size(14.dp))
            }
            Text(option.title, color = foreground, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
            Text(option.subtitle, color = if (selected) foreground.copy(alpha = 0.8f) else Muted, fontSize = 9.sp, minLines = 2, maxLines = 2)
        }
    }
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
                Text("Choose the items to archive. Bulk archive downloads everything without this step.", color = Muted, fontSize = 12.sp)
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
private fun PostCard(post: PostEntity, items: List<ImageEntity>, retry: ((ImageEntity) -> Unit)? = null, togglePost: ((PostEntity) -> Unit)? = null) {
    Surface(color = Panel, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SocialIcon(post.platform, Mint)
                Spacer(Modifier.width(10.dp))
                Text(when (post.platform) { "X" -> "X"; "INSTAGRAM_REEL" -> "INSTAGRAM REEL"; "INSTAGRAM" -> "INSTAGRAM POST"; "YOUTUBE" -> "YOUTUBE"; "YOUTUBE_AUDIO" -> "YOUTUBE AUDIO"; "TIKTOK" -> "TIKTOK"; else -> post.platform }, color = Muted, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(8.dp)) {
                    Text(post.status.lowercase().replaceFirstChar { it.uppercase() }, color = if (post.status.contains("FAIL")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                }
            }
            Text(post.url, color = Muted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            post.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            if (togglePost != null && post.status in listOf("PENDING", "DOWNLOADING", "PAUSED")) {
                Text(if (post.status == "PAUSED") "Resume downloads" else "Pause downloads", color = Mint, fontSize = 12.sp, modifier = Modifier.clickable { togglePost(post) }.padding(vertical = 5.dp))
            }
            items.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("${item.position + 1}. ${when { item.mediaType == "AUDIO" -> "♫ "; item.mediaType.startsWith("VIDEO") -> "▶ "; else -> "▧ " }}${item.filename}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(if (item.state == "FAILED") "Retry" else item.state, color = if (item.state == "FAILED") MaterialTheme.colorScheme.error else Muted, fontSize = 11.sp, modifier = if (item.state == "FAILED" && retry != null) Modifier.clickable { retry(item) }.padding(4.dp) else Modifier.padding(4.dp))
                }
                if (item.state == "DOWNLOADING") {
                    if (item.progress == 0) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Mint)
                    else LinearProgressIndicator(progress = { item.progress / 100f }, modifier = Modifier.fillMaxWidth(), color = Mint)
                }
                if (item.state == "FAILED" && !item.error.isNullOrBlank()) {
                    Text(item.error.orEmpty(), color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                }
            }
        }
    }
}
