package dev.aether.chatapp.ui

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.BaselineShift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MathTextTest {
    private fun plain(tex: String) = mathText(tex).text

    @Test
    fun symbolsFractionsAndRoots() {
        assertEquals("α × β ≤ ∞", plain("\\alpha \\times \\beta \\leq \\infty"))
        assertEquals("(a+b)/2", plain("\\frac{a+b}{2}"))
        assertEquals("x/y", plain("\\frac x y"))
        assertEquals("√(x+1)", plain("\\sqrt{x+1}"))
        assertEquals("Y = XW + b", plain("Y = XW + b"))
        assertEquals("ℝ", plain("\\mathbb{R}"))
        assertEquals("sin x", plain("\\sin x"))
        assertEquals("f′(x)", plain("f'(x)"))
        assertEquals("a − b", plain("a - b"))
    }

    @Test
    fun scriptsAreShiftedAndSmaller() {
        val s = mathText("x^{2} + W_i")
        assertEquals("x2 + Wi", s.text)
        val shifts = s.spanStyles.mapNotNull { it.item.baselineShift }
        assertTrue(BaselineShift.Superscript in shifts)
        assertTrue(BaselineShift.Subscript in shifts)
    }

    @Test
    fun textKeepsItsSpacesAndIsUpright() {
        val s = mathText("\\text{shape of } Y")
        assertEquals("shape of Y", s.text)
        val upright = s.spanStyles.first { it.item.fontStyle == FontStyle.Normal }
        assertEquals("shape of ", s.text.substring(upright.start, upright.end))
    }

    /** The reply in the screenshot: a matrix, a stray \end, rows ending in \\. */
    @Test
    fun matricesSplitIntoGrids() {
        val parts = splitMath("b = \\begin{bmatrix}768 & 128\\\\\\end{bmatrix}")
        assertEquals(MathPart.Text("b = "), parts[0])
        assertEquals(MathPart.Matrix(listOf(listOf("768", "128")), "[", "]"), parts[1])

        val two = splitMath("\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}").single() as MathPart.Matrix
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), two.rows)
        assertEquals("(" to ")", two.open to two.close)

        // Malformed: a second \end with no \begin draws as text, not a crash.
        val odd = splitMath("X = \\begin{bmatrix}1 & 128 & 256\\end{bmatrix},\\qquad 1 & 128 & 256\\end{bmatrix}")
        assertEquals(3, (odd[1] as MathPart.Matrix).rows.single().size)
        assertEquals(",    1  128  256", plain((odd[2] as MathPart.Text).tex))
    }

    @Test
    fun inlineMatricesAreOneLine() {
        assertEquals("[1 2; 3 4]", plain("\\begin{bmatrix}1 & 2 \\\\ 3 & 4\\end{bmatrix}"))
    }

    @Test
    fun inlineDollarsFollowPandocsRule() {
        assertEquals("b" to 3, inlineMathAt("\$b\$ is", 0))
        assertEquals("x^2" to 7, inlineMathAt("\\(x^2\\)", 0))
        assertEquals("E=mc^2" to 10, inlineMathAt("\$\$E=mc^2\$\$", 0))
        // Prices stay text.
        assertNull(inlineMathAt("\$5 and \$10", 0))
        assertNull(inlineMathAt("\$ 5", 0))
        assertNull(inlineMathAt("\\\$5\$", 1))
    }

    @Test
    fun markdownFindsDisplayAndInlineMath() {
        val blocks = parseMarkdown(
            """
            The bias vector ${'$'}b${'$'} is:

            ${'$'}${'$'}b = \begin{bmatrix}768 & 128\end{bmatrix}${'$'}${'$'}

            \[
            Y = XW + b
            \]
            So it costs ${'$'}5 and ${'$'}10.
            """.trimIndent(),
        )
        assertEquals(MdBlock.Paragraph("The bias vector \$b\$ is:"), blocks[0])
        assertEquals(MdBlock.Math("b = \\begin{bmatrix}768 & 128\\end{bmatrix}"), blocks[1])
        assertEquals(MdBlock.Math("Y = XW + b"), blocks[2])
        assertEquals("The bias vector b is:", inlineMarkdown((blocks[0] as MdBlock.Paragraph).text).text)
        assertEquals("So it costs \$5 and \$10.", inlineMarkdown((blocks[3] as MdBlock.Paragraph).text).text)
    }

    @Test
    fun anUnclosedBlockWhileStreamingStillDraws() {
        assertEquals(listOf(MdBlock.Math("x = \\frac{1}{")), parseMarkdown("\$\$x = \\frac{1}{"))
        assertEquals("1/", plain("\\frac{1}{"))
    }
}
