package dev.aether.chatapp.core.models.download

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadStopTest {
    @Test
    fun aStopByTheAppKeepsTheStateItSet() {
        assertEquals(StopAction.KEEP_STATE, stopOf(IOException("closed"), true, true, 0).action)
    }

    @Test
    fun aStopByTheSystemGoesBackToTheQueue() {
        assertEquals(StopAction.REQUEUE, stopOf(IOException("Canceled"), true, false, 0).action)
        assertEquals(StopAction.REQUEUE, stopOf(CancellationException("paused"), false, false, 0).action)
    }

    @Test
    fun aDroppedConnectionIsRetriedAFewTimesThenFails() {
        val e = SocketTimeoutException("timeout")
        assertEquals(StopAction.RETRY, stopOf(e, false, false, MAX_NETWORK_RETRIES - 1).action)
        val last = stopOf(e, false, false, MAX_NETWORK_RETRIES)
        assertEquals(StopAction.FAIL, last.action)
        assertEquals("The connection kept dropping (timeout). Resume to try again.", last.error)
    }

    @Test
    fun aDownloadErrorFailsAtOnceWithItsMessage() {
        val stop = stopOf(DownloadException("The SHA-256 does not match (got 00)."), false, false, 0)
        assertEquals(Stop(StopAction.FAIL, "The SHA-256 does not match (got 00)."), stop)
    }

    @Test
    fun anythingElseFails() {
        assertEquals(Stop(StopAction.FAIL, "boom"), stopOf(IllegalStateException("boom"), false, false, 0))
    }
}
