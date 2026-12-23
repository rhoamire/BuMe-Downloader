package app.kpoparchive

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "posts", indices = [Index(value = ["url"])])
data class PostEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val url: String, val platform: String, val status: String = "PENDING", val error: String? = null, val createdAt: Long = System.currentTimeMillis(), @ColumnInfo(defaultValue = "'best'") val videoQuality: String = "best",
    @ColumnInfo(defaultValue = "'orig'") val xPhotoSize: String = "orig",
    val batchId: String? = null,
    val author: String? = null,
    val published: String? = null,
    @ColumnInfo(defaultValue = "0") val retryRequested: Boolean = false,
)

@Entity(tableName = "images", indices = [Index(value = ["postId", "position"], unique = true)])
data class ImageEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val postId: Long, val position: Int, val sourceUrl: String, val filename: String, val mediaType: String = "IMAGE", val requestHeadersJson: String? = null, val audioSourceUrl: String? = null, val audioHeadersJson: String? = null, val state: String = "PENDING", val progress: Int = 0, val outputUri: String? = null, val sha256: String? = null, val error: String? = null, val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "0") val expectedWidth: Int = 0,
    @ColumnInfo(defaultValue = "0") val expectedHeight: Int = 0,
    @ColumnInfo(defaultValue = "0") val expectsAudio: Boolean = false,
    val sourceMediaId: String? = null,
)

@Dao interface ArchiveDao {
    @Query("SELECT * FROM posts WHERE status IN ('PENDING','DOWNLOADING') ORDER BY id LIMIT 1")
    suspend fun nextPost(): PostEntity?

    @Query("UPDATE posts SET status='DOWNLOADING',error=NULL WHERE id=:id AND status IN ('PENDING','DOWNLOADING')")
    suspend fun start(id: Long): Int

    @Query("UPDATE posts SET url=:url,platform=:platform,author=:author,published=:published WHERE id=:id")
    suspend fun identify(id: Long, url: String, platform: String, author: String?, published: String?)

    @Query("UPDATE posts SET status='PENDING',error=NULL,retryRequested=1,batchId=NULL WHERE id=:id AND status IN ('FAILED','PARTIAL')")
    suspend fun retryPost(id: Long): Int

    @Query("UPDATE posts SET status='FAILED',error=:error WHERE batchId=:batch AND id>:id AND platform IN ('INSTAGRAM','INSTAGRAM_REEL') AND status='PENDING'")
    suspend fun stopInstagramBatch(batch: String, id: Long, error: String)

    @Query("SELECT * FROM posts ORDER BY id DESC") fun posts(): Flow<List<PostEntity>>
    @Query("SELECT * FROM images ORDER BY createdAt DESC") fun images(): Flow<List<ImageEntity>>
    @Query("SELECT * FROM images WHERE postId=:id ORDER BY position") suspend fun imagesFor(id: Long): List<ImageEntity>
    @Query("SELECT id FROM images WHERE sha256=:hash LIMIT 1") suspend fun imageWithHash(hash: String): Long?
    @Query("UPDATE images SET state='PENDING',progress=0 WHERE postId=:id AND state='DOWNLOADING'") suspend fun resetInterrupted(id: Long)
    @Query("SELECT * FROM posts WHERE id=:id") suspend fun post(id: Long): PostEntity?
    @Query("SELECT * FROM posts WHERE url=:url ORDER BY createdAt DESC,id DESC LIMIT 1") suspend fun postByUrl(url: String): PostEntity?
    @Query("SELECT * FROM posts WHERE url=:url AND platform=:platform AND status IN ('PENDING','DOWNLOADING','PAUSED') LIMIT 1") suspend fun activePost(url: String, platform: String): PostEntity?
    @Query("SELECT status FROM posts WHERE id=:id") suspend fun postStatus(id: Long): String?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addPost(post: PostEntity): Long
    @Insert suspend fun addImages(images: List<ImageEntity>)
    @Query("UPDATE posts SET status=:status,error=:error WHERE id=:id AND status='DOWNLOADING'")
    suspend fun finish(id: Long, status: String, error: String? = null): Int
    @Query("UPDATE posts SET status='PENDING' WHERE id=:id AND status='PAUSED'")
    suspend fun resume(id: Long): Int
    @Query("UPDATE posts SET status='CANCELLED',error=NULL WHERE id=:id AND status IN ('PENDING','DOWNLOADING','PAUSED')")
    suspend fun cancelPost(id: Long): Int
    @Query("UPDATE images SET state='CANCELLED',progress=0,error=NULL WHERE postId=:id AND state NOT IN ('COMPLETE','DUPLICATE')")
    suspend fun cancelUnfinished(id: Long)
    @Transaction
    suspend fun cancel(id: Long): Boolean {
        if (cancelPost(id) == 0) return false
        cancelUnfinished(id)
        return true
    }
    @Query("UPDATE images SET state=:state,progress=:progress,error=:error,outputUri=:uri,sha256=:hash WHERE id=:id AND state!='CANCELLED'") suspend fun imageState(id: Long, state: String, progress: Int = 0, error: String? = null, uri: String? = null, hash: String? = null): Int
    @Query("UPDATE posts SET status='PAUSED' WHERE id=:id AND status IN ('PENDING','DOWNLOADING')")
    suspend fun pause(id: Long)
    @Query("UPDATE images SET filename=:filename,mediaType=:mediaType WHERE id=:id") suspend fun refreshFilename(id: Long, filename: String, mediaType: String)
}

@Database(entities = [PostEntity::class, ImageEntity::class], version = 9, exportSchema = false)
abstract class ArchiveDb : RoomDatabase() { abstract fun dao(): ArchiveDao }

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE images ADD COLUMN mediaType TEXT NOT NULL DEFAULT 'IMAGE'")
        db.execSQL("ALTER TABLE images ADD COLUMN requestHeadersJson TEXT")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        addImageColumnIfMissing(db, "audioSourceUrl")
        addImageColumnIfMissing(db, "audioHeadersJson")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        addImageColumnIfMissing(db, "audioSourceUrl")
        addImageColumnIfMissing(db, "audioHeadersJson")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP INDEX IF EXISTS index_posts_url")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_posts_url ON posts(url)")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE posts ADD COLUMN videoQuality TEXT NOT NULL DEFAULT 'best'")
    }
}

private fun addImageColumnIfMissing(db: SupportSQLiteDatabase, column: String) {
    val exists = db.query("PRAGMA table_info(images)").use { cursor ->
        val nameIndex = cursor.getColumnIndex("name")
        var found = false
        while (!found && cursor.moveToNext()) found = cursor.getString(nameIndex) == column
        found
    }
    if (!exists) db.execSQL("ALTER TABLE images ADD COLUMN $column TEXT")
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE images ADD COLUMN expectedWidth INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE images ADD COLUMN expectedHeight INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE images ADD COLUMN expectsAudio INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE images ADD COLUMN sourceMediaId TEXT")
    }
}

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE posts ADD COLUMN xPhotoSize TEXT NOT NULL DEFAULT 'orig'")
        db.execSQL("ALTER TABLE posts ADD COLUMN batchId TEXT")
        db.execSQL("ALTER TABLE posts ADD COLUMN retryRequested INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE posts ADD COLUMN author TEXT")
        db.execSQL("ALTER TABLE posts ADD COLUMN published TEXT")
    }
}
