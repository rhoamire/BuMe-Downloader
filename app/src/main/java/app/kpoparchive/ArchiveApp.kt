package app.kpoparchive

import android.app.Application
import androidx.room.Room
import androidx.work.*
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.util.concurrent.TimeUnit

class ArchiveApp: Application() {
    lateinit var db: ArchiveDb; private set
    override fun onCreate() { super.onCreate(); if (!Python.isStarted()) Python.start(AndroidPlatform(this)); db = Room.databaseBuilder(this, ArchiveDb::class.java, "archive.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build() }
    fun enqueue(postId: Long) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>().setInputData(workDataOf("postId" to postId)).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        // Keep queue order, but don't let a failed or cancelled old chain block every later item.
        WorkManager.getInstance(this).beginUniqueWork("archive-queue", ExistingWorkPolicy.APPEND_OR_REPLACE, request).enqueue()
    }
}
