package dev.aether.chatapp.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilySamplingTest {
    @Test
    fun eachFamilyGetsItsOwnSampling() {
        assertEquals(FamilySamplings.QWEN2, FamilySamplings.of("qwen2", "Qwen2"))
        assertEquals(FamilySamplings.QWEN3, FamilySamplings.of("qwen3", "Qwen3"))
        assertEquals(FamilySamplings.QWEN3, FamilySamplings.of("qwen35", "Qwen3.5"))
        assertEquals(FamilySamplings.SMOLLM2, FamilySamplings.of("llama", "SmolLM2"))
        assertEquals(FamilySamplings.LFM3, FamilySamplings.of("lfm3", "LFM3"))
        assertEquals(FamilySamplings.GEMMA3, FamilySamplings.of("gemma3", "Gemma 3"))
        assertEquals(FamilySamplings.GEMMA4, FamilySamplings.of("gemma4", "Gemma 4"))
        assertEquals(FamilySamplings.LLAMA3, FamilySamplings.of("llama", "Llama"))
        assertEquals(FamilySamplings.OTHER, FamilySamplings.of("unknown", "Something else"))
        assertEquals(20, FamilySamplings.QWEN2.topK)
        assertEquals(1.1f, FamilySamplings.QWEN2.repeatPenalty)
    }

    @Test
    fun reasoningGetsExtraReplyTokens() {
        val lfm3 = FamilySamplings.LFM3
        val qwen = FamilySamplings.QWEN2
        assertTrue(thinkingOn(-1, lfm3))
        assertFalse(thinkingOn(0, lfm3))
        assertFalse(thinkingOn(-1, qwen))
        assertTrue(thinkingOn(1, qwen))
        assertTrue(thinkingOn(-1, FamilySamplings.QWEN3))
        assertFalse(thinkingOn(0, FamilySamplings.QWEN3))
        assertEquals(512 + THINKING_ALLOWANCE, replyBudget(512, -1, lfm3, 4096))
        assertEquals(512, replyBudget(512, 0, lfm3, 4096))
        assertEquals(512, replyBudget(512, -1, qwen, 4096))
    }

    @Test
    fun aFixedBudgetNeverExceedsTheContext() {
        assertEquals(4096, replyBudget(4096, -1, FamilySamplings.LFM3, 4096))
        // Planning keeps at most half free, so a short prompt still fits.
        assertEquals(2048, replyReserve(4096, -1, FamilySamplings.LFM3, 4096))
    }

    /** Supra: a 512-token context and the default 512-token reply. */
    @Test
    fun aBudgetAsLargeAsTheContextLeavesRoomForThePrompt() {
        assertEquals(256, replyReserve(512, 0, FamilySamplings.QWEN2, 512))
        assertEquals(512, replyReserve(512, -1, FamilySamplings.QWEN2, 4096))
        assertEquals(1024, replyReserve(512, 1, FamilySamplings.LFM3, 2048))
        assertEquals(8, replyReserve(512, 0, FamilySamplings.QWEN2, 16))
    }

    @Test
    fun unlimitedTakesTheWholeContextAndReservesOnlyAMinimum() {
        assertEquals(4096, replyBudget(UNLIMITED_MAX_TOKENS, 0, FamilySamplings.QWEN2, 4096))
        assertEquals(MIN_REPLY_TOKENS, replyReserve(UNLIMITED_MAX_TOKENS, 0, FamilySamplings.QWEN2, 4096))
        assertEquals(32, replyReserve(UNLIMITED_MAX_TOKENS, 0, FamilySamplings.QWEN2, 32))
    }
}
