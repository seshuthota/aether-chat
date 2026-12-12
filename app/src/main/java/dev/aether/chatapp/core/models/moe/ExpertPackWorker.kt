package dev.aether.chatapp.core.models.moe

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.aether.Aether
import dev.aether.chatapp.MainActivity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * WorkManager's side of [buildExpertPack]: a foreground notification while
 * the engine writes the pack (8.2 GB for MiniCPM5), and progress read from
 * the size of the file it is writing.
 */
class ExpertPackWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val name get() = inputData.getString(NAME) ?: "the model"

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(0, 0)

    override suspend fun doWork(): Result = coroutineScope {
        val model = File(inputData.getString(MODEL) ?: return@coroutineScope Result.failure())
        val total = inputData.getLong(TOTAL, 0)
        // Refused when WorkManager reruns this with the app in the background
        // (see DownloadWorker): it then runs as plain background work.
        runCatching { setForeground(foreground(0, total)) }
        val partial = ExpertPaths(model).packPartial
        val progress = launch {
            while (true) {
                val done = partial.length()
                setProgress(workDataOf(DONE to done, TOTAL to total))
                post(done, total)
                delay(500)
            }
        }
        val error = try {
            withContext(Dispatchers.IO) {
                buildExpertPack(
                    model = model,
                    freeBytes = { StatFs(it.absolutePath).availableBytes },
                    write = { from, to -> Aether.packExperts(from.path, to.path) },
                )
            }
        } finally {
            progress.cancel()
        }
        if (error == null) Result.success() else Result.failure(workDataOf(ERROR to error))
    }

    private fun foreground(done: Long, total: Long) = ForegroundInfo(
        NOTIFICATION_ID,
        notification(done, total),
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
    )

    private fun post(done: Long, total: Long) {
        val allowed = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!allowed || isStopped) return
        runCatching { NotificationManagerCompat.from(applicationContext).notify(NOTIFICATION_ID, notification(done, total)) }
    }

    private fun notification(done: Long, total: Long): Notification {
        val context = applicationContext
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Model preparation", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Preparing $name")
            .setContentText("Building its expert pack, once")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0, total <= 0)
            .build()
    }

    companion object {
        const val MODEL = "model"
        const val NAME = "name"
        const val DONE = "done"
        const val TOTAL = "total"
        const val ERROR = "error"
        private const val CHANNEL = "model-preparation"
        private const val NOTIFICATION_ID = 43
    }
}
