package app.kpoparchive

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo

internal class DownloadNotification(context: Context) {
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val builder = NotificationCompat.Builder(context, "downloads")
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle("BuMe Downloader")
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

    init {
        manager.createNotificationChannel(NotificationChannel("downloads", "Download progress",
            NotificationManager.IMPORTANCE_LOW))
    }

    private fun build(label: String, done: Int, total: Int) =
        builder.setContentText(label).setProgress(total, done, total == 0).build()

    fun info(label: String) = ForegroundInfo(42, build(label, 0, 0),
        if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)

    fun update(label: String, done: Int = 0, total: Int = 0) {
        if (manager.areNotificationsEnabled()) manager.notify(42, build(label, done, total))
    }
}
