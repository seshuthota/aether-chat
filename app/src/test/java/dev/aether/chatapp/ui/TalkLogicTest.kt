package dev.aether.chatapp.ui

import dev.aether.chatapp.core.duplex.TalkEnd
import dev.aether.chatapp.core.duplex.TalkStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkLogicTest {
    @Test
    fun timeLeftUsesTheNominalRateFirstThenTheMeasuredOne() {
        // 4096 positions, 256 kept back: 3840 of room, 25 a second: 153 s.
        assertEquals(153, talkSecondsLeft(0, 4096, 0))
        assertEquals(153, talkSecondsLeft(0, 4096, 2_000))
        // After 10 s at 30 positions a second: (3840 - 300) / 30.
        assertEquals(118, talkSecondsLeft(300, 4096, 10_000))
        assertEquals(0, talkSecondsLeft(3900, 4096, 60_000))
        assertEquals(0, talkSecondsLeft(0, 0, 0))
    }

    @Test
    fun roomUsedIsAFraction() {
        assertEquals(0f, talkRoomUsed(0, 4096), 0f)
        assertEquals(0.5f, talkRoomUsed(1920, 4096), 1e-6f)
        assertEquals(1f, talkRoomUsed(5000, 4096), 0f)
    }

    @Test
    fun thePhoneIsWarmPastFivePercentLateOverTenSeconds() {
        val w = HotWindow()
        assertFalse(w.add(0, TalkStats(steps = 0, lateSteps = 0)))
        assertFalse("4% late", w.add(5_000, TalkStats(steps = 100, lateSteps = 4)))
        assertTrue("8% late", w.add(8_000, TalkStats(steps = 100, lateSteps = 8)))
        // The window moves on: the late steps were long ago.
        assertTrue(w.add(9_000, TalkStats(steps = 110, lateSteps = 8)))
        assertFalse(w.add(20_000, TalkStats(steps = 250, lateSteps = 9)))
        // Too few steps to judge.
        val fresh = HotWindow()
        fresh.add(0, TalkStats())
        assertFalse(fresh.add(1_000, TalkStats(steps = 10, lateSteps = 5)))
    }

    @Test
    fun everyEndReasonHasWords() {
        for (reason in TalkEnd.entries) assertTrue(endReasonText(reason, "x").isNotBlank())
        assertEquals("The talk failed: boom", endReasonText(TalkEnd.FAILED, "boom"))
        assertEquals("2:05", clock(125))
    }
}
