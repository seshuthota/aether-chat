package dev.aether.chatapp.ui

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    @Test
    fun parsesHeadingsBulletsNumberedListsAndCode() {
        val text = """
            # Title

            A paragraph with **bold** text.

            - one
            - two

            1. first
            2. second

            ```kotlin
            val x = 1
            ```
        """.trimIndent()

        val blocks = parseMarkdown(text)

        assertTrue(blocks.any { it is MdBlock.Heading && it.level == 1 && it.text == "Title" })
        assertTrue(blocks.any { it is MdBlock.Paragraph && it.text == "A paragraph with **bold** text." })
        assertEquals(2, blocks.filterIsInstance<MdBlock.Bullet>().size)
        assertEquals(listOf("first", "second"), blocks.filterIsInstance<MdBlock.Numbered>().map { it.text })
        assertEquals(
            MdBlock.Code("kotlin", "val x = 1"),
            blocks.filterIsInstance<MdBlock.Code>().single(),
        )
    }

    @Test
    fun unclosedCodeAtTheEndStillRenders() {
        val blocks = parseMarkdown("before\n```\nunterminated")
        assertTrue(blocks.any { it is MdBlock.Code && it.code == "unterminated" })
    }

    @Test
    fun inlineFormattingKeepsTheTextAndAddsSpans() {
        val annotated = inlineMarkdown("a **bold** b *italic* c `code`")

        assertEquals("a bold b italic c code", annotated.text)
        assertTrue(annotated.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        assertTrue(annotated.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
        assertTrue(annotated.spanStyles.any { it.item.fontFamily != null })
    }
}
