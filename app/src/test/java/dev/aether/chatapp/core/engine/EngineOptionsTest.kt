package dev.aether.chatapp.core.engine

import dev.aether.AetherException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineOptionsTest {
    // The C ABI's AETHER_ERR_* codes, as AetherException maps them.
    private fun err(code: Int) = AetherException(code, "x")

    @Test
    fun onlyABackendThatCannotRunTheModelFallsBackToTheCpu() {
        assertTrue(cpuMayLoad(err(5))) // UNSUPPORTED
        assertTrue(cpuMayLoad(err(4))) // BACKEND
        assertFalse(cpuMayLoad(err(2))) // LOAD: a bad file fails on the CPU too
        assertFalse(cpuMayLoad(err(1))) // ARGUMENT
        assertFalse(cpuMayLoad(err(99))) // UNKNOWN
        assertFalse(cpuMayLoad(IOException("not the engine's")))
    }

    @Test
    fun samplingBecomesOneCallsOptions() {
        val o = Sampling(
            temperature = 0.2f, topP = 0.8f, maxTokens = 300, seed = 7, lookup = 3,
            hideThink = true, thinking = false, topK = 20, minP = 0.05f, repeatPenalty = 1.1f, repeatLastN = 32,
        ).toOptions()
        assertEquals(300, o.maxTokens)
        assertEquals(7L, o.seed)
        assertEquals(0.2f, o.temperature)
        assertEquals(0.8f, o.topP)
        assertEquals(20, o.topK)
        assertEquals(0.05f, o.minP)
        assertEquals(1.1f, o.repeatPenalty)
        assertEquals(32, o.repeatLastN)
        assertEquals(3, o.lookup)
        assertEquals(false, o.thinking)
        assertTrue(o.hideThink)
    }

    @Test
    fun seedZeroAndNegativeTopKTakeTheEnginesDefaults() {
        val o = Sampling(seed = 0, topK = -1).toOptions()
        assertNull(o.seed)
        assertNull(o.topK)
    }

    @Test
    fun progressShowsOnlyForALongPromptBeforeTheFirstToken() {
        val start = LiveReply(startedNs = 0, firstTokenNs = null, tokens = 0, lastTokenNs = null)
        assertNull(start.readingPrompt)
        assertNull(start.copy(promptDone = 0, promptTotal = 200).readingPrompt) // one chunk
        assertEquals(0.25f, start.copy(promptDone = 256, promptTotal = 1024).readingPrompt)
        assertNull(start.copy(promptDone = 1024, promptTotal = 1024).readingPrompt)
        assertNull(start.copy(promptDone = 256, promptTotal = 1024, firstTokenNs = 5).readingPrompt)
    }
}
