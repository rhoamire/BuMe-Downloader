package app.kpoparchive

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@Composable
internal fun UpdateSettings(updates: AppUpdates) {
    val state by updates.state.collectAsState()
    val context = LocalContext.current
    var installError by remember { mutableStateOf<String?>(null) }
    fun install() {
        installError = null
        try {
            if (context.packageManager.canRequestPackageInstalls()) {
                updates.installer()?.let { context.startActivity(it) }
            } else {
                installError = "Allow installs from BuMe to continue, or use the GitHub release page."
            }
        } catch (_: Exception) {
            installError = "Couldn’t open the Android installer. Use the GitHub release page."
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { install() }
    val release = state.release
    val detail = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text("BuMe Downloader " + BuildConfig.VERSION_NAME)
    when {
        state.checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
        release != null -> {
            Text("Version ${release.version} available · ${(release.size + 500_000) / 1_000_000} MB",
                style = MaterialTheme.typography.titleSmall)
            val progress = state.progress
            when {
                progress != null -> {
                    LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (progress == 100) "Verifying APK…" else "Downloading · $progress%", Modifier.weight(1f))
                        TextButton(onClick = updates::cancel) { Text("Cancel") }
                    }
                }
                state.ready -> {
                    Text("APK verified. Android will ask you to confirm installation.", style = detail, color = muted)
                    Button(onClick = {
                        if (context.packageManager.canRequestPackageInstalls()) install()
                        else try {
                            permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + context.packageName)))
                        } catch (_: Exception) {
                            installError = "Open Android settings to allow installs from BuMe."
                        }
                    }) { Text("Install update") }
                }
                else -> Button(onClick = updates::download) { Text("Download update") }
            }
            TextButton(onClick = {
                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.notesUrl))) }
                catch (_: Exception) { installError = "No browser available." }
            }) { Text("Release notes on GitHub") }
        }
        state.checked > 0 && state.error == null -> {
            val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(state.checked))
            Text("Up to date · Checked $date", style = detail, color = muted)
        }
    }
    (state.error ?: installError)?.let { Text(it, style = detail, color = MaterialTheme.colorScheme.error) }
    OutlinedButton(enabled = !state.checking && state.progress == null, onClick = {
        installError = null
        updates.checkNow()
    }) { Text(if (state.checking) "Checking GitHub…" else "Check for updates") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Check GitHub daily when I open BuMe", Modifier.weight(1f).padding(end = 12.dp),
            style = MaterialTheme.typography.bodyMedium)
        Switch(checked = state.automatic, onCheckedChange = updates::automatic)
    }
}
