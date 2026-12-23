package app.kpoparchive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypted app-private storage for a user-imported Netscape cookies.txt file. */
class SessionVault(context: Context, private val platform: String) {
    private val appContext = context.applicationContext
    private val encryptedFile = File(appContext.filesDir, "$platform-cookies.enc")
    private val alias = "kpop_archive_${platform}_cookie_key"

    init { require(platform in setOf("youtube", "tiktok")) }

    val hasCookies: Boolean get() = encryptedFile.isFile && encryptedFile.length() > 0

    @Synchronized
    fun importNetscapeCookies(bytes: ByteArray) {
        val filtered = serviceCookies(bytes, platform)
        require(bytes.size <= MAX_COOKIE_FILE_CHARS) { "Cookie file is unexpectedly large" }
        require(filtered.isNotEmpty()) {
            "This file has no valid $platform cookies. Import a Netscape cookies.txt export for that service."
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ciphertext = try { cipher.doFinal(filtered) } finally { filtered.fill(0) }
        val encrypted = ByteBuffer.allocate(1 + cipher.iv.size + ciphertext.size)
            .put(cipher.iv.size.toByte()).put(cipher.iv).put(ciphertext).array()
        val temp = File(appContext.filesDir, "$platform-cookies.enc.tmp")
        temp.writeBytes(encrypted)
        try {
            Files.move(temp.toPath(), encryptedFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (error: Exception) {
            temp.delete()
            throw IllegalStateException("Could not securely save the $platform cookie file", error)
        }
    }

    /** Creates a short-lived private copy for yt-dlp; callers must delete it. */
    @Synchronized
    fun createTemporaryCookieFile(): File? {
        if (!hasCookies) return null
        val cleartext = decrypt()
        val filtered = try { serviceCookies(cleartext, platform) } finally { cleartext.fill(0) }
        require(filtered.isNotEmpty()) { "No cookies for $platform" }
        val temp = File.createTempFile("$platform-cookies-", ".txt", appContext.cacheDir)
        try {
            temp.writeBytes(filtered)
            return temp
        } catch (error: Exception) {
            temp.delete()
            throw error
        } finally { filtered.fill(0) }
    }

    private fun decrypt(): ByteArray {
        val encrypted = encryptedFile.readBytes()
        val buffer = ByteBuffer.wrap(encrypted)
        val ivLength = buffer.get().toInt() and 0xff
        require(ivLength in 12..16 && buffer.remaining() > ivLength) { "Stored $platform cookies are invalid" }
        val iv = ByteArray(ivLength).also(buffer::get)
        val ciphertext = ByteArray(buffer.remaining()).also(buffer::get)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    @Synchronized
    fun clear() {
        encryptedFile.delete()
        File(appContext.filesDir, "$platform-cookies.enc.tmp").delete()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        // Older exports could contain every site in the browser. Drop other sites
        // before encryption and when opening an existing export.
        internal fun serviceCookies(bytes: ByteArray, service: String): ByteArray {
            require(service == "youtube" || service == "tiktok")
            val root = "$service.com"
            val rows = bytes.toString(StandardCharsets.UTF_8).lineSequence().filter { line ->
                val columns = line.split('\t', limit = 7)
                val domain = columns.first().removePrefix("#HttpOnly_").removePrefix(".").lowercase()
                columns.size == 7 && columns[6].isNotBlank() && (domain == root || domain.endsWith(".$root"))
            }.toList()
            if (rows.isEmpty()) return byteArrayOf()
            return rows.joinToString("\n", "# Netscape HTTP Cookie File\n", "\n").toByteArray()
        }

        fun removeLegacySessions(context: Context) {
            val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val migrated = "serviceScopedSessions"
            if (prefs.getBoolean(migrated, false)) return
            runCatching {
                for (name in listOf("instagram-cookies.enc", "instagram-cookies.enc.tmp",
                    "youtube-cookies.enc.tmp", "tiktok-cookies.enc.tmp")) {
                    val file = File(context.filesDir, name)
                    if (file.exists()) check(file.delete())
                }
                context.cacheDir.listFiles()?.filter {
                    it.name.matches(Regex("(instagram|youtube|tiktok)-cookies-.*[.]txt"))
                }?.forEach { check(it.delete()) }
                val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                val oldKey = "kpop_archive_instagram_cookie_key"
                if (store.containsAlias(oldKey)) store.deleteEntry(oldKey)
                for (service in listOf("youtube", "tiktok")) {
                    val vault = SessionVault(context, service)
                    if (!vault.hasCookies) continue
                    val bytes = vault.decrypt()
                    try { vault.importNetscapeCookies(bytes) } finally { bytes.fill(0) }
                }
                prefs.edit().putBoolean(migrated, true).apply()
            }.onFailure {
                android.util.Log.w("SessionVault", "Session cleanup incomplete. Will retry at next startup.")
            }
        }

        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val MAX_COOKIE_FILE_CHARS = 2_000_000
    }
}
