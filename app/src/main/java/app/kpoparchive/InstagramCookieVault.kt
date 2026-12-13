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
class InstagramCookieVault(context: Context, private val platform: String = "instagram") {
    private val appContext = context.applicationContext
    private val encryptedFile = File(appContext.filesDir, "$platform-cookies.enc")
    private val alias = "kpop_archive_${platform}_cookie_key"

    init { require(platform in setOf("instagram", "youtube", "tiktok")) }

    val hasCookies: Boolean get() = encryptedFile.isFile && encryptedFile.length() > 0

    @Synchronized
    fun importNetscapeCookies(bytes: ByteArray) {
        val text = bytes.toString(StandardCharsets.UTF_8)
        require(text.length <= MAX_COOKIE_FILE_CHARS) { "Cookie file is unexpectedly large" }
        require(hasPlatformCookie(text)) {
            "This file has no valid $platform cookies. Import a Netscape cookies.txt export for that service."
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ciphertext = cipher.doFinal(bytes)
        val encrypted = ByteBuffer.allocate(1 + cipher.iv.size + ciphertext.size)
            .put(cipher.iv.size.toByte()).put(cipher.iv).put(ciphertext).array()
        val temp = File(appContext.filesDir, "$platform-cookies.enc.tmp")
        temp.writeBytes(encrypted)
        try {
            Files.move(temp.toPath(), encryptedFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (error: Exception) {
            temp.delete()
            throw IllegalStateException("Could not securely save the Instagram cookie file", error)
        }
    }

    /** Creates a short-lived private copy for gallery-dl and yt-dlp; callers must delete it. */
    @Synchronized
    fun createTemporaryCookieFile(): File? {
        if (!hasCookies) return null
        val encrypted = encryptedFile.readBytes()
        val buffer = ByteBuffer.wrap(encrypted)
        val ivLength = buffer.get().toInt() and 0xff
        require(ivLength in 12..16 && buffer.remaining() > ivLength) { "Stored Instagram cookies are invalid" }
        val iv = ByteArray(ivLength).also(buffer::get)
        val ciphertext = ByteArray(buffer.remaining()).also(buffer::get)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        val cleartext = cipher.doFinal(ciphertext)
        val temp = File.createTempFile("$platform-cookies-", ".txt", appContext.cacheDir)
        temp.setReadable(false, false)
        temp.setReadable(true, true)
        temp.writeBytes(cleartext)
        cleartext.fill(0)
        return temp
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

    private fun hasPlatformCookie(text: String): Boolean = text.lineSequence().any { line ->
        if (line.startsWith("#") && !line.startsWith("#HttpOnly_")) return@any false
        val columns = line.split('\t')
        if (columns.size < 7) return@any false
        val domain = columns[0].removePrefix("#HttpOnly_").removePrefix(".").lowercase()
        val root = "$platform.com"
        (domain == root || domain.endsWith(".$root")) &&
            (platform != "instagram" || columns[5] == "sessionid") && columns[6].isNotBlank()
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val MAX_COOKIE_FILE_CHARS = 2_000_000
    }
}
