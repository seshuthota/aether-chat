package dev.aether.chatapp.core.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.aether.chatapp.core.models.download.DownloadWorker
import dev.aether.chatapp.core.models.moe.ExpertPaths
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class DownloadRepository(
    private val context: Context,
    private val dao: DownloadDao,
    private val settings: AppSettingsStore,
) {
    val downloads: Flow<List<DownloadEntity>> = dao.observeAll()

    suspend fun create(
        repo: String,
        revision: String,
        file: String,
        url: String,
        sizeBytes: Long,
        sha256: String?,
        target: File,
    ): DownloadEntity {
        val row = DownloadEntity(
            id = UUID.randomUUID().toString(),
            repo = repo,
            revision = revision,
            file = file,
            url = url,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            bytesDone = 0,
            state = DownloadState.QUEUED,
            error = null,
            targetPath = target.absolutePath,
            createdAt = System.currentTimeMillis(),
        )
        dao.upsert(row)
        enqueue(row)
        return row
    }

    suspend fun resume(id: String) {
        val row = dao.byId(id) ?: return
        dao.update(id, row.bytesDone, DownloadState.QUEUED, null)
        enqueue(row)
    }

    suspend fun pause(id: String) {
        val row = dao.byId(id) ?: return
        dao.update(id, row.bytesDone, DownloadState.PAUSED, null)
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
    }

    suspend fun cancel(id: String) {
        val row = dao.byId(id) ?: return
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        File(row.targetPath).delete()
        File(row.targetPath + ".part").delete()
        dao.delete(id)
        // A model's predictor was downloaded for it: it goes too.
        val predictor = ExpertPaths(File(row.targetPath)).predictor.path
        if (predictor != row.targetPath) dao.byTarget(predictor)?.let { cancel(it.id) }
    }

    /**
     * Changes the mobile-data setting and re-enqueues the downloads still
     * waiting to start, so they wait for the new network (WorkManager keeps
     * the network constraint a request was enqueued with). Running downloads
     * keep going on the network they have.
     */
    suspend fun setAllowMobileData(value: Boolean) {
        settings.setAllowMobileData(value)
        dao.inState(DownloadState.QUEUED).forEach { enqueue(it) }
    }

    /**
     * Restarts the downloads that should be running but are not: queued ones
     * WorkManager holds in retry backoff, and rows left "downloading" by a
     * worker the system stopped or killed. Called when the app comes to the
     * foreground, where Android lets the download run again at once.
     * Downloads still waiting for their network keep waiting for it.
     */
    suspend fun restartStalled() {
        val work = WorkManager.getInstance(context)
        val rows = dao.inState(DownloadState.QUEUED) + dao.inState(DownloadState.DOWNLOADING)
        for (row in rows) {
            val running = work.getWorkInfosForUniqueWorkFlow(workName(row.id)).first()
                .any { it.state == WorkInfo.State.RUNNING }
            if (running) continue
            dao.update(row.id, row.bytesDone, DownloadState.QUEUED, null)
            enqueue(row)
        }
    }

    private suspend fun enqueue(row: DownloadEntity) {
        val network = if (settings.allowMobileData.first()) {
            NetworkType.CONNECTED
        } else {
            NetworkType.UNMETERED
        }
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(
                workDataOf(
                    "id" to row.id,
                    "file" to row.file,
                    "size" to row.sizeBytes,
                ),
            )
            .setConstraints(
                Constraints.Builder()
                    // PLAN.md 7.5: unmetered unless the user allows mobile
                    // data for downloads.
                    .setRequiredNetworkType(network)
                    .build(),
            )
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(workName(row.id), ExistingWorkPolicy.REPLACE, request)
    }

    private fun workName(id: String) = "$TAG-$id"

    companion object {
        const val TAG = "aether-download"
        const val CHANNEL = "model-downloads"
        const val NOTIFICATION_ID = 42
    }
}
