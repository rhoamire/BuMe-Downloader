package app.kpoparchive

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream

class GitHubReleaseTest {
    private val version = "1.10.0"
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val release = GitHubRelease(version, 3, hash)
    private val asset = JSONObject().put("state", "uploaded").put("digest", "sha256:$hash")
        .put("name", "BuMe-Downloader-v1.10.0-debug.apk").put("size", 3)
        .put("browser_download_url", "https://github.com/rhoamire/BuMe-Downloader/releases/download/v1.10.0/BuMe-Downloader-v1.10.0-debug.apk")
    private val response = JSONObject().put("tag_name", "v$version").put("draft", false)
        .put("prerelease", false).put("assets", JSONArray().put(asset))

    @Test fun comparesNumericVersionsAndIgnoresOldReleases() {
        assertEquals(release, GitHubRelease.parse(response.toString(), "1.9.12"))
        assertNull(GitHubRelease.parse(response.toString(), "1.10.0"))
        assertNull(GitHubRelease.parse(response.toString(), "2.0.0"))
        assertTrue(isNewer("2.0.0", "1.99.99"))
    }

    @Test fun requiresStableRelease() {
        for (key in listOf("prerelease", "draft")) {
            response.put(key, true)
            assertThrows(UpdateFailure::class.java) { GitHubRelease.parse(response.toString(), "1.0.0") }
            response.put(key, false)
        }
        assertThrows(UpdateFailure::class.java) { isNewer("1.0.5-beta", "1.0.4") }
    }

    @Test fun onlyAcceptsExpectedPublishedApk() {
        for ((key, value) in mapOf("name" to "other.apk", "digest" to "sha256:abc", "state" to "pending",
            "browser_download_url" to "https://example.org/file.apk", "size" to 0)) {
            val old = asset.get(key)
            asset.put(key, value)
            assertThrows(UpdateFailure::class.java) { GitHubRelease.parse(response.toString(), "1.0.0") }
            asset.put(key, old)
        }
    }

    @Test fun digestAndProgressMatch() {
        val target = File.createTempFile("verified", ".apk")
        try {
            var progress = 0
            GitHubUpdates.copyVerified("abc".byteInputStream(), target, release) { progress = it }
            assertEquals("abc", target.readText())
            assertEquals(100, progress)
        } finally { target.delete() }
    }

    @Test fun deletesTruncatedOversizedOrTamperedFiles() {
        for (input in listOf("ab", "abcd", "abd")) {
            val target = File.createTempFile("invalid", ".apk")
            assertThrows(UpdateFailure::class.java) { GitHubUpdates.copyVerified(input.byteInputStream(), target, release) {} }
            assertFalse(target.exists())
        }
    }

    @Test fun interruptedTransferLeavesNoFile() {
        val target = File.createTempFile("broken", ".apk")
        val input = object : InputStream() {
            override fun read(): Int = throw IOException("interrupted")
        }
        assertThrows(IOException::class.java) { GitHubUpdates.copyVerified(input, target, release) {} }
        assertFalse(target.exists())
    }
}
