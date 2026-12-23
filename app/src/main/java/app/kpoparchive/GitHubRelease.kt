package app.kpoparchive

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private const val REPO = "rhoamire/BuMe-Downloader"
private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
private val versionPattern = Regex("""(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})""")

internal class UpdateFailure(message: String) : IOException(message)

internal fun isNewer(candidate: String, current: String): Boolean {
    fun parts(value: String): List<Int> {
        if (!versionPattern.matches(value)) throw UpdateFailure("Unrecognized release version.")
        return value.split('.').map(String::toInt)
    }
    return parts(candidate).zip(parts(current)).firstOrNull { (a, b) -> a != b }?.let { it.first > it.second } ?: false
}

internal data class GitHubRelease(val version: String, val size: Long, val sha256: String) {
    val notesUrl get() = "https://github.com/$REPO/releases/tag/v$version"
    val assetUrl get() = "https://github.com/$REPO/releases/download/v$version/BuMe-Downloader-v$version-debug.apk"

    companion object {
        fun parse(json: String, installed: String): GitHubRelease? {
            val root = JSONObject(json)
            if (root.getBoolean("draft") || root.getBoolean("prerelease")) throw UpdateFailure("No stable release found.")
            val tag = root.getString("tag_name")
            if (!tag.startsWith("v")) throw UpdateFailure("Unrecognized release tag.")
            val version = tag.drop(1)
            if (!isNewer(version, installed)) return null
            val assets = root.getJSONArray("assets")
            val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
                .singleOrNull { it.optString("name") == "BuMe-Downloader-$tag-debug.apk" }
                ?: throw UpdateFailure("This release has no compatible BuMe APK.")
            val digest = asset.optString("digest")
            val release = GitHubRelease(version, asset.optLong("size"), digest.removePrefix("sha256:"))
            if (asset.optString("state") != "uploaded" || asset.optString("browser_download_url") != release.assetUrl ||
                !digest.matches(Regex("sha256:[a-f0-9]{64}")) || release.size !in 1L..536870912L) {
                throw UpdateFailure("GitHub returned incomplete or unexpected APK details.")
            }
            return release
        }
    }
}

internal object GitHubUpdates {
    private val client = OkHttpClient.Builder().followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private fun request(url: String) = Request.Builder().url(url)
        .header("User-Agent", "BuMe-Downloader/" + BuildConfig.VERSION_NAME).build()

    fun latest(): String {
        client.newCall(request(LATEST)).execute().use { response ->
            if (response.code == 403 || response.code == 429) throw UpdateFailure("GitHub limited requests. Try again later.")
            if (!response.isSuccessful) throw UpdateFailure("GitHub check failed (HTTP ${response.code}).")
            val source = response.body.source()
            if (source.request(512 * 1024L)) throw UpdateFailure("Unexpected release data.")
            return source.readUtf8()
        }
    }

    fun download(release: GitHubRelease, target: File, progress: (Int) -> Unit) {
        client.newCall(request(release.assetUrl)).execute().use { response ->
            if (response.code != 200) throw UpdateFailure("Download failed (HTTP ${response.code}). Check for updates again.")
            copyVerified(response.body.byteStream(), target, release, progress)
        }
    }

    fun copyVerified(input: InputStream, target: File, release: GitHubRelease, progress: (Int) -> Unit) {
        val hash = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        try {
            target.outputStream().use { output ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > release.size) throw UpdateFailure("APK exceeds the published size.")
                    hash.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                    progress((total * 100 / release.size).toInt())
                }
            }
            val actual = hash.digest().joinToString("") { "%02x".format(it) }
            if (total != release.size || actual != release.sha256) throw UpdateFailure("APK verification failed. Download again.")
        } catch (failure: Exception) {
            target.delete()
            throw failure
        }
    }
}
