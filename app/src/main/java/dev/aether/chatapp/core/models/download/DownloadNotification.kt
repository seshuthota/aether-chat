package dev.aether.chatapp.core.models.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.aether.chatapp.MainActivity
import dev.aether.chatapp.core.data.DownloadRepository

/** The download progress notification, with Pause and Cancel; shared by the worker and the job. */
object DownloadNotification {
    fun build(context: Context, id: String, file: String, done: Long, total: Long): Notification {
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, DownloadRepository.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $file")
            .setContentText(if (total > 0) "${sizeLabel(done)} of ${sizeLabel(total)}" else "Starting…")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (total > 0) {
            builder.setProgress(100, ((done * 100) / total).toInt().coerceIn(0, 100), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        if (id.isNotBlank()) {
            builder.addAction(0, "Pause", action(context, DownloadWorker.ACTION_PAUSE, id))
            builder.addAction(0, "Cancel", action(context, DownloadWorker.ACTION_CANCEL, id))
        }
        return builder.build()
    }

    /** Posts or updates the notification, if the app may post notifications. */
    fun post(context: Context, id: String, file: String, done: Long, total: Long) {
        val allowed = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!allowed) return
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(DownloadRepository.NOTIFICATION_ID, build(context, id, file, done, total))
        }
    }

    private fun action(context: Context, action: String, id: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            (action + id).hashCode(),
            Intent(context, DownloadActionReceiver::class.java)
                .setAction(action)
                .putExtra(DownloadWorker.EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(DownloadRepository.CHANNEL, "Model downloads", NotificationManager.IMPORTANCE_LOW),
        )
    }

    /** Decimal units, as the Library and the catalog show sizes (see bytesLabel). */
    internal fun sizeLabel(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> String.format(java.util.Locale.US, "%.1f GB", bytes / 1e9)
        else -> String.format(java.util.Locale.US, "%.0f MB", bytes / 1e6)
    }
}
