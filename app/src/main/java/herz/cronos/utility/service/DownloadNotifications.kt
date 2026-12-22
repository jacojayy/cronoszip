package herz.cronos.utility.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import herz.cronos.utility.download.DownloadLogic
import herz.cronos.utility.download.DownloadStatus
import herz.cronos.utility.download.DownloadTask
import herz.cronos.utility.util.formatBytes
import herz.cronos.utility.util.formatSpeed

/** Progress and completion notifications for the download manager. */
object DownloadNotifications {
    private const val CHANNEL_ID = "downloads"
    const val PROGRESS_ID = 4201
    private const val RESULT_ID = 4202

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Shows progress and completion of downloads."
        manager.createNotificationChannel(channel)
    }

    fun ongoing(context: Context, task: DownloadTask?): Notification {
        ensureChannel(context)
        val title = task?.fileName ?: "Preparing download"
        val text = when {
            task == null -> "Starting download…"
            task.status == DownloadStatus.Downloading && task.totalBytes > 0L ->
                "${task.percent}% · ${formatSpeed(task.speedBps)} · ${DownloadLogic.formatEta(task.etaSeconds)}"
            task.status == DownloadStatus.Downloading -> "Downloading… ${formatBytes(task.downloadedBytes)}"
            task.status == DownloadStatus.Queued -> "Queued"
            task.status == DownloadStatus.Paused -> "Paused · ${task.percent}%"
            task.status == DownloadStatus.Completed -> "Complete · ${formatBytes(task.downloadedBytes)}"
            task.status == DownloadStatus.Failed -> task.error ?: "Failed"
            else -> ""
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        if (task != null && task.status == DownloadStatus.Downloading && task.totalBytes <= 0L) {
            builder.setProgress(0, 0, true)
        } else {
            builder.setProgress(100, task?.percent ?: 0, false)
        }
        return builder.build()
    }

    @Suppress("MissingPermission")
    fun update(context: Context, task: DownloadTask) {
        ensureChannel(context)
        runCatching { NotificationManagerCompat.from(context).notify(PROGRESS_ID, ongoing(context, task)) }
    }

    @Suppress("MissingPermission")
    fun postResult(context: Context, title: String, text: String) {
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(RESULT_ID, notification) }
    }

    private fun openAppIntent(context: Context): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
