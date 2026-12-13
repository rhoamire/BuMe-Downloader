package app.kpoparchive

import org.junit.Assert.assertEquals
import org.junit.Test

class ImagePolicyTest {
    @Test fun sharedTextAndSchemelessYouTubeLinksAreAccepted() {
        assertEquals(listOf("https://youtu.be/abc123?si=example", "https://m.youtube.com/watch?v=def456"),
            UrlInputPolicy.extract("Clip: youtu.be/abc123?si=example and m.youtube.com/watch?v=def456"))
        assertEquals(listOf("https://www.youtube.com/shorts/abc123"),
            UrlInputPolicy.extract("Watch this (https://www.youtube.com/shorts/abc123)."))
    }
    @Test fun xPhotosAlwaysRequestOriginalName() {
        val source = "https://pbs.twimg.com/media/example.jpg?format=jpg&name=small"
        assertEquals("https://pbs.twimg.com/media/example.jpg?format=jpg&name=orig", ImageQualityPolicy.originalPhotoUrl(source))
    }

    @Test fun reviewCanChooseAnotherXPhotoSizeWithoutDuplicatingTheQueryParameter() {
        val source = "https://pbs.twimg.com/media/example.jpg?format=jpg&name=orig&tag=12"
        assertEquals(
            "https://pbs.twimg.com/media/example.jpg?format=jpg&name=medium&tag=12",
            ImageQualityPolicy.photoUrlAtSize(source, "medium"),
        )
    }

    @Test fun reviewAddsSelectedXSizeWhenUrlHasNoNameParameter() {
        assertEquals(
            "https://pbs.twimg.com/media/example.jpg?format=jpg&name=small",
            ImageQualityPolicy.photoUrlAtSize("https://pbs.twimg.com/media/example.jpg?format=jpg", "small"),
        )
    }

    @Test fun xPhotoOrderingAndDeduplicationAreStable() {
        val ordered = ImageQualityPolicy.stablePhotoUrls(listOf(ExtractedMedia("one.jpg", "jpg"), ExtractedMedia("two.jpg", "jpg"), ExtractedMedia("one.jpg", "jpg")))
        assertEquals(listOf("one.jpg", "two.jpg"), ordered.map { it.url })
    }

    @Test fun mixedInstagramMediaKeepsVideoTypeAndSequence() {
        val ordered = ImageQualityPolicy.stablePhotoUrls(listOf(
            ExtractedMedia("one.jpg", "jpg", "IMAGE"),
            ExtractedMedia("two.mp4", "mp4", "VIDEO"),
            ExtractedMedia("three.webp", "webp", "IMAGE"),
        ))
        assertEquals(listOf("IMAGE", "VIDEO", "IMAGE"), ordered.map { it.mediaType })
        assertEquals(listOf("one.jpg", "two.mp4", "three.webp"), ordered.map { it.url })
    }
}
