package app.kpoparchive

import android.app.Application
import androidx.room.Room
import androidx.work.*
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ArchiveApp: Application() {
    internal val updates by lazy { AppUpdates(this) }
    internal val activeTransfers = java.util.concurrent.ConcurrentHashMap<Long, okhttp3.Call>()

    internal fun cancelDownload(id: Long) {
        queueScope.launch {
            if (db.dao().cancel(id)) activeTransfers[id]?.cancel()
        }
    }
    val queueScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var db: ArchiveDb; private set
    override fun onCreate() {
        super.onCreate()
        SessionVault.removeLegacySessions(this)
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
        db = Room.databaseBuilder(this, ArchiveDb::class.java, "archive.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9).build()
        // Recover a committed batch even if the process stopped before WorkManager was notified.
        queueScope.launch { if (db.dao().nextPost() != null) enqueue() }
    }

    fun enqueue() {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        // A single worker drains Room in submission order. Appending closes the race
        // between the last empty read and a new submission while the worker exits.
        WorkManager.getInstance(this).beginUniqueWork("archive-queue", ExistingWorkPolicy.APPEND_OR_REPLACE, request).enqueue()
    }
}
