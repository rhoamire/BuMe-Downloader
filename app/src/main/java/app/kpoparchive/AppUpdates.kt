package app.kpoparchive

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.util.concurrent.TimeUnit

class UpdateFileProvider : FileProvider()

@Suppress("DEPRECATION")
internal fun verifyPackage(context: Context, apk: File, version: String) {
    val manager = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners?.toSet()
        else signatures?.toSet()
    val installed = manager.getPackageInfo(context.packageName, flags)
    val candidate = manager.getPackageArchiveInfo(apk.path, flags) ?: throw UpdateFailure("Android could not read the APK.")
    if (candidate.packageName != context.packageName || candidate.versionName != version ||
        PackageInfoCompat.getLongVersionCode(candidate) <= PackageInfoCompat.getLongVersionCode(installed)) {
        throw UpdateFailure("This APK is not a newer BuMe build.")
    }
    if (candidate.signers().isNullOrEmpty() || candidate.signers() != installed.signers()) {
        throw UpdateFailure("The signing certificate differs from your installed app. Update blocked.")
    }
}

internal data class UpdateState(
    val automatic: Boolean,
    val checked: Long,
    val release: GitHubRelease? = null,
    val checking: Boolean = false,
    val progress: Int? = null,
    val ready: Boolean = false,
    val error: String? = null,
)

internal class AppUpdates(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    private val folder = File(context.cacheDir, "updates")
    private val apk = File(folder, "BuMe.apk")
    private val current = MutableStateFlow(UpdateState(
        automatic = prefs.getBoolean("automatic", true),
        checked = prefs.getLong("checked", 0),
        release = prefs.getString("latest", null)?.let {
            runCatching { GitHubRelease.parse(it, BuildConfig.VERSION_NAME) }.getOrNull()
        }
    ))
    val state = current.asStateFlow()
    val available = state.map { it.release != null }.stateIn(scope, SharingStarted.Eagerly, state.value.release != null)
    private var transfer: Job? = null

    init {
        // A partial download from a terminated process must never reach the installer.
        apk.delete()
    }

    fun automatic(enabled: Boolean) {
        prefs.edit().putBoolean("automatic", enabled).apply()
        current.update { it.copy(automatic = enabled) }
        if (enabled) checkIfDue()
    }

    fun checkIfDue() {
        val now = System.currentTimeMillis()
        if (!state.value.automatic || state.value.ready) return
        if (now - state.value.checked in 0 until TimeUnit.DAYS.toMillis(1)) return
        if (now - prefs.getLong("attempt", 0) in 0 until TimeUnit.MINUTES.toMillis(15)) return
        checkNow()
    }

    fun checkNow() {
        if (state.value.checking || state.value.progress != null) return
        prefs.edit().putLong("attempt", System.currentTimeMillis()).apply()
        current.update { it.copy(checking = true, error = null) }
        scope.launch {
            try {
                val json = withContext(Dispatchers.IO) { GitHubUpdates.latest() }
                val release = GitHubRelease.parse(json, BuildConfig.VERSION_NAME)
                val now = System.currentTimeMillis()
                prefs.edit().putLong("checked", now).putString("latest", if (release == null) null else json).apply()
                val ready = state.value.ready && state.value.release == release && apk.exists()
                if (!ready) apk.delete()
                current.update { it.copy(checking = false, release = release, checked = now, ready = ready) }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                current.update { it.copy(checking = false, error = (failure as? UpdateFailure)?.message
                    ?: "Couldn’t check GitHub. Check your connection and try again.") }
            }
        }
    }

    fun download() {
        val release = state.value.release ?: return
        if (state.value.checking || state.value.progress != null || state.value.ready) return
        current.update { it.copy(progress = 0, error = null) }
        transfer = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    folder.mkdirs()
                    if (folder.usableSpace < release.size) throw UpdateFailure("Free up storage and try again.")
                    GitHubUpdates.download(release, apk) { percent ->
                        ensureActive()
                        if (percent != state.value.progress) current.update { it.copy(progress = percent) }
                    }
                    ensureActive()
                    verifyPackage(context, apk, release.version)
                }
                current.update { it.copy(progress = null, ready = true) }
            } catch (failure: Exception) {
                apk.delete()
                val error = when (failure) {
                    is CancellationException -> null
                    is UpdateFailure -> failure.message
                    else -> "Download interrupted. Check your connection and storage, then retry."
                }
                current.update { it.copy(progress = null, error = error) }
            }
        }
    }

    fun cancel() { transfer?.cancel() }

    fun installer(): Intent? {
        val snapshot = state.value
        if (!snapshot.ready || snapshot.checking) return null
        if (!apk.isFile || apk.length() != snapshot.release?.size) {
            current.update { it.copy(ready = false, error = "The cached APK was removed. Download it again.") }
            return null
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", apk)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
