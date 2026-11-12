package dev.aether.chatapp.core.models.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.core.data.DownloadRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** WorkManager's side of a download; the work itself is [DownloadRun]. */
class DownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo =
        foreground(inputData.getString("file") ?: "model", 0, inputData.getLong("size", 0))

    override suspend fun doWork(): Result {
        val id = inputData.getString("id") ?: return Result.failure()
        val result = DownloadRun.from(applicationContext).run(
            id = id,
            attempt = runAttemptCount,
            isStopped = { isStopped },
            stoppedByApp = { stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP },
            onStart = { row ->
                // Android 12+ refuses a foreground service to an app in the
                // background, as when WorkManager reruns the download after the
                // process was killed. Download as plain background work then: if
                // the system stops it, the run re-queues it and the next run
                // resumes from the .part file.
                runCatching { setForeground(foreground(row.file, row.bytesDone, row.sizeBytes)) }
            },
            onProgress = { row, done, total ->
                DownloadNotification.post(applicationContext, id, row.file, done, total)
            },
        )
        return when (result) {
            RunResult.SUCCESS -> Result.success()
            RunResult.RETRY -> Result.retry()
            RunResult.FAILURE -> Result.failure()
        }
    }

    private fun foreground(file: String, done: Long, total: Long): ForegroundInfo =
        ForegroundInfo(
            DownloadRepository.NOTIFICATION_ID,
            DownloadNotification.build(applicationContext, inputData.getString("id").orEmpty(), file, done, total),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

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
