package dev.aether.chatapp.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsFormatTest {
    private fun stats(
        prefillTokens: Int = 430,
        prefillMs: Double = 400.0,
        decodeTokens: Int = 34,
        decodeMs: Double = 1000.0,
        reusedTokens: Int = 0,
        finish: FinishReason = FinishReason.END_OF_TURN,
    ) = ChatStats(prefillTokens, prefillMs, decodeTokens, decodeMs, reusedTokens, decodeTokens, finish)

    @Test
    fun prefillDecodeAndReuse() {
        val line = formatStats(stats(reusedTokens = 412))
        assertEquals("prefill 430 tok in 400 ms · 34.0 tok/s · reused 412", line)
    }

    @Test
    fun noDecodeOnAnEmptyReply() {
        val line = formatStats(stats(decodeTokens = 0, decodeMs = 0.0, finish = FinishReason.CANCELLED))
        assertEquals("prefill 430 tok in 400 ms · stopped", line)
    }

    @Test
    fun cutAtTheLengthLimit() {
        val line = formatStats(stats(finish = FinishReason.LENGTH))
        assertTrue(line.endsWith(" · cut at limit"))
    }

    @Test
    fun noReuseSuffixWhenNothingWasReused() {
        assertFalse(formatStats(stats()).contains("reused"))
    }
}
