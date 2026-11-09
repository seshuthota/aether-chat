package dev.aether.chatapp.ui

import dev.aether.chatapp.core.chat.ChatStats
import dev.aether.chatapp.core.chat.FinishReason
import dev.aether.chatapp.core.engine.LiveReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatsPanelTest {
    @Test
    fun liveSpeedCountsTheTokensAfterTheFirst() {
        // Started at 0, first token at 600 ms, 11th token one second later.
        val live = LiveReply(startedNs = 0, firstTokenNs = 600_000_000, tokens = 11, lastTokenNs = 1_600_000_000)

        val n = liveNumbers(live, promptTokens = 20)

        assertEquals(10.0, n.decodeTokPerS!!, 1e-9)
        assertEquals(600L, n.ttftMs)
        assertEquals(20, n.promptTokens)
        assertEquals(11, n.outTokens)
        assertNull(n.prefillTokPerS)
    }

    @Test
    fun beforeTheFirstTokenThereIsNoSpeedOrTtft() {
        val n = liveNumbers(LiveReply(startedNs = 0, firstTokenNs = null, tokens = 0, lastTokenNs = null), promptTokens = 5)

        assertNull(n.decodeTokPerS)
        assertNull(n.ttftMs)
        assertEquals(0, n.outTokens)
    }

    @Test
    fun finalNumbersComeFromTheEngineStats() {
        val stats = ChatStats(
            prefillTokens = 10,
            prefillMs = 500.0,
            decodeTokens = 40,
            decodeMs = 2_000.0,
            reusedTokens = 30,
            replyTokens = 40,
            finish = FinishReason.END_OF_TURN,
        )

        val n = finalNumbers(stats)

        assertEquals(40, n.promptTokens)
        assertEquals(40, n.outTokens)
        assertEquals(20.0, n.decodeTokPerS!!, 1e-9)
        assertEquals(20.0, n.prefillTokPerS!!, 1e-9)
        assertEquals(550L, n.ttftMs)
    }
}
