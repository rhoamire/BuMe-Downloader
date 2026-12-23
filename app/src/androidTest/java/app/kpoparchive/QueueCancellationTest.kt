package app.kpoparchive

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class QueueCancellationTest {
    @Test fun cancellingOnePostDoesNotStopOtherPostsOrRemoveSavedFiles() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ArchiveDb::class.java).build()
        try {
            val dao = db.dao()
            for (status in listOf("DOWNLOADING", "PENDING", "PAUSED")) {
                val original = PostEntity(url = "https://instagram.com/p/example/", platform = "INSTAGRAM", status = status)
                val id = dao.addPost(original)
                val next = dao.addPost(original.copy(url = "https://x.com/i/status/1", platform = "X", status = "PENDING"))
                val saved = ImageEntity(postId = id, position = 0, filename = "one.jpg", sourceUrl = "one",
                    outputUri = "content://saved", state = "COMPLETE", progress = 100)
                dao.addImages(listOf(saved, saved.copy(position = 1, state = "DOWNLOADING", progress = 35, outputUri = null),
                    saved.copy(position = 2, state = "PENDING", progress = 0, outputUri = null)))
                assertTrue(dao.cancel(id))
                assertFalse(dao.cancel(id))
                assertEquals(0, dao.finish(id, "FAILED"))
                assertEquals(0, dao.resume(id))
                assertEquals(0, dao.start(id))
                assertEquals("CANCELLED", dao.postStatus(id))
                assertNull(dao.activePost(original.url, original.platform))
                val files = dao.imagesFor(id)
                assertEquals("content://saved", files.first().outputUri)
                assertEquals(listOf("COMPLETE", "CANCELLED", "CANCELLED"), files.map { it.state })
                assertEquals(0, dao.imageState(files[1].id, "COMPLETE", 100))
                assertEquals(next, dao.nextPost()?.id)
                assertEquals(1, dao.start(next))
                assertEquals(1, dao.finish(next, "COMPLETE"))
                assertFalse(dao.cancel(next))
            }
        } finally { db.close() }
    }
}
