package dev.aether.chatapp.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilySamplingTest {
    @Test
    fun eachFamilyGetsItsOwnSampling() {
        assertEquals(FamilySamplings.QWEN2, FamilySamplings.of("qwen2", "Qwen2"))
        assertEquals(FamilySamplings.SMOLLM2, FamilySamplings.of("llama", "SmolLM2"))
        assertEquals(FamilySamplings.LFM3, FamilySamplings.of("lfm3", "LFM3"))
        assertEquals(FamilySamplings.GEMMA4, FamilySamplings.of("gemma4", "Gemma 4"))
        assertEquals(FamilySamplings.OTHER, FamilySamplings.of("llama", "Llama"))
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
        assertEquals(512 + THINKING_ALLOWANCE, replyBudget(512, -1, lfm3))
        assertEquals(512, replyBudget(512, 0, lfm3))
        assertEquals(512, replyBudget(512, -1, qwen))
    }
}
