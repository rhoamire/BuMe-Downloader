package app.kpoparchive

import android.net.Uri
import android.util.Log
import com.chaquo.python.Python

data class ExtractedMedia(val url: String, val extension: String, val mediaType: String = "IMAGE", val headersJson: String? = null, val audioUrl: String? = null, val audioHeadersJson: String? = null, val width: Int = 0, val height: Int = 0)
class ExtractionException(message: String): Exception(message)

internal object UrlInputPolicy {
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
    fun extract(raw: String, instagramMode: String = "POST", instagramCookieFile: String? = null, xPhotoSize: String = "orig", sessionHeaders: Boolean = false, videoQuality: String = "best", youtubeAudio: Boolean = false): List<ExtractedMedia> {
        val uri = runCatching { Uri.parse(raw.trim()) }.getOrElse { throw ExtractionException("Enter a valid post URL") }
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: throw ExtractionException("URL has no host")
        val media = when {
            host == "x.com" || host == "twitter.com" || host.endsWith(".twitter.com") -> extractWithGalleryDl(raw, "extract_x_post", "X", xPhotoSize = xPhotoSize)
            host == "instagram.com" || host.endsWith(".instagram.com") -> extractInstagram(raw, instagramMode, instagramCookieFile)
            host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com") -> extractWithYtDlp(raw, if (youtubeAudio) "extract_youtube_audio" else "extract_youtube_video", "YouTube", instagramCookieFile, videoQuality)
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> extractWithYtDlp(raw, "extract_tiktok_video", "TikTok", instagramCookieFile, videoQuality)
            else -> throw ExtractionException("Unsupported host: $host. Use an X, Instagram, YouTube, or TikTok URL.")
        }
        // Cookie headers live only in a worker's memory, never in queue/history rows.
        return if (sessionHeaders) media else media.map { it.copy(headersJson = publicHeaders(it.headersJson), audioHeadersJson = publicHeaders(it.audioHeadersJson)) }
    }

    private fun publicHeaders(json: String?): String? = json?.let {
        val headers = org.json.JSONObject(it)
        headers.keys().asSequence().toList().filter { key -> key.equals("Cookie", true) || key.equals("Authorization", true) }.forEach(headers::remove)
        headers.toString()
    }

    private fun extractInstagram(raw: String, mode: String, cookieFile: String?): List<ExtractedMedia> {
        val path = Uri.parse(raw).path.orEmpty().lowercase()
        val reelUrl = mode == "REEL" || path.split('/').any { it == "reel" || it == "reels" }
        val function = if (reelUrl) "extract_reel" else "extract_instagram_post"
        return extractWithGalleryDl(raw, function, "Instagram", cookieFile)
    }

    private fun extractWithGalleryDl(raw: String, function: String, platform: String, cookieFile: String? = null, xPhotoSize: String = "orig"): List<ExtractedMedia> {
        val json = try {
            if (function == "extract_x_post") Python.getInstance().getModule("archive_media").callAttr(function, raw, xPhotoSize).toString()
            else if (cookieFile == null) Python.getInstance().getModule("archive_media").callAttr(function, raw).toString()
            else Python.getInstance().getModule("archive_media").callAttr(function, raw, cookieFile).toString()
        } catch (e: Exception) {
            Log.e("ArchiveExtractor", "Python $function failed for $raw", e)
            val message = e.message?.lineSequence()?.lastOrNull()?.trim().orEmpty()
            throw ExtractionException(message.ifBlank { "$platform extraction failed. The post may be unavailable or login-gated." })
        }
        return parseResolvedMedia(json, platform)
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

    private fun parseResolvedMedia(json: String, platform: String): List<ExtractedMedia> {
        val parsed = try { org.json.JSONArray(json) } catch (_: Exception) { throw ExtractionException("$platform resolver returned invalid media data") }
        val result = buildList {
            for (i in 0 until parsed.length()) {
                val item = parsed.optJSONObject(i) ?: continue
                val url = item.optString("url").takeIf { it.startsWith("https://") } ?: continue
                val extension = item.optString("extension", if (item.optString("mediaType") == "VIDEO") "mp4" else "jpg")
                val headers = item.optJSONObject("headers")?.toString()
                val audioUrl = item.optString("audioUrl").takeIf { it.startsWith("https://") || it.startsWith("http://") }
                val audioHeaders = item.optJSONObject("audioHeaders")?.toString()
                add(ExtractedMedia(url, extension, item.optString("mediaType", "IMAGE"), headers, audioUrl, audioHeaders, item.optInt("width"), item.optInt("height")))
            }
        }.distinctBy { it.url }
        if (result.isEmpty()) throw ExtractionException("$platform did not return downloadable media for this link")
        return result
    }
}
