package app.kpoparchive

import org.junit.Assert.*
import org.junit.Test

class InstagramPolicyTest {
    private val image = ImageEntity(postId = 1, position = 0, sourceUrl = "photo", filename = "image.jpg",
        expectedWidth = 3024, expectedHeight = 4032)

    @Test fun fullSizePassesAndPreviewFails() {
        InstagramFile.checkDimensions(image, 3024, 4032)
        assertThrows(ExtractionException::class.java) { InstagramFile.checkDimensions(image, 640, 640) }
        assertThrows(ExtractionException::class.java) { InstagramFile.checkDimensions(image, 3024, 3024) }
    }

    @Test fun mixedExportNeverImportsInstagramCookies() {
        val bytes = listOf(".instagram.com", ".youtube.com", "#HttpOnly_.m.youtube.com", ".tiktok.com",
            ".youtube.com.example", ".notyoutube.com").joinToString("\n") {
            "$it\tTRUE\t/\tTRUE\t0\tname\tdummy"
        }.toByteArray()
        val youtube = SessionVault.serviceCookies(bytes, "youtube").decodeToString()
        assertEquals(2, youtube.lines().count { it.contains('\t') })
        assertTrue(youtube.contains("#HttpOnly_.m.youtube.com"))
        assertFalse(youtube.contains("instagram"))
        assertFalse(SessionVault.serviceCookies(bytes, "tiktok").decodeToString().contains("instagram"))
        assertThrows(IllegalArgumentException::class.java) { SessionVault.serviceCookies(bytes, "instagram") }
    }

    @Test fun legacyHeadersLoseAuthentication() {
        val json = PostExtractor.publicHeaders("""{"cOoKie":"secret","Authorization":"private","Referer":"ok"}""")
        assertEquals("""{"Referer":"ok"}""", json)
    }

    @Test fun repeatedPhotosAndSplitVideoKeepSlidePositions() {
        val items = PostExtractor.parseResolvedMedia("""[
            {"url":"https://cdn.example/a.jpg","sourceId":"1"},
            {"url":"https://cdn.example/b.mp4","sourceId":"2","mediaType":"VIDEO_MERGE",
             "audioUrl":"https://cdn.example/audio","expectsAudio":true},
            {"url":"https://cdn.example/a.jpg","sourceId":"3"}
        ]""", "Instagram")
        assertEquals(listOf(0, 1, 2), items.map { it.sourcePosition })
        assertEquals("https://cdn.example/audio", items[1].audioUrl)
        assertTrue(items[1].expectsAudio)
        assertEquals("3", items.last().sourceId)
    }

    @Test fun invalidSlideFailsWholePost() {
        assertThrows(ExtractionException::class.java) {
            PostExtractor.parseResolvedMedia("""[{"url":"https://cdn.example/a.jpg"},{}]""", "Instagram")
        }
    }
}
