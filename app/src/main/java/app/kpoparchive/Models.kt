package app.kpoparchive

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "posts", indices = [Index(value = ["url"])])
data class PostEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val url: String, val platform: String, val status: String = "PENDING", val error: String? = null, val createdAt: Long = System.currentTimeMillis(), @ColumnInfo(defaultValue = "'best'") val videoQuality: String = "best")

@Entity(tableName = "images", indices = [Index(value = ["postId", "position"], unique = true)])
data class ImageEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val postId: Long, val position: Int, val sourceUrl: String, val filename: String, val mediaType: String = "IMAGE", val requestHeadersJson: String? = null, val audioSourceUrl: String? = null, val audioHeadersJson: String? = null, val state: String = "PENDING", val progress: Int = 0, val outputUri: String? = null, val sha256: String? = null, val error: String? = null, val createdAt: Long = System.currentTimeMillis())

@Dao interface ArchiveDao {
    @Query("SELECT * FROM posts ORDER BY createdAt DESC") fun posts(): Flow<List<PostEntity>>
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
    @Query("UPDATE posts SET status=:status,error=:error WHERE id=:id") suspend fun postState(id: Long, status: String, error: String? = null)
    @Query("UPDATE images SET state=:state,progress=:progress,error=:error,outputUri=:uri,sha256=:hash WHERE id=:id") suspend fun imageState(id: Long, state: String, progress: Int = 0, error: String? = null, uri: String? = null, hash: String? = null)
    @Query("UPDATE images SET state='PENDING',progress=0,error=NULL WHERE id=:id") suspend fun retry(id: Long)
    @Query("UPDATE images SET filename=:filename,mediaType=:mediaType WHERE id=:id") suspend fun refreshFilename(id: Long, filename: String, mediaType: String)
}

@Database(entities = [PostEntity::class, ImageEntity::class], version = 6, exportSchema = false)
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
