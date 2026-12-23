package app.kpoparchive

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class UpdateDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun installedVersionIsNotAnUpgrade() {
        val installedApk = File(context.applicationInfo.sourceDir)
        val error = assertThrows(UpdateFailure::class.java) {
            verifyPackage(context, installedApk, BuildConfig.VERSION_NAME)
        }
        assertTrue(error.message.orEmpty().contains("newer"))
    }

    // Opt in with "-e liveUpdate true". Downloads the public APK without opening the installer.
    @Test fun checkLiveGitHubAsset() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveUpdate") == "true")
        val network = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        assumeTrue(network.getNetworkCapabilities(network.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true)
        val json = GitHubUpdates.latest()
        val release = requireNotNull(GitHubRelease.parse(json, "0.0.0"))
        val folder = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File.createTempFile("verification", ".apk", folder)
        try {
            GitHubUpdates.download(release, apk) {}
            val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", apk)
            assertEquals("application/vnd.android.package-archive", context.contentResolver.getType(uri))
            val info = requireNotNull(context.packageManager.getPackageArchiveInfo(apk.path, 0))
            assertEquals(context.packageName, info.packageName)
            assertEquals(release.version, info.versionName)
            if (GitHubRelease.parse(json, BuildConfig.VERSION_NAME) == null) {
                assertThrows(UpdateFailure::class.java) { verifyPackage(context, apk, release.version) }
            } else {
                verifyPackage(context, apk, release.version)
            }
        } finally { apk.delete() }
    }
}
