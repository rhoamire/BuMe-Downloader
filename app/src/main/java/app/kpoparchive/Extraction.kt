package app.kpoparchive

import android.net.Uri
import android.util.Log
import com.chaquo.python.Python

data class ExtractedMedia(
    val url: String,
    val extension: String,
    val mediaType: String = "IMAGE",
    val headersJson: String? = null,
    val audioUrl: String? = null,
    val audioHeadersJson: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val sourceId: String? = null,
    val expectsAudio: Boolean = false,
    val sourcePosition: Int? = null,
    val postUrl: String? = null,
    val author: String? = null,
    val published: String? = null,
)
class ExtractionException(message: String): Exception(message)

internal object UrlInputPolicy {
    fun isInstagramHost(host: String?): Boolean =
        host.equals("instagram.com", true) || host?.endsWith(".instagram.com", true) == true

    private val links = Regex("https?://[^\\s<>]+|(?<![\\w@.])(?:www\\.|m\\.|music\\.)?(?:youtu\\.be|youtube\\.com|youtube-nocookie\\.com)/[^\\s<>]+", RegexOption.IGNORE_CASE)
    fun extract(text: String): List<String> = links.findAll(text).map {
        val url = it.value.trimEnd('.', ',', ')', ']', '"')
        if (url.startsWith("http", true)) url else "https://$url"
    }.distinct().toList()
}

internal object ImageQualityPolicy {
    private val photoExt = Regex("(?i)\\.(jpe?g|png|webp)(?:$|[?#])")
    private val xSizes = setOf("orig", "4096x4096", "large", "medium", "small")
    fun originalPhotoUrl(source: String): String {
        val base = source.substringBefore('?')
        val ext = photoExt.find(base)?.groupValues?.get(1)?.lowercase()?.replace("jpeg", "jpg") ?: "jpg"
        return "$base?format=$ext&name=orig"
    }
    fun photoUrlAtSize(source: String, size: String): String {
        require(size in xSizes) { "Unsupported X image size: $size" }
        val nameParameter = Regex("([?&])name=[^&]*")
        val match = nameParameter.find(source)
        return if (match != null) buildString {
            append(source.substring(0, match.range.first))
            append(match.groupValues[1]).append("name=").append(size)
            append(source.substring(match.range.last + 1))
        } else source + (if ('?' in source) "&" else "?") + "name=$size"
    }
    fun stablePhotoUrls(values: List<ExtractedMedia>): List<ExtractedMedia> = values.distinctBy { it.url }
}

object PostExtractor {
    @Synchronized
    fun extract(raw: String, cookieFile: String? = null, xPhotoSize: String = "orig", sessionHeaders: Boolean = false, videoQuality: String = "best", youtubeAudio: Boolean = false): List<ExtractedMedia> {
        val uri = runCatching { Uri.parse(raw.trim()) }.getOrElse { throw ExtractionException("Enter a valid post URL") }
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: throw ExtractionException("URL has no host")
        val media = when {
            host == "x.com" || host == "twitter.com" || host.endsWith(".twitter.com") -> extractX(raw, xPhotoSize)
            UrlInputPolicy.isInstagramHost(host) -> extractInstagram(raw)
            host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com") -> extractWithYtDlp(raw, if (youtubeAudio) "extract_youtube_audio" else "extract_youtube_video", "YouTube", cookieFile, videoQuality)
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> extractWithYtDlp(raw, "extract_tiktok_video", "TikTok", cookieFile, videoQuality)
            else -> throw ExtractionException("Unsupported host: $host. Use an X, Instagram, YouTube, or TikTok URL.")
        }
        // Cookie headers live only in a worker's memory, never in queue/history rows.
        return if (sessionHeaders) media else media.map { it.copy(headersJson = publicHeaders(it.headersJson), audioHeadersJson = publicHeaders(it.audioHeadersJson)) }
    }

    internal fun publicHeaders(json: String?): String? = json?.let {
        val headers = org.json.JSONObject(it)
        headers.keys().asSequence().toList().filter { key -> key.equals("Cookie", true) || key.equals("Authorization", true) }.forEach(headers::remove)
        headers.toString()
    }

    private fun extractInstagram(raw: String): List<ExtractedMedia> {
        val json = try {
            Python.getInstance().getModule("instagram_media").callAttr("extract_instagram", raw).toString()
        } catch (error: Exception) {
            val message = error.message.orEmpty().substringAfter(": ").lineSequence().first()
            Log.w("ArchiveExtractor", "Public Instagram extraction failed")
            throw ExtractionException(message.ifBlank { "Instagram could not load this public link." })
        }
        return parseResolvedMedia(json, "Instagram")
    }

    private fun extractX(raw: String, size: String): List<ExtractedMedia> {
        val json = try {
            Python.getInstance().getModule("archive_media").callAttr("extract_x_post", raw, size).toString()
        } catch (error: Exception) {
            Log.w("ArchiveExtractor", "X extraction failed")
            throw ExtractionException(error.message ?: "X extraction failed.")
        }
        return parseResolvedMedia(json, "X")
    }

    private fun extractWithYtDlp(raw: String, function: String, platform: String, cookieFile: String?, quality: String): List<ExtractedMedia> {
        val json = try {
            Python.getInstance().getModule("archive_media").callAttr(function, raw, cookieFile ?: "", quality).toString()
        } catch (e: Exception) {
            Log.e("ArchiveExtractor", "Python $function failed for $raw", e)
            val message = e.message?.lineSequence()?.lastOrNull()?.trim().orEmpty()
            throw ExtractionException(message.ifBlank { "$platform extraction failed. The video may be unavailable or restricted." })
        }
        return parseResolvedMedia(json, platform)
    }

    internal fun parseResolvedMedia(json: String, platform: String): List<ExtractedMedia> {
        val parsed = try { org.json.JSONArray(json) } catch (_: Exception) { throw ExtractionException("$platform resolver returned invalid media data") }
        val result = buildList<ExtractedMedia> {
            for (i in 0 until parsed.length()) {
                val item = parsed.optJSONObject(i) ?: continue
                val url = item.optString("url").takeIf { it.startsWith("https://") } ?: continue
                val extension = item.optString("extension", if (item.optString("mediaType") == "VIDEO") "mp4" else "jpg")
                val headers = item.optJSONObject("headers")?.toString()
                val audioUrl = item.optString("audioUrl").takeIf { it.startsWith("https://") || it.startsWith("http://") }
                val audioHeaders = item.optJSONObject("audioHeaders")?.toString()
                add(ExtractedMedia(url, extension, item.optString("mediaType", "IMAGE"), headers, audioUrl, audioHeaders, item.optInt("width"), item.optInt("height"),
                    item.optString("sourceId").takeIf { it.isNotEmpty() }, item.optBoolean("expectsAudio"),
                    i.takeIf { platform == "Instagram" }, item.optString("postUrl").takeIf { it.isNotBlank() },
                    item.optString("author").takeIf { it.isNotBlank() },
                    item.optString("published").takeIf { it.isNotBlank() }))
            }
        }
        if (platform == "Instagram" && result.size != parsed.length()) throw ExtractionException("Incomplete Instagram carousel")
        if (result.isEmpty()) throw ExtractionException("$platform did not return downloadable media for this link")
        return if (platform == "Instagram") result else result.distinctBy { it.url }
    }
}
