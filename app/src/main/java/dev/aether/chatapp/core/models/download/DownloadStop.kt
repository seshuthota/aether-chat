package dev.aether.chatapp.core.models.download

import java.io.IOException
import kotlinx.coroutines.CancellationException

/** What a download run does with its row when it ends without the file. */
enum class StopAction {
    /** Pause, cancel or a re-enqueue: the caller already set the state; keep it, save the bytes. */
    KEEP_STATE,

    /** The system stopped it (Wi-Fi lost, heat, a time limit): back to QUEUED, the scheduler runs it again. */
    REQUEUE,

    /** A dropped connection: back to QUEUED and ask the scheduler for a retry with backoff. */
    RETRY,

    /** Stopped for good: FAILED with [Stop.error] for the library. */
    FAIL,
}

data class Stop(val action: StopAction, val error: String? = null)

/**
 * Maps how a run ended to what happens to its row. Shared by the WorkManager
 * worker and, on Android 14+, the user-initiated job (docs/user-initiated-downloads.md).
 *
 * @param stopped the scheduler stopped the run (worker `isStopped`, job `onStopJob`).
 * @param stoppedByApp the app itself stopped it (pause, cancel, re-enqueue).
 * @param attempt how many times this download already ran (0 on the first run).
 */
fun stopOf(e: Exception, stopped: Boolean, stoppedByApp: Boolean, attempt: Int): Stop = when {
    stopped && stoppedByApp -> Stop(StopAction.KEEP_STATE)
    // Whatever the cancelled read threw belongs to the stop, not to the download.
    stopped || e is CancellationException -> Stop(StopAction.REQUEUE)
    e is IOException && e !is DownloadException && attempt < MAX_NETWORK_RETRIES -> Stop(StopAction.RETRY)
    e is DownloadException -> Stop(StopAction.FAIL, e.message.orEmpty())
    e is IOException -> Stop(
        StopAction.FAIL,
        "The connection kept dropping (${e.message ?: e.javaClass.simpleName}). Resume to try again.",
    )
    else -> Stop(StopAction.FAIL, e.message)
}

const val MAX_NETWORK_RETRIES = 5
