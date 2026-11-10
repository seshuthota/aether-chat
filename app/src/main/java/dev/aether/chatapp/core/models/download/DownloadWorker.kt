package dev.aether.chatapp.core.models.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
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
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.MainActivity
import dev.aether.chatapp.core.data.DownloadRepository
import dev.aether.chatapp.core.data.DownloadState
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    private var currentId: String? = null

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val file = inputData.getString("file") ?: "model"
        val size = inputData.getLong("size", 0)
        return foreground(file, 0, size)
    }

    override suspend fun doWork(): Result {
        val id = inputData.getString("id") ?: return Result.failure()
        currentId = id
        val app = applicationContext as AetherChatApp
        val container = app.container
        val dao = container.database.downloads()
        val row = dao.byId(id) ?: return Result.success()
        if (row.state == DownloadState.COMPLETE) return Result.success()

        dao.update(id, row.bytesDone, DownloadState.DOWNLOADING, null)
        try {
            setForeground(foreground(row.file, row.bytesDone, row.sizeBytes))
        } catch (e: Exception) {
            dao.update(id, row.bytesDone, DownloadState.FAILED, e.message)
            return Result.failure()
        }

        val token = container.tokenStore.current()
            ?: runCatching { container.tokenStore.load() }.getOrNull()
        var lastDbUpdate = 0L
        try {
            val target = File(row.targetPath)
            container.downloader.download(
                url = row.url,
                target = target,
                sha256 = row.sha256,
                expectedSize = row.sizeBytes,
                token = token,
                freeBytes = {
                    runCatching { StatFs(target.parentFile!!.absolutePath).availableBytes }
                        .getOrDefault(Long.MAX_VALUE)
                },
                onProgress = { done, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastDbUpdate > 500) {
                        lastDbUpdate = now
                        CoroutineScope(Dispatchers.IO).launch {
                            dao.updateBytesWhenIn(id, done, DownloadState.DOWNLOADING)
                        }
                    }
                    if (Build.VERSION.SDK_INT < 33 ||
                        ContextCompat.checkSelfPermission(
                            applicationContext,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) == PackageManager.PERMISSION_GRANTED
                    ) {
                        runCatching {
                            NotificationManagerCompat.from(applicationContext).notify(
                                DownloadRepository.NOTIFICATION_ID,
                                notification(row.file, done, total ?: 0L),
                            )
                        }
                    }
                },
                isCancelled = { isStopped },
            )

            container.models.recordDownloaded(target, row.repo, row.revision, row.file, row.sha256)
            dao.update(id, target.length(), DownloadState.COMPLETE, null)
            return Result.success()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                if (stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP) {
                    // Pause, cancel or a re-enqueue: the caller set the state.
                    dao.updateBytes(id, bytesOnDisk(row.targetPath))
                } else {
                    // Wi-Fi lost, or the system stopped it: WorkManager runs
                    // it again when its network is back.
                    dao.update(id, bytesOnDisk(row.targetPath), DownloadState.QUEUED, null)
                }
            }
            return Result.failure()
        } catch (e: Exception) {
            dao.update(id, bytesOnDisk(row.targetPath), DownloadState.FAILED, e.message)
            return Result.failure()
        }
    }

    /** The bytes kept so far: the `.part` file until the download is complete. */
    private fun bytesOnDisk(target: String): Long =
        maxOf(File("$target.part").length(), File(target).length())

    private fun foreground(file: String, done: Long, total: Long): ForegroundInfo =
        ForegroundInfo(
            DownloadRepository.NOTIFICATION_ID,
            notification(file, done, total),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

    private fun notification(file: String, done: Long, total: Long): Notification {
        ensureChannel()
        val open = PendingIntent.getActivity(
            applicationContext,
            0,
            Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val id = currentId ?: inputData.getString("id").orEmpty()
        val builder = NotificationCompat.Builder(applicationContext, DownloadRepository.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $file")
            .setContentText(if (total > 0) "${mib(done)} of ${mib(total)} MB" else "Starting…")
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
            builder.addAction(0, "Pause", action(ACTION_PAUSE, id))
            builder.addAction(0, "Cancel", action(ACTION_CANCEL, id))
        }
        return builder.build()
    }

    private fun action(action: String, id: String): PendingIntent = PendingIntent.getBroadcast(
        applicationContext,
        (action + id).hashCode(),
        Intent(applicationContext, DownloadActionReceiver::class.java)
            .setAction(action)
            .putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ensureChannel() {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                DownloadRepository.CHANNEL,
                "Model downloads",
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    private fun mib(bytes: Long) = bytes / (1024 * 1024)

    companion object {
        const val EXTRA_ID = "download_id"
        const val ACTION_PAUSE = "dev.aether.chatapp.PAUSE_DOWNLOAD"
        const val ACTION_CANCEL = "dev.aether.chatapp.CANCEL_DOWNLOAD"
    }
}

class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(DownloadWorker.EXTRA_ID) ?: return
        val app = context.applicationContext as AetherChatApp
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    DownloadWorker.ACTION_PAUSE -> app.container.downloads.pause(id)
                    DownloadWorker.ACTION_CANCEL -> app.container.downloads.cancel(id)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
