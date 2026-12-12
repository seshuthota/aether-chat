package dev.aether.chatapp.core.models.moe

import dev.aether.chatapp.core.chat.ChatStats
import dev.aether.chatapp.core.chat.ExpertStats
import dev.aether.chatapp.core.chat.FinishReason
import dev.aether.chatapp.core.chat.formatStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertCacheTest {
    private fun auto(availMb: Long, context: Int = 4096) = ExpertCache.sizeFor(availMb shl 20, context, null)

    /** The KV cache at 4096 tokens is 224 MB. */
    @Test
    fun theLargestThatLeavesThePhoneRoom() {
        assertEquals(3500, auto(7400)) // the iQOO 13 in X0
        assertEquals(3500, auto(7224))
        assertEquals(3000, auto(7223))
        assertEquals(3000, auto(6724))
        assertEquals(2000, auto(6723))
        // A longer context takes its part.
        assertEquals(3000, auto(7224, context = 8192))
    }

    @Test
    fun aFullPhoneGetsASmallerCacheThenNone() {
        assertEquals(2000, auto(4224))
        assertEquals(1900, auto(4200))
        assertEquals(1000, auto(3224))
        assertThrows(ExpertMemoryException::class.java) { auto(3223) }
    }

    @Test
    fun aChosenSizeIsKeptUnlessItWouldFillThePhone() {
        assertEquals(3500, ExpertCache.sizeFor(4724L shl 20, 4096, 3500))
        val e = assertThrows(ExpertMemoryException::class.java) { ExpertCache.sizeFor(4723L shl 20, 4096, 3500) }
        assertTrue(e.message!!.contains("3500 MB"))
        assertEquals(3500, ExpertCache.sizeFor(Long.MAX_VALUE, 4096, null))
    }

    @Test
    fun aReplysNumbers() {
        val experts = ExpertStats(3500, hits = 936, misses = 64, bytesRead = 33_280_000_000, waitMs = 3_420.0)
        assertEquals(93.6, experts.hitPercent!!, 0.001)
        assertEquals(104.0, experts.mbPerToken(320)!!, 0.001)
        assertNull(ExpertStats(3500, 0, 0, 0, 0.0).hitPercent)
        val stats = ChatStats(64, 2000.0, 256, 16_000.0, 0, 256, FinishReason.END_OF_TURN, experts)
        assertEquals(
            "prefill 64 tok in 2000 ms · 16.0 tok/s · experts 93.6% from memory · 104 MB read/tok · waited 3.4 s",
            formatStats(stats),
        )
    }
}
