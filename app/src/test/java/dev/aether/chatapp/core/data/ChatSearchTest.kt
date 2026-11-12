package dev.aether.chatapp.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSearchTest {
    @Test
    fun likePatternMatchesTheTypedTextLiterally() {
        assertEquals("%gguf%", likePattern(" gguf "))
        assertEquals("""%50\%\_off%""", likePattern("50%_off"))
        assertEquals("""%a\\b%""", likePattern("""a\b"""))
    }

    @Test
    fun aMatchNearTheStartIsShownFromTheStart() {
        val s = snippet("What is GGUF and why\n\ndoes it matter?", "gguf")
        assertEquals("What is GGUF and why does it matter?", s.text)
        assertEquals("GGUF", s.text.substring(s.match!!))
    }

    @Test
    fun aMatchFarInIsCutAroundItAtAWord() {
        val text = (1..40).joinToString(" ") { "word$it" } + " the quantization table " +
            (41..80).joinToString(" ") { "word$it" }
        val s = snippet(text, "Quantization", width = 60)

        assertTrue(s.text, s.text.startsWith("…word"))
        assertTrue(s.text.endsWith("…"))
        assertEquals("quantization", s.text.substring(s.match!!))
        assertTrue(s.text.length <= 60 + 2)
    }

    @Test
    fun aMatchAtTheVeryEndKeepsTheEnd() {
        val text = "x".repeat(200) + " needle"
        val s = snippet(text, "needle", width = 40)
        assertTrue(s.text.endsWith("needle"))
        assertEquals("needle", s.text.substring(s.match!!))
    }

    @Test
    fun noMatchShowsTheStart() {
        val s = snippet("a".repeat(100), "zzz", width = 10)
        assertEquals("aaaaaaaaaa…", s.text)
        assertNull(s.match)
    }

    @Test
    fun aQueryLongerThanTheWidthStillCoversTheMatch() {
        val s = snippet("short intro then a very long matching phrase here", "a very long matching phrase", width = 10)
        assertEquals("a very long matching phrase", s.text.substring(s.match!!))
    }

    @Test
    fun excerptsShowRepliesWithoutMarkdownSyntax() {
        val reply = """
            ## Phones
            | Name | Price |
            |------|------:|
            | Nova X | $799 |
            | **Aura Pro** | $999 |

            ***
            > A quote
            - See [the docs](https://example.com) and `code`, ~~old~~ new
            ---
        """.trimIndent()
        assertEquals(
            "Phones\nName · Price\nNova X · $799\nAura Pro · $999\nA quote\nSee the docs and code, old new",
            plainText(reply),
        )
        val excerpt = snippet(plainText(reply), "aura", width = 30).text
        assertTrue(excerpt, "Aura Pro · $999" in excerpt && "|" !in excerpt && "*" !in excerpt)
    }
}
