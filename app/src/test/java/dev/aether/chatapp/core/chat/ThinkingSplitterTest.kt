package dev.aether.chatapp.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingSplitterTest {
    /** Fed whole, and one character at a time (every tag split): the same result. */
    private fun split(text: String, startsInside: Boolean, ended: Boolean = true, mayThink: Boolean = true): Pair<String, String> {
        val results = listOf(listOf(text), text.map { it.toString() }).map { pieces ->
            val s = ThinkingSplitter(startsInside, mayThink)
            pieces.forEach(s::feed)
            s.finish(ended)
            s.thinking to s.answer
        }
        assertEquals(results[0], results[1])
        return results[0]
    }

    @Test
    fun aSpanThePromptOpened() =
        assertEquals("Two and two.\n" to "Four.", split("Two and two.\n</think>\n\nFour.", startsInside = true))

    @Test
    fun aSpanTheModelOpens() =
        assertEquals("Hm.\n" to "Four.", split("<think>\nHm.\n</think>\n\nFour.", startsInside = false))

    @Test
    fun gemmasChannelLosesItsName() {
        assertEquals("Hm." to "Four.", split("<|channel>thought\nHm.<channel|>Four.", startsInside = false))
        assertEquals("" to "Four.", split("<|channel>thought\n<channel|>Four.", startsInside = false))
    }

    @Test
    fun aReplyWithoutReasoningIsUntouched() {
        assertEquals("" to " a < b and <thin air", split(" a < b and <thin air", startsInside = false))
        assertEquals("" to "", split("", startsInside = true))
    }

    @Test
    fun reasoningCutShortIsNotTheAnswer() =
        assertEquals("Still going" to "", split("Still going", startsInside = true, ended = false))

    /** A model with another template, which answers at once: nothing may hide the answer. */
    @Test
    fun anAnswerIsNeverLostToAWrongStart() =
        assertEquals("" to "Four.", split("Four.", startsInside = true, ended = true))

    @Test
    fun aCloseNothingOpenedEndsReasoning() =
        assertEquals("Hm." to "Four.", split("Hm.</think>Four.", startsInside = false))

    @Test
    fun withThinkingOffTheTagIsText() =
        assertEquals("" to "Write </think> to close it.", split("Write </think> to close it.", startsInside = false, mayThink = false))

    @Test
    fun theStreamShowsEachPartAsItComes() {
        val s = ThinkingSplitter(startsInside = true)
        s.feed("Hm")
        assertEquals("Hm" to "", s.thinking to s.answer)
        assertTrue(s.inside)
        s.feed(".</thi")
        assertEquals("Hm.", s.thinking)
        s.feed("nk>\n\nFo")
        assertEquals("Hm." to "Fo", s.thinking to s.answer)
        assertFalse(s.inside)
    }

    @Test
    fun theTemplatesThatOpenTheSpan() {
        assertTrue(promptOpensThinking("minicpm5_moe", -1))
        assertTrue(promptOpensThinking("lfm3", 1))
        assertFalse(promptOpensThinking("lfm3", 0))
        assertFalse(promptOpensThinking("qwen35", -1))
        assertTrue(promptOpensThinking("qwen35", 1))
        assertFalse(promptOpensThinking("qwen3", 1))
        assertFalse(promptOpensThinking("gemma4", 1))
    }
}
