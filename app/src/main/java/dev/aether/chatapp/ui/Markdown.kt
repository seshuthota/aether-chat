package dev.aether.chatapp.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Bullet(val text: String) : MdBlock
    data class Numbered(val number: String, val text: String) : MdBlock
    data class Code(val language: String?, val code: String) : MdBlock
}

/** A small Markdown subset: headings, bullets, numbered lines, fenced code and inline bold/italic/code. */
fun parseMarkdown(text: String): List<MdBlock> {
    val blocks = mutableListOf<MdBlock>()
    val paragraph = StringBuilder()
    var code: StringBuilder? = null
    var codeLanguage: String? = null

    fun flushParagraph() {
        val value = paragraph.toString().trim()
        if (value.isNotEmpty()) blocks += MdBlock.Paragraph(value)
        paragraph.clear()
    }

    fun flushCode() {
        val value = code?.toString()?.trimEnd('\n') ?: return
        if (value.isNotEmpty()) blocks += MdBlock.Code(codeLanguage, value)
        code = null
        codeLanguage = null
    }

    for (rawLine in text.lines()) {
        val line = rawLine.trimEnd()
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (code == null) {
                flushParagraph()
                code = StringBuilder()
                codeLanguage = trimmed.removePrefix("```").trim().takeIf { it.isNotEmpty() }
            } else {
                flushCode()
            }
            continue
        }
        if (code != null) {
            code!!.append(line).append('\n')
            continue
        }
        when {
            trimmed.isBlank() -> flushParagraph()
            HEADING.matches(trimmed) -> {
                flushParagraph()
                val match = HEADING.find(trimmed)!!
                val level = match.groupValues[1].length
                blocks += MdBlock.Heading(level, match.groupValues[2].trim())
            }
            BULLET.matches(trimmed) -> {
                flushParagraph()
                blocks += MdBlock.Bullet(trimmed.removePrefix("- ").removePrefix("* ").removePrefix("+ ").trim())
            }
            NUMBERED.matches(trimmed) -> {
                flushParagraph()
                val match = NUMBERED.find(trimmed)!!
                blocks += MdBlock.Numbered(match.groupValues[1], match.groupValues[2].trim())
            }
            else -> {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(trimmed)
            }
        }
    }
    flushParagraph()
    flushCode()
    return blocks
}

private val HEADING = Regex("""^(#{1,4})\s+(.+)$""")
private val BULLET = Regex("""^[-*+]\s+.+$""")
private val NUMBERED = Regex("""^(\d+)[.)]\s+(.+)$""")

/** Inline **bold**, *italic*, _italic_ and `code`. */
fun inlineMarkdown(text: String, codeBackground: Color = Color.Transparent): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(text.substring(i + 2, end))
                    pop()
                    i = end + 2
                } else {
                    append(text[i])
                    i++
                }
            }
            text[i] == '*' || text[i] == '_' -> {
                val marker = text[i]
                val end = text.indexOf(marker, i + 1)
                if (end > i + 1) {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(text.substring(i + 1, end))
                    pop()
                    i = end + 1
                } else {
                    append(text[i])
                    i++
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground))
                    append(text.substring(i + 1, end))
                    pop()
                    i = end + 1
                } else {
                    append(text[i])
                    i++
                }
            }
            else -> {
                append(text[i])
                i++
            }
        }
    }
}

@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { parseMarkdown(text) }
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Paragraph -> Text(
                    inlineMarkdown(block.text, codeBg),
                    style = MaterialTheme.typography.bodyLarge,
                )
                is MdBlock.Heading -> Text(
                    inlineMarkdown(block.text, codeBg),
                    style = if (block.level <= 2) {
                        MaterialTheme.typography.titleMedium
                    } else {
                        MaterialTheme.typography.titleSmall
                    },
                )
                is MdBlock.Bullet -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("•", style = MaterialTheme.typography.bodyLarge)
                    Text(inlineMarkdown(block.text, codeBg), style = MaterialTheme.typography.bodyLarge)
                }
                is MdBlock.Numbered -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${block.number}.", style = MaterialTheme.typography.bodyLarge)
                    Text(inlineMarkdown(block.text, codeBg), style = MaterialTheme.typography.bodyLarge)
                }
                is MdBlock.Code -> CodeBlock(block)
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
