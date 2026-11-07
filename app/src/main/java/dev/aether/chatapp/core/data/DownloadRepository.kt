package dev.aether.chatapp.core.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.aether.chatapp.core.models.download.DownloadWorker
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.Flow

class DownloadRepository(
    private val context: Context,
    private val dao: DownloadDao,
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
    }

    private fun enqueue(row: DownloadEntity) {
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
                    // data for this download (the setting lands in M4).
                    .setRequiredNetworkType(NetworkType.UNMETERED)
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
