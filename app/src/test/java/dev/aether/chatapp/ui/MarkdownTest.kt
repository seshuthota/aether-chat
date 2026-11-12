package dev.aether.chatapp.ui

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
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

    @Test
    fun aPipeTableWithAlignment() {
        val text = """
            Here is a comparison:

            | Model | Size | Speed |
            |:------|:----:|------:|
            | Qwen2.5 0.5B | 0.4 GB | **141** tok/s |
            | SmolLM2 | 1.0 GB |
            | a \| b | c | d | extra |

            That's all.
        """.trimIndent()

        val blocks = parseMarkdown(text)

        assertEquals(MdBlock.Paragraph("Here is a comparison:"), blocks[0])
        val table = blocks[1] as MdBlock.Table
        assertEquals(listOf("Model", "Size", "Speed"), table.header)
        assertEquals(listOf(CellAlign.START, CellAlign.CENTER, CellAlign.END), table.align)
        assertEquals(
            listOf(
                listOf("Qwen2.5 0.5B", "0.4 GB", "**141** tok/s"),
                listOf("SmolLM2", "1.0 GB", ""),
                listOf("a | b", "c", "d"),
            ),
            table.rows,
        )
        assertEquals(MdBlock.Paragraph("That's all."), blocks[2])
    }

    @Test
    fun aTableWithoutOuterPipesAndATableStillStreaming() {
        val bare = parseMarkdown("a | b\n--- | ---\n1 | 2").single() as MdBlock.Table
        assertEquals(listOf("a", "b"), bare.header)
        assertEquals(listOf(listOf("1", "2")), bare.rows)

        // The separator has not arrived yet: a paragraph until it does.
        assertEquals(listOf(MdBlock.Paragraph("| Model | Size |")), parseMarkdown("| Model | Size |"))
        assertEquals(listOf(MdBlock.Paragraph("| Model | Size | |--")), parseMarkdown("| Model | Size |\n|--"))
    }

    @Test
    fun aPipeAboveARuleIsNotATable() {
        assertEquals(
            listOf(MdBlock.Paragraph("either a | b"), MdBlock.Rule),
            parseMarkdown("either a | b\n---"),
        )
    }

    @Test
    fun quotesRulesAndNestedLists() {
        val text = """
            > First line
            > continues.
            >
            > Second paragraph.

            ***

            - top
              - nested
                * deeper
            1. one
               2) sub
        """.trimIndent()

        assertEquals(
            listOf(
                MdBlock.Quote("First line continues.\n\nSecond paragraph."),
                MdBlock.Rule,
                MdBlock.Bullet("top", 0),
                MdBlock.Bullet("nested", 1),
                MdBlock.Bullet("deeper", 2),
                MdBlock.Numbered("1", "one", 0),
                MdBlock.Numbered("2", "sub", 1),
            ),
            parseMarkdown(text),
        )
    }

    @Test
    fun headingsKeepAHashThatBelongsToTheText() {
        assertEquals(listOf(MdBlock.Heading(2, "Learn C#")), parseMarkdown("## Learn C#"))
        assertEquals(listOf(MdBlock.Heading(2, "Title")), parseMarkdown("## Title ##"))
        assertEquals(listOf(MdBlock.Heading(6, "Six")), parseMarkdown("###### Six"))
    }

    @Test
    fun boldAtTheStartOfALineIsNotABullet() {
        assertEquals(listOf(MdBlock.Paragraph("**Note:** read this")), parseMarkdown("**Note:** read this"))
    }

    @Test
    fun linksBecomeLinkAnnotations() {
        val annotated = inlineMarkdown("See [the docs](https://example.com/a_b) or https://hf.co/x.")

        assertEquals("See the docs or https://hf.co/x.", annotated.text)
        val urls = annotated.getLinkAnnotations(0, annotated.length)
            .map { (it.item as LinkAnnotation.Url).url to annotated.text.substring(it.start, it.end) }
        assertEquals(listOf("https://example.com/a_b" to "the docs", "https://hf.co/x" to "https://hf.co/x"), urls)
    }

    @Test
    fun aLinkThatIsNotHttpStaysText() {
        val annotated = inlineMarkdown("[click](javascript:alert(1)) and [half")
        assertEquals("[click](javascript:alert(1)) and [half", annotated.text)
        assertTrue(annotated.getLinkAnnotations(0, annotated.length).isEmpty())
    }

    @Test
    fun underscoresInsideWordsAndLoneStarsStayText() {
        val annotated = inlineMarkdown("call load_model_file with 2 * 3 * 4")
        assertEquals("call load_model_file with 2 * 3 * 4", annotated.text)
        assertTrue(annotated.spanStyles.none { it.item.fontStyle == FontStyle.Italic })

        val italic = inlineMarkdown("an _emphasised_ word")
        assertEquals("an emphasised word", italic.text)
        assertTrue(italic.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
    }

    @Test
    fun strikethroughAndNestedStyles() {
        val annotated = inlineMarkdown("~~old~~ **bold *and italic***")
        assertEquals("old bold and italic", annotated.text)
        assertTrue(annotated.spanStyles.any { it.item.textDecoration == TextDecoration.LineThrough })
        assertTrue(annotated.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
    }

    @Test
    fun unfinishedMarkersWhileStreamingStayAsTyped() {
        assertEquals("some **bol", inlineMarkdown("some **bol").text)
        assertEquals("a `cod", inlineMarkdown("a `cod").text)
    }
}
