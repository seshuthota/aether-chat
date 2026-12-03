package dev.aether.chatapp.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class CellAlign { START, CENTER, END }

sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock

    /** [indent] is the nesting depth: 0 for a top-level item. */
    data class Bullet(val text: String, val indent: Int = 0) : MdBlock
    data class Numbered(val number: String, val text: String, val indent: Int = 0) : MdBlock
    data class Code(val language: String?, val code: String) : MdBlock

    /** A block quote; blank `>` lines become paragraph breaks ("\n\n"). */
    data class Quote(val text: String) : MdBlock
    data object Rule : MdBlock

    /** Display math: `$$…$$` or `\[…\]`, its TeX without the delimiters. */
    data class Math(val tex: String) : MdBlock

    /** Every row has [header]'s cell count: short rows are padded, long ones cut. */
    data class Table(val header: List<String>, val align: List<CellAlign>, val rows: List<List<String>>) : MdBlock
}

/**
 * The Markdown models write: headings, bullets and numbered lines (nested by
 * indent), fenced code, block quotes, rules, pipe tables, display math
 * ($$…$$, \[…\]), and inline bold/italic/strikethrough/code/links/math. Anything else is a paragraph, so a
 * reply that is still streaming always renders as something sensible.
 */
fun parseMarkdown(text: String): List<MdBlock> {
    val blocks = mutableListOf<MdBlock>()
    val paragraph = StringBuilder()
    val lines = text.lines()

    fun flushParagraph() {
        val value = paragraph.toString().trim()
        if (value.isNotEmpty()) blocks += MdBlock.Paragraph(value)
        paragraph.clear()
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i].trimEnd()
        val trimmed = line.trimStart()
        val indent = indentOf(line)

        when {
            trimmed.startsWith("```") -> {
                flushParagraph()
                val language = trimmed.removePrefix("```").trim().takeIf { it.isNotEmpty() }
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    code.append(lines[i].trimEnd()).append('\n')
                    i++
                }
                val value = code.toString().trimEnd('\n')
                if (value.isNotEmpty()) blocks += MdBlock.Code(language, value)
            }
            trimmed.isBlank() -> flushParagraph()
            trimmed.startsWith("$$") || trimmed.startsWith("\\[") -> {
                flushParagraph()
                val close = if (trimmed.startsWith("$$")) "$$" else "\\]"
                val tex = StringBuilder()
                var rest = trimmed.substring(2)
                // Until the closing delimiter, on this line or a later one;
                // a reply still streaming has none yet.
                while (true) {
                    val end = rest.indexOf(close)
                    if (end >= 0) {
                        tex.append(rest, 0, end)
                        rest = rest.substring(end + close.length).trim()
                        break
                    }
                    tex.append(rest).append('\n')
                    i++
                    if (i >= lines.size) {
                        rest = ""
                        break
                    }
                    rest = lines[i].trimEnd()
                }
                if (tex.isNotBlank()) blocks += MdBlock.Math(tex.toString().trim())
                if (rest.isNotEmpty()) paragraph.append(rest)
            }
            isTableStart(lines, i) -> {
                flushParagraph()
                val header = cells(trimmed)
                val align = cells(lines[i + 1].trim()).map(::alignOf)
                    .let { it + List((header.size - it.size).coerceAtLeast(0)) { CellAlign.START } }
                    .take(header.size)
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) {
                    val row = cells(lines[i].trim())
                    rows += List(header.size) { row.getOrElse(it) { "" } }
                    i++
                }
                blocks += MdBlock.Table(header, align, rows)
                continue
            }
            RULE.matches(trimmed) -> {
                flushParagraph()
                blocks += MdBlock.Rule
            }
            trimmed.startsWith(">") -> {
                flushParagraph()
                val quote = StringBuilder()
                while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                    val part = lines[i].trimStart().removePrefix(">").trim()
                    when {
                        part.isEmpty() -> if (quote.isNotEmpty() && !quote.endsWith("\n\n")) quote.append("\n\n")
                        quote.isEmpty() || quote.endsWith("\n\n") -> quote.append(part)
                        else -> quote.append(' ').append(part)
                    }
                    i++
                }
                val value = quote.toString().trim()
                if (value.isNotEmpty()) blocks += MdBlock.Quote(value)
                continue
            }
            HEADING.matches(trimmed) -> {
                flushParagraph()
                val match = HEADING.find(trimmed)!!
                blocks += MdBlock.Heading(match.groupValues[1].length, match.groupValues[2].replace(CLOSING_HASHES, "").trim())
            }
            BULLET.matches(trimmed) -> {
                flushParagraph()
                blocks += MdBlock.Bullet(trimmed.substring(1).trim(), indent)
            }
            NUMBERED.matches(trimmed) -> {
                flushParagraph()
                val match = NUMBERED.find(trimmed)!!
                blocks += MdBlock.Numbered(match.groupValues[1], match.groupValues[2].trim(), indent)
            }
            else -> {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(trimmed)
            }
        }
        i++
    }
    flushParagraph()
    return blocks
}

private val HEADING = Regex("""^(#{1,6})\s+(.+)$""")
private val BULLET = Regex("""^[-*+]\s+.+$""")
/** "## Title ##": closing hashes need a space before them, so "C#" stays. */
private val CLOSING_HASHES = Regex("""\s+#+\s*$""")
private val NUMBERED = Regex("""^(\d+)[.)]\s+(.+)$""")
private val RULE = Regex("""^(-\s*){3,}$|^(\*\s*){3,}$|^(_\s*){3,}$""")
private val TABLE_SEPARATOR = Regex("""^\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)*\|?$""")

/** Nesting depth from leading spaces (two per level, a tab is four), at most three. */
private fun indentOf(line: String): Int {
    var spaces = 0
    for (c in line) {
        when (c) {
            ' ' -> spaces++
            '\t' -> spaces += 4
            else -> break
        }
    }
    return (spaces / 2).coerceAtMost(3)
}

/**
 * A table starts with a row that has a pipe, followed by a `---|---` line.
 * The pipe in the separator keeps "a | b" over a plain `---` rule a
 * paragraph and a rule.
 */
private fun isTableStart(lines: List<String>, i: Int): Boolean {
    if (!lines[i].contains('|') || i + 1 >= lines.size) return false
    val separator = lines[i + 1].trim()
    return separator.contains('|') && TABLE_SEPARATOR.matches(separator)
}

/** The cells of a `| a | b |` row; `\|` is a literal pipe. */
private fun cells(row: String): List<String> {
    val body = row.removePrefix("|").let { if (it.endsWith("|") && !it.endsWith("\\|")) it.dropLast(1) else it }
    val out = mutableListOf<String>()
    val cell = StringBuilder()
    var j = 0
    while (j < body.length) {
        val c = body[j]
        if (c == '\\' && j + 1 < body.length && body[j + 1] == '|') {
            cell.append('|')
            j += 2
            continue
        }
        if (c == '|') {
            out += cell.toString().trim()
            cell.clear()
        } else {
            cell.append(c)
        }
        j++
    }
    out += cell.toString().trim()
    return out
}

private fun alignOf(separator: String): CellAlign {
    val s = separator.trim()
    return when {
        s.startsWith(":") && s.endsWith(":") -> CellAlign.CENTER
        s.endsWith(":") -> CellAlign.END
        else -> CellAlign.START
    }
}

private val URL = Regex("""https?://[^\s<>()\[\]]+""")

/**
 * Inline **bold**, *italic*, _italic_, ~~strikethrough~~, `code`,
 * [links](url) and bare https:// links. An underscore inside a word
 * (snake_case) stays an underscore.
 */
fun inlineMarkdown(
    text: String,
    codeBackground: Color = Color.Transparent,
    linkColor: Color = Color.Unspecified,
): AnnotatedString = buildAnnotatedString {
    val linkStyle = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))

    fun wrapped(open: String, close: String, from: Int): Int {
        if (!text.startsWith(open, from)) return -1
        val end = text.indexOf(close, from + open.length)
        return if (end > from + open.length) end else -1
    }

    var i = 0
    while (i < text.length) {
        val c = text[i]
        var end = -1
        when {
            c == '`' && wrapped("`", "`", i).also { end = it } > 0 -> {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground))
                append(text.substring(i + 1, end))
                pop()
                i = end + 1
            }
            (c == '$' || (c == '\\' && text.startsWith("\\(", i))) && inlineMathAt(text, i) != null -> {
                val (tex, next) = inlineMathAt(text, i)!!
                pushStyle(SpanStyle(fontFamily = FontFamily.Serif))
                append(mathText(tex))
                pop()
                i = next
            }
            c == '*' && wrapped("**", "**", i).also { end = it } > 0 -> {
                // "**bold *italic***": the bold closes on the last two stars.
                if (end + 2 < text.length && text[end + 2] == '*') end++
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(inlineMarkdown(text.substring(i + 2, end), codeBackground, linkColor))
                pop()
                i = end + 2
            }
            c == '~' && wrapped("~~", "~~", i).also { end = it } > 0 -> {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                append(inlineMarkdown(text.substring(i + 2, end), codeBackground, linkColor))
                pop()
                i = end + 2
            }
            c == '*' && i + 1 < text.length && !text[i + 1].isWhitespace() &&
                wrapped("*", "*", i).also { end = it } > 0 && !text[end - 1].isWhitespace() -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(inlineMarkdown(text.substring(i + 1, end), codeBackground, linkColor))
                pop()
                i = end + 1
            }
            c == '_' && (i == 0 || !text[i - 1].isLetterOrDigit()) &&
                wrapped("_", "_", i).also { end = it } > 0 &&
                (end + 1 >= text.length || !text[end + 1].isLetterOrDigit()) -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(inlineMarkdown(text.substring(i + 1, end), codeBackground, linkColor))
                pop()
                i = end + 1
            }
            c == '[' -> {
                val close = text.indexOf("](", i + 1)
                val urlEnd = if (close > i) text.indexOf(')', close + 2) else -1
                val url = if (urlEnd > close + 2) text.substring(close + 2, urlEnd).trim() else ""
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    withLink(LinkAnnotation.Url(url, linkStyle)) {
                        append(inlineMarkdown(text.substring(i + 1, close), codeBackground, linkColor))
                    }
                    i = urlEnd + 1
                } else {
                    append(c)
                    i++
                }
            }
            c == 'h' && (i == 0 || !text[i - 1].isLetterOrDigit()) && URL.matchesAt(text, i) -> {
                // A sentence's full stop or comma after a link is not part of it.
                val url = URL.matchAt(text, i)!!.value.trimEnd('.', ',', ';', ':', '!', '?', '*', '_', '`', '\'', '"')
                withLink(LinkAnnotation.Url(url, linkStyle)) { append(url) }
                i += url.length
            }
            else -> {
                append(c)
                i++
            }
        }
    }
}

@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { parseMarkdown(text) }
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val link = MaterialTheme.colorScheme.primary
    val body = MaterialTheme.typography.bodyLarge
    fun inline(s: String) = inlineMarkdown(s, codeBg, link)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Paragraph -> Text(inline(block.text), style = body)
                is MdBlock.Heading -> Text(
                    inline(block.text),
                    style = if (block.level <= 2) {
                        MaterialTheme.typography.titleMedium
                    } else {
                        MaterialTheme.typography.titleSmall
                    },
                )
                is MdBlock.Bullet -> Row(
                    Modifier.padding(start = (block.indent * 16).dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(if (block.indent == 0) "•" else "◦", style = body)
                    Text(inline(block.text), style = body)
                }
                is MdBlock.Numbered -> Row(
                    Modifier.padding(start = (block.indent * 16).dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("${block.number}.", style = body)
                    Text(inline(block.text), style = body)
                }
                is MdBlock.Code -> CodeBlock(block)
                // The Row's intrinsic height lets the bar fill the text's height.
                is MdBlock.Quote -> Row(Modifier.padding(vertical = 2.dp).height(IntrinsicSize.Min)) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)),
                    )
                    Text(
                        inline(block.text),
                        style = body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
                MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
                is MdBlock.Table -> TableBlock(block, ::inline)
                is MdBlock.Math -> MathBlock(block.tex)
            }
        }
    }
}

/** Display math, centered, with its matrices as bracketed grids; wide math scrolls sideways. */
@Composable
private fun MathBlock(tex: String) {
    val parts = remember(tex) { splitMath(tex) }
    val style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif)
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (part in parts) {
                when (part) {
                    is MathPart.Text -> Text(mathText(part.tex), style = style, textAlign = TextAlign.Center)
                    is MathPart.Matrix -> MatrixGrid(part, style)
                }
            }
        }
    }
}

@Composable
private fun MatrixGrid(matrix: MathPart.Matrix, style: TextStyle) {
    val columns = matrix.rows.maxOfOrNull { it.size } ?: 0
    val color = MaterialTheme.colorScheme.onSurface
    Row(Modifier.height(IntrinsicSize.Min).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Bracket(matrix.open, left = true, color = color)
        Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (c in 0 until columns) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    for (row in matrix.rows) Text(mathText(row.getOrElse(c) { "" }), style = style)
                }
            }
        }
        Bracket(matrix.close, left = false, color = color)
    }
}

/** A matrix's delimiter drawn as tall as the grid: [ ] ( ) | ‖ { }, or nothing. */
@Composable
private fun Bracket(kind: String, left: Boolean, color: Color) {
    if (kind.isEmpty()) return
    Canvas(Modifier.width(7.dp).fillMaxHeight()) {
        val stroke = 1.3.dp.toPx()
        val w = size.width
        val h = size.height
        val inner = if (left) w else 0f
        val outer = if (left) stroke else w - stroke
        when (kind) {
            "[", "]" -> {
                drawLine(color, Offset(outer, 0f), Offset(outer, h), stroke)
                drawLine(color, Offset(outer, 0f), Offset(inner, 0f), stroke)
                drawLine(color, Offset(outer, h), Offset(inner, h), stroke)
            }
            "|" -> drawLine(color, Offset(w / 2, 0f), Offset(w / 2, h), stroke)
            "‖" -> {
                drawLine(color, Offset(w / 3, 0f), Offset(w / 3, h), stroke)
                drawLine(color, Offset(2 * w / 3, 0f), Offset(2 * w / 3, h), stroke)
            }
            else -> {
                // ( ) and { }: an arc bowing outwards.
                val path = Path().apply {
                    moveTo(inner, 0f)
                    quadraticTo(outer - (inner - outer), h / 2, inner, h)
                }
                drawPath(path, color, style = Stroke(stroke))
            }
        }
    }
}

@Composable
private fun CodeBlock(block: MdBlock.Code) {
    val context = LocalContext.current
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    block.language ?: "code",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("code", block.code))
                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                }) { Text("Copy") }
            }
            Text(
                block.code,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            )
        }
    }
}

/**
 * A pipe table as a grid: each column as wide as its widest cell (cells wrap
 * past 240 dp), each row as tall as its tallest cell, scrolling sideways
 * when it is wider than the reply.
 */
@Composable
private fun TableBlock(table: MdBlock.Table, inline: (String) -> AnnotatedString) {
    val columns = table.header.size
    val line = MaterialTheme.colorScheme.outlineVariant
    val headerBg = MaterialTheme.colorScheme.surfaceVariant
    val style = MaterialTheme.typography.bodyMedium
    Box(
        Modifier
            .horizontalScroll(rememberScrollState())
            .border(1.dp, line, RoundedCornerShape(6.dp)),
    ) {
        Layout(
            content = {
                (listOf(table.header) + table.rows).forEachIndexed { r, row ->
                    row.forEachIndexed { c, cell ->
                        Text(
                            inline(cell),
                            style = style,
                            fontWeight = if (r == 0) FontWeight.SemiBold else null,
                            textAlign = when (table.align.getOrElse(c) { CellAlign.START }) {
                                CellAlign.START -> TextAlign.Start
                                CellAlign.CENTER -> TextAlign.Center
                                CellAlign.END -> TextAlign.End
                            },
                            modifier = Modifier
                                .then(if (r == 0) Modifier.background(headerBg) else Modifier)
                                .border(0.5.dp, line)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            },
        ) { measurables, _ ->
            // A child may be measured once, so size the grid from intrinsics
            // and then measure every cell at its cell's size, so borders and
            // the header background fill it.
            val maxCell = 240.dp.roundToPx()
            val rowCount = measurables.size / columns
            val widths = IntArray(columns) { c ->
                (0 until rowCount).maxOf { measurables[it * columns + c].maxIntrinsicWidth(Constraints.Infinity) }
                    .coerceAtMost(maxCell)
            }
            val heights = IntArray(rowCount) { r ->
                (0 until columns).maxOf { measurables[r * columns + it].minIntrinsicHeight(widths[it]) }
            }
            val cells = measurables.mapIndexed { k, m ->
                m.measure(Constraints.fixed(widths[k % columns], heights[k / columns]))
            }
            layout(widths.sum(), heights.sum()) {
                var y = 0
                for (r in 0 until rowCount) {
                    var x = 0
                    for (c in 0 until columns) {
                        cells[r * columns + c].place(x, y)
                        x += widths[c]
                    }
                    y += heights[r]
                }
            }
        }
    }
}
