package com.fuwanime.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import com.fuwanime.R
import com.fuwanime.util.formatBytes
import com.fuwanime.util.localizedContext

/**
 * A single progress notification for the app's own downloader (the system DownloadManager used to provide this).
 * Shows "downloading N episodes", aggregate percent / bytes / speed, or "waiting for Wi-Fi". While the app process
 * is alive the download keeps running; the notification is cancelled when nothing is left in the queue.
 */
class DownloadNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var lastPostAt = 0L

    fun update(running: Int, pending: Int, total: Long, done: Long, speed: Long, wifiWaiting: Boolean) {
        if (running <= 0 && pending <= 0) {
            cancel()
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastPostAt < MIN_INTERVAL_MS) return
        lastPostAt = now
        runCatching {
            val nm = manager ?: return@runCatching
            if (Build.VERSION.SDK_INT >= 26) {
                val res = localizedContext(context).resources
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, res.getString(R.string.download_notification_channel), NotificationManager.IMPORTANCE_LOW),
                )
            }
            val res = localizedContext(context).resources
            val count = (running + pending).coerceAtLeast(1)
            val title = res.getQuantityString(R.plurals.download_notification_title, count, count)
            val progress = if (total > 0) {
                val pct = ((done.toFloat() / total) * 100).toInt().coerceIn(0, 100)
                res.getString(
                    R.string.download_notification_progress,
                    pct,
                    formatBytes(res, done),
                    formatBytes(res, total),
                    formatBytes(res, speed),
                )
            } else {
                res.getString(R.string.download_notification_preparing)
            }
            val text = if (wifiWaiting) res.getString(R.string.download_notification_waiting_wifi) else progress
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_fuwa)
                .setContentTitle(title)
                .setContentText(text)
                .setProgress(100, if (total > 0) ((done.toFloat() / total) * 100).toInt().coerceIn(0, 100) else 0, total <= 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setContentIntent(openAppIntent())
                .build()
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    fun cancel() {
        runCatching { manager?.cancel(NOTIFICATION_ID) }
    }

    private fun openAppIntent(): PendingIntent? {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            0,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private companion object {
        const val CHANNEL_ID = "downloads_progress"
        const val NOTIFICATION_ID = 0x0D01
        const val MIN_INTERVAL_MS = 900L
    }
}
