package dev.aether.chatapp.ui

import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.EngineState
import dev.aether.chatapp.core.engine.LiveReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyProgressTest {
    @Test
    fun eachStageHasItsWords() {
        val live = LiveReply(startedNs = 0, firstTokenNs = null, tokens = 0, lastTokenNs = null)
        assertEquals("Loading MiniCPM5…", waitingLabel(EngineState.Loading("MiniCPM5", Backend.CPU), null))
        assertEquals("Starting…", waitingLabel(EngineState.Idle, null))
        assertEquals("Reading your message…", waitingLabel(EngineState.Idle, live))
        assertEquals("Reading the prompt · 50%", waitingLabel(EngineState.Idle, live.copy(promptDone = 512, promptTotal = 1024)))
    }

    @Test
    fun theThinkingTime() {
        assertEquals("Thinking…", thinkingLabel(true, 300))
        assertEquals("Thinking · 12 s", thinkingLabel(true, 12_900))
        assertEquals("Thought for 1 min 5 s", thinkingLabel(false, 65_000))
        assertEquals("Thoughts", thinkingLabel(false, null))
    }

    @Test
    fun theWindowKeepsTheEndAndMovesInSteps() {
        val words = (0 until 2000).joinToString(" ")
        assertEquals("short", recentThinking("short"))
        val start = { n: Int -> recentThinking(words.take(n)).substringBefore(' ') }
        assertTrue(words.take(5000).endsWith(recentThinking(words.take(5000))))
        assertEquals(start(5000), start(5001))
        assertTrue(recentThinking(words.take(5000)).length in 500..1200)
    }
}
