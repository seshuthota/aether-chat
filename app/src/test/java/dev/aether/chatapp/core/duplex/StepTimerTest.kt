package dev.aether.chatapp.core.duplex

import org.junit.Assert.assertEquals
import org.junit.Test

class StepTimerTest {
    private var t = 0L
    private val timer = StepTimer { t }

    private fun ms(v: Long) = v * 1_000_000

    @Test
    fun aStepIsFromTheHandOverToItsLastEventNotTheWaitAfter() {
        // The first block: no step, no event.
        timer.blockDone(); t = ms(0); timer.blockStarts()
        t = ms(80); timer.blockDone(); timer.blockStarts()
        assertEquals(0, timer.count)
        // A 50 ms step (two events), then a 30 ms wait for the microphone.
        t = ms(110); timer.event()
        t = ms(130); timer.event()
        t = ms(160); timer.blockDone(); timer.blockStarts()
        // A 70 ms step.
        t = ms(230); timer.event()
        t = ms(240); timer.blockDone()
        assertEquals(2, timer.count)
        assertEquals(60.0, timer.averageMs, 1e-9)
    }

    @Test
    fun theRecentAverageIsOverTheLast25Steps() {
        repeat(StepTimer.RECENT) {
            timer.blockStarts(); t += ms(40); timer.event(); t += ms(40); timer.blockDone()
        }
        assertEquals(40.0, timer.recentMs, 1e-9)
    }
}
