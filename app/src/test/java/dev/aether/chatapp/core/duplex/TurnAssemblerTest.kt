package dev.aether.chatapp.core.duplex

import org.junit.Assert.assertEquals
import org.junit.Test

class TurnAssemblerTest {
    @Test
    fun theCaptionIsDetokenizedAtMostEvery200Ms() {
        var now = 0L
        val calls = mutableListOf<List<Int>>()
        val a = TurnAssembler({ t -> calls += t.toList(); t.joinToString("") { "<$it>" } }, clock = { now })
        a.onTurnStart(10, false)

        a.onText(1) // the first token: shown at once
        assertEquals("<1>", a.turns().single().text)
        now = 100
        a.onText(2) // within 200 ms: the caption waits
        assertEquals("<1>", a.turns().single().text)
        now = 199
        a.onText(3)
        assertEquals("<1>", a.turns().single().text)
        now = 200
        a.onText(4) // 200 ms after the last: all four
        assertEquals("<1><2><3><4>", a.turns().single().text)
        assertEquals(2, a.captionCalls)

        now = 250
        a.onText(5)
        // The end takes the final text whatever the throttle held back.
        a.onTurnEnd(10, 20, false, true)
        assertEquals("<1><2><3><4><5>", a.turns().single().text)
        assertEquals(listOf(listOf(1), listOf(1, 2, 3, 4), listOf(1, 2, 3, 4, 5)), calls)
    }

    @Test
    fun aMurmurIsNeverDetokenized() {
        var calls = 0
        val a = TurnAssembler({ calls++; "x" })
        a.onTurnStart(3, true)
        a.onText(9) // no open answer: dropped, as a murmur has no text
        a.onTurnEnd(3, 5, true, true)
        assertEquals(0, calls)
        assertEquals("", a.turns().single().text)
    }

    @Test
    fun anEndForATurnNeverOpenedIsKept() {
        val a = TurnAssembler({ "" })
        a.onTurnEnd(7, 9, false, true)
        assertEquals(TalkTurn(0, 7, 9, false, true, "", open = false), a.turns().single())
    }
}
