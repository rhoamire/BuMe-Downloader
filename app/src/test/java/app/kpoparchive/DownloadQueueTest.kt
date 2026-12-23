package app.kpoparchive

import org.junit.Assert.*
import org.junit.Test

class DownloadQueueTest {
    @Test fun mediaDetectsMixedSourcesInSubmissionOrder() {
        val urls = UrlInputPolicy.extract("https://x.com/poster/status/123 https://instagram.com/reel/foo/ " +
            "https://www.instagram.com/p/bar/ youtu.be/clip https://vm.tiktok.com/one/")
        val expected = listOf("X", "INSTAGRAM_REEL", "INSTAGRAM", "YOUTUBE", "TIKTOK")
        assertEquals(expected, mediaPlatforms(urls))
        assertEquals(expected, urls.map { queuePost(it, "MEDIA", "orig", "best", "test").platform })
    }

    @Test fun postDetailsAreOptionalAndSurviveCanonicalization() {
        val original = queuePost("https://instagram.com/share/foo", "MEDIA", "orig", "best", "batch")
        assertNull(original.publicationLine())
        val post = original.identified(listOf(ExtractedMedia("image", "jpg", postUrl = "https://instagram.com/p/foo/",
            author = "@artist", published = "2024-01-01T11:00:00+00:00")))
        assertEquals("@artist", post.author)
        assertTrue(post.publicationLine()!!.contains("Posted"))
        assertEquals("@artist", post.copy(published = "broken").publicationLine())
    }
    private fun post(id: Long, state: String) = PostEntity(id, "https://example.org/$id", "X", status = state)
    private fun media(state: String, progress: Int = 0) =
        ImageEntity(postId = 1, position = 0, sourceUrl = "file", filename = "a.jpg", state = state, progress = progress)

    @Test fun allActivePostsRemainVisibleBeforePastDownloads() {
        val input = listOf(post(9, "COMPLETE"), post(8, "PENDING"), post(7, "PENDING"), post(6, "PENDING"),
            post(5, "DOWNLOADING"), post(4, "PAUSED"), post(3, "PARTIAL"), post(2, "FAILED"))
        assertEquals(listOf(5L, 6L, 7L, 8L, 4L, 9L, 3L, 2L), orderedQueue(input).map { it.id })
    }

    @Test fun progressIncludesInFlightFileAndPendingFiles() {
        assertEquals(0, progressPercent(emptyList()))
        assertEquals(50, progressPercent(listOf(media("COMPLETE"), media("DOWNLOADING", 50), media("PENDING"))))
        assertEquals(100, progressPercent(listOf(media("COMPLETE"), media("DUPLICATE"))))
        assertEquals(50, progressPercent(listOf(media("COMPLETE"), media("FAILED", 100))))
    }

    @Test fun batchCapturesSourceAndPreferencesBeforeResolving() {
        val ig = queuePost("https://www.instagram.com/share/test/", "X", "orig", "best", "batch")
        val x = queuePost("https://x.com/name/status/100", "POST", "large", "best", "batch")
        assertEquals("INSTAGRAM", ig.platform)
        assertEquals("X", x.platform)
        assertEquals("large", x.xPhotoSize)
        assertEquals(ig.batchId, x.batchId)
        assertEquals("720", queuePost("https://youtu.be/abc", "YOUTUBE", "orig", "720", "batch").videoQuality)
        assertEquals("youtu.be/abc", queuePost("https://m.youtube.com/watch?v=abc&si=unused", "YOUTUBE", "orig", "720", "batch").shortLink())
        assertEquals("YOUTUBE_AUDIO", queuePost("https://youtu.be/abc", "YOUTUBE_AUDIO", "orig", "720", "batch").platform)
        assertThrows(IllegalArgumentException::class.java) { queuePost(ig.url, "YOUTUBE_AUDIO", "orig", "best", "b") }
    }

    @Test fun reviewedSlidesKeepTheirOriginalPositionsAndNoSessionHeaders() {
        val slides = listOf(ExtractedMedia("a", "jpg", sourcePosition = 0),
            ExtractedMedia("b", "mp4", "VIDEO_MERGE", """{"Cookie":"secret"}""",
                "audio", """{"Authorization":"secret"}""", sourcePosition = 4))
        val rows = PostEntity(42, "https://www.instagram.com/p/example/", "INSTAGRAM").rows(slides)
        assertEquals(listOf(0, 4), rows.map { it.position })
        assertEquals("instagram-example-42-05.mp4", rows.last().filename)
        assertEquals("{}", rows.last().requestHeadersJson)
        assertEquals("{}", rows.last().audioHeadersJson)
        assertEquals("audio", rows.last().audioSourceUrl)
    }

    @Test fun retryMatchesBySlideIdOrUnambiguousLegacyVideo() {
        val old = media("FAILED").copy(mediaType = "VIDEO_MERGE")
        val clip = ExtractedMedia("fresh", "mp4", "VIDEO", sourceId = "clip")
        val photo = ExtractedMedia("other", "jpg", sourceId = "photo")
        assertEquals(clip, old.matchRefresh(listOf(clip), 1))
        assertEquals(clip, old.copy(sourceMediaId = "clip").matchRefresh(listOf(photo, clip), 1))
        assertThrows(ExtractionException::class.java) { old.matchRefresh(listOf(clip, photo), 1) }
        assertThrows(ExtractionException::class.java) { old.matchRefresh(listOf(photo), 1) }
    }
}
