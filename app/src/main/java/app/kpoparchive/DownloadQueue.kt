package app.kpoparchive

import android.content.Context
import androidx.room.withTransaction
import java.net.URI

internal fun queuePost(url: String, mode: String, size: String, quality: String, batch: String): PostEntity {
    val platform = platformFor(url)
    require(mode != "YOUTUBE_AUDIO" || platform == "YOUTUBE") { "YouTube Audio requires a YouTube link." }
    val source = if (mode == "YOUTUBE_AUDIO") mode else platform
    return PostEntity(url = url, platform = source, batchId = batch, xPhotoSize = size,
        videoQuality = if (source in listOf("YOUTUBE", "TIKTOK")) quality else "best")
}

internal fun mediaPlatforms(links: List<String>) = links.mapNotNull { runCatching { platformFor(it) }.getOrNull() }

private fun platformFor(url: String): String {
    val uri = URI(url)
    val host = uri.host?.lowercase().orEmpty()
    fun matches(domain: String) = host == domain || host.endsWith(".$domain")
    val youtube = matches("youtube.com") || matches("youtube-nocookie.com") || host == "youtu.be"
    return when {
        youtube -> "YOUTUBE"
        matches("tiktok.com") -> "TIKTOK"
        matches("instagram.com") -> if (uri.path.split('/').any { it == "reel" || it == "reels" }) "INSTAGRAM_REEL" else "INSTAGRAM"
        matches("x.com") || matches("twitter.com") -> "X"
        else -> throw IllegalArgumentException("Unsupported source. Use X, Instagram, YouTube or TikTok.")
    }

}

internal fun PostEntity.resolve(context: Context, sessionHeaders: Boolean = false): List<ExtractedMedia> {
    val service = when (platform) {
        "YOUTUBE", "YOUTUBE_AUDIO" -> "youtube"
        "TIKTOK" -> "tiktok"
        else -> null
    }
    val cookies = service?.let { SessionVault(context, it).createTemporaryCookieFile() }
    return try {
        PostExtractor.extract(url, cookies?.absolutePath, xPhotoSize, sessionHeaders, videoQuality, platform == "YOUTUBE_AUDIO")
    } finally { cookies?.delete() }
}

internal fun PostEntity.identified(media: List<ExtractedMedia>): PostEntity {
    val details = copy(author = media.firstNotNullOfOrNull { it.author } ?: author,
        published = media.firstNotNullOfOrNull { it.published } ?: published)
    val canonical = media.first().postUrl ?: return details
    val source = when {
        media.size > 1 || media.first().mediaType == "IMAGE" -> "INSTAGRAM"
        "/reel" in canonical -> "INSTAGRAM_REEL"
        else -> platform
    }
    return details.copy(url = canonical, platform = source)
}

internal fun PostEntity.rows(media: List<ExtractedMedia>): List<ImageEntity> {
    val stem = when (platform) {
        "X" -> "x-${Regex("(?:status|statuses)/(\\d+)").find(url)?.groupValues?.get(1) ?: id}"
        "YOUTUBE" -> "youtube"
        "YOUTUBE_AUDIO" -> "youtube-audio"
        "TIKTOK" -> "tiktok"
        else -> "instagram-${Regex("/(?:p|reel|reels|tv)/([^/?]+)").find(url)?.groupValues?.get(1) ?: id}"
    }
    return media.mapIndexed { index, item ->
        val position = item.sourcePosition ?: index
        ImageEntity(postId = id, position = position, sourceUrl = item.url,
            filename = "$stem-$id-${(position + 1).toString().padStart(2, '0')}.${item.extension}",
            mediaType = item.mediaType, requestHeadersJson = PostExtractor.publicHeaders(item.headersJson),
            audioSourceUrl = item.audioUrl, audioHeadersJson = PostExtractor.publicHeaders(item.audioHeadersJson),
            expectedWidth = item.width, expectedHeight = item.height, sourceMediaId = item.sourceId, expectsAudio = item.expectsAudio)
    }
}

internal suspend fun ArchiveApp.submitBatch(posts: List<PostEntity>, reviewed: List<ExtractedMedia>? = null): Int {
    require(reviewed == null || posts.size == 1)
    val dao = db.dao()
    val count = db.withTransaction {
        var added = 0
        for (post in posts) {
            if (dao.activePost(post.url, post.platform) != null) continue
            val id = dao.addPost(if (reviewed == null) post else post.identified(reviewed))
            check(id > 0) { "Unable to save download" }
            if (reviewed != null) dao.addImages(post.copy(id = id).rows(reviewed))
            added++
        }
        added
    }
    if (count > 0) enqueue()
    return count
}

internal val PostEntity.active: Boolean get() = status == "DOWNLOADING" || status == "PENDING" || status == "PAUSED"

internal fun PostEntity.shortLink(): String {
    val path = url.substringBefore('?').substringBefore('#').removePrefix("https://")
        .removePrefix("http://").removePrefix("www.").trimEnd('/')
    if (platform.startsWith("YOUTUBE") && path.endsWith("/watch")) {
        val videoId = Regex("[?&]v=([A-Za-z0-9_-]+)").find(url)?.groupValues?.get(1)
        if (videoId != null) return "youtu.be/$videoId"
    }
    return path
}

internal fun ImageEntity.matchRefresh(media: List<ExtractedMedia>, queuedCount: Int): ExtractedMedia {
    // Old queue rows lack slide IDs. Only an unambiguous single-file post can
    // safely use a replacement URL without risking a different carousel slide.
    val match = when {
        sourceMediaId != null -> media.singleOrNull { it.sourceId == sourceMediaId }
        queuedCount == 1 -> media.singleOrNull()
        else -> null
    }
    if (match == null || match.mediaType.startsWith("VIDEO") != mediaType.startsWith("VIDEO")) {
        throw ExtractionException("Could not match this file to the current post. Review the link again.")
    }
    return match
}

internal fun orderedQueue(posts: List<PostEntity>): List<PostEntity> {
    val (active, past) = posts.partition { it.active }
    return active.sortedWith(compareBy<PostEntity> { when (it.status) {
        "DOWNLOADING" -> 0
        "PENDING" -> 1
        else -> 2
    } }.thenBy { it.id }) + past
}

internal fun progressPercent(items: List<ImageEntity>): Int {
    if (items.isEmpty()) return 0
    return items.sumOf { item -> when (item.state) {
        "COMPLETE", "DUPLICATE" -> 100
        "DOWNLOADING" -> item.progress.coerceIn(0, 99)
        else -> 0
    } } / items.size
}

internal fun PostEntity.publicationLine(): String? {
    val time = published?.let { raw ->
        runCatching {
            val medium = java.time.format.FormatStyle.MEDIUM
            if (raw.length == 10) java.time.LocalDate.parse(raw)
                .format(java.time.format.DateTimeFormatter.ofLocalizedDate(medium))
            else java.time.Instant.parse(raw).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofLocalizedDateTime(medium, java.time.format.FormatStyle.SHORT))
        }.getOrNull()
    }
    return listOfNotNull(author, time?.let { "Posted $it" }).joinToString(" · ").ifEmpty { null }
}
