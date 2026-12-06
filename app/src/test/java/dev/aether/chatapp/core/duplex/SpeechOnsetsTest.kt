package dev.aether.chatapp.core.duplex

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechOnsetsTest {
    private val quiet = FloatArray(1280)
    private val loud = FloatArray(1280) { 0.1f }

    private fun SpeechOnsets.feed(block: FloatArray, n: Int) = repeat(n) { block(block) }

    @Test
    fun aLineStartsWhereTheVoiceBeganNotWhereTheWordsArrived() {
        val o = SpeechOnsets()
        o.feed(quiet, 10) // 0.8 s of quiet
        o.feed(loud, 10) // "Hello" from 0.8 s to 1.6 s
        o.feed(quiet, 15) // the recognizer's words arrive at 2.8 s
        assertEquals(2800, o.nowMs)
        assertEquals(800, o.lineStart(-1))
    }

    @Test
    fun aShortPauseIsOneOnsetAndTheNextLineTakesTheNextOnset() {
        val o = SpeechOnsets()
        o.feed(loud, 5) // 0.0-0.4 s
        o.feed(quiet, 2) // 160 ms: not a new onset
        o.feed(loud, 5)
        o.feed(quiet, 10) // 0.8 s: the next one is
        o.feed(loud, 5) // from 1.76 s
        assertEquals(0, o.lineStart(-1))
        assertEquals(1760, o.lineStart(0))
        // No onset after the last line's: the line is stamped now.
        assertEquals(o.nowMs, o.lineStart(1760))
    }
}
