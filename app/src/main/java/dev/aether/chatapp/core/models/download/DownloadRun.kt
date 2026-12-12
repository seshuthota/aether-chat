package dev.aether.chatapp.core.models.download

import android.content.Context
import android.os.StatFs
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.core.data.DownloadDao
import dev.aether.chatapp.core.data.DownloadEntity
import dev.aether.chatapp.core.data.DownloadState
import dev.aether.chatapp.core.models.moe.ExpertPaths
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How a run ended, for the scheduler that ran it. */
enum class RunResult { SUCCESS, RETRY, FAILURE }

/**
 * One run of one download: the row's states, the [Downloader] call and the
 * model record. Nothing in here knows whether WorkManager or JobScheduler
 * runs it (docs/user-initiated-downloads.md, step 3).
 */
class DownloadRun(
    private val dao: DownloadDao,
    private val downloader: Downloader,
    private val token: suspend () -> String?,
    private val recordDownloaded: suspend (target: File, row: DownloadEntity) -> Unit,
    private val freeBytes: (dir: File) -> Long = { Long.MAX_VALUE },
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * @param onStart called once the row is DOWNLOADING (the worker asks for its foreground service here).
     * @param onProgress for the notification; called often, keep it cheap.
     * @param isStopped the scheduler stopped this run.
     * @param stoppedByApp read after a stop: the app stopped it (pause, cancel, re-enqueue).
     * @param attempt how many times this download ran before.
     */
    suspend fun run(
        id: String,
        attempt: Int,
        isStopped: () -> Boolean,
        stoppedByApp: () -> Boolean,
        onStart: suspend (DownloadEntity) -> Unit = {},
        onProgress: (row: DownloadEntity, done: Long, total: Long) -> Unit = { _, _, _ -> },
    ): RunResult {
        val row = dao.byId(id) ?: return RunResult.SUCCESS
        if (row.state == DownloadState.COMPLETE) return RunResult.SUCCESS

        dao.update(id, row.bytesDone, DownloadState.DOWNLOADING, null)
        onStart(row)

        val target = File(row.targetPath)
        var lastDbUpdate = 0L
        try {
            downloader.download(
                url = row.url,
                target = target,
                sha256 = row.sha256,
                expectedSize = row.sizeBytes,
                token = token(),
                freeBytes = { freeBytes(target.parentFile ?: target) },
                onProgress = { done, total ->
                    val t = now()
                    if (t - lastDbUpdate > 500) {
                        lastDbUpdate = t
                        CoroutineScope(Dispatchers.IO).launch {
                            dao.updateBytesWhenIn(id, done, DownloadState.DOWNLOADING)
                        }
                    }
                    onProgress(row, done, total ?: 0L)
                },
                isCancelled = isStopped,
            )
            recordDownloaded(target, row)
            dao.update(id, target.length(), DownloadState.COMPLETE, null)
            return RunResult.SUCCESS
        } catch (e: Exception) {
            // Once the run is stopped its coroutine is cancelled, so every
            // write below runs NonCancellable or it would never happen.
            return withContext(NonCancellable) {
                val stopped = isStopped()
                ended(id, row.targetPath, stopOf(e, stopped, stopped && stoppedByApp(), attempt))
            }
        }
    }

    private suspend fun ended(id: String, target: String, stop: Stop): RunResult {
        val bytes = bytesOnDisk(target)
        return when (stop.action) {
            StopAction.KEEP_STATE -> {
                dao.updateBytes(id, bytes)
                RunResult.FAILURE
            }
            StopAction.REQUEUE -> {
                dao.update(id, bytes, DownloadState.QUEUED, null)
                RunResult.FAILURE
            }
            StopAction.RETRY -> {
                dao.update(id, bytes, DownloadState.QUEUED, null)
                RunResult.RETRY
            }
            StopAction.FAIL -> {
                dao.update(id, bytes, DownloadState.FAILED, stop.error)
                RunResult.FAILURE
            }
        }
    }

    /** The bytes kept so far: the `.part` file until the download is complete. */
    private fun bytesOnDisk(target: String): Long =
        maxOf(File("$target.part").length(), File(target).length())

    companion object {
        fun from(context: Context): DownloadRun {
            val container = (context.applicationContext as AetherChatApp).container
            return DownloadRun(
                dao = container.database.downloads(),
                downloader = container.downloader,
                token = {
                    container.tokenStore.current()
                        ?: runCatching { container.tokenStore.load() }.getOrNull()
                },
                recordDownloaded = { target, row ->
                    // A predictor is not a model of its own: the library shows it on its model's row.
                    if (target.name.endsWith(ExpertPaths.PREDICTOR_SUFFIX)) {
                        container.experts.refresh()
                    } else {
                        container.models.recordDownloaded(target, row.repo, row.revision, row.file, row.sha256)
                    }
                },
                freeBytes = { dir ->
                    runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
                },
            )
        }
    }
}
