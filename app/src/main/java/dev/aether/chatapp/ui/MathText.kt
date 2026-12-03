package dev.aether.chatapp.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.unit.em

/*
 * The LaTeX models write in replies ($…$, $$…$$), drawn as text: symbols,
 * super- and subscripts, fractions as a/b, roots, \text and font commands,
 * and matrices (a grid in a display block, [a b; c d] inline). Not a TeX
 * typesetter: anything it does not know shows as its name, never as an
 * error, so a reply that is still streaming always draws.
 */

/** A piece of display math: text, or a matrix drawn as a grid between [open] and [close]. */
sealed interface MathPart {
    data class Text(val tex: String) : MathPart
    data class Matrix(val rows: List<List<String>>, val open: String, val close: String) : MathPart
}

private val MATRIX_BRACKETS = mapOf(
    "matrix" to ("" to ""),
    "smallmatrix" to ("" to ""),
    "array" to ("" to ""),
    "bmatrix" to ("[" to "]"),
    "pmatrix" to ("(" to ")"),
    "vmatrix" to ("|" to "|"),
    "Vmatrix" to ("‖" to "‖"),
    "Bmatrix" to ("{" to "}"),
)

private val BEGIN = Regex("""\\begin\s*\{(\w+\*?)\}""")

/** A matrix environment starting at [from] (its `\begin`), and the index after its `\end`. */
private fun matrixAt(tex: String, from: Int): Pair<MathPart.Matrix, Int>? {
    val begin = BEGIN.matchAt(tex, from) ?: return null
    val env = begin.groupValues[1]
    val (open, close) = MATRIX_BRACKETS[env] ?: return null
    var start = begin.range.last + 1
    // array's column spec: \begin{array}{ccc}
    if (env == "array") {
        val spec = tex.indexOf('{', start)
        if (spec >= 0 && tex.substring(start, spec).isBlank()) start = groupEnd(tex, spec) + 1
    }
    val endTag = "\\end{$env}"
    val end = tex.indexOf(endTag, start)
    val body = if (end < 0) tex.substring(start) else tex.substring(start, end)
    val rows = splitTop(body, "\\\\")
        .map { row -> splitTop(row, "&").map { it.trim() } }
        .filter { row -> row.any { it.isNotEmpty() } }
    return MathPart.Matrix(rows, open, close) to (if (end < 0) tex.length else end + endTag.length)
}

/** Display math split at its top-level matrices. */
fun splitMath(tex: String): List<MathPart> {
    val parts = mutableListOf<MathPart>()
    var text = 0
    var i = 0
    while (i < tex.length) {
        val matrix = if (tex.startsWith("\\begin", i)) matrixAt(tex, i) else null
        if (matrix == null) {
            i++
            continue
        }
        if (i > text) parts += MathPart.Text(tex.substring(text, i))
        parts += matrix.first
        i = matrix.second
        text = i
    }
    if (text < tex.length) parts += MathPart.Text(tex.substring(text))
    return parts.filter { it !is MathPart.Text || it.tex.isNotBlank() }
}

/** [s] split at [sep] outside braces. */
private fun splitTop(s: String, sep: String): List<String> {
    val out = mutableListOf<String>()
    var depth = 0
    var last = 0
    var i = 0
    while (i < s.length) {
        when {
            s[i] == '\\' && !s.startsWith(sep, i) -> i += 2
            s[i] == '{' -> { depth++; i++ }
            s[i] == '}' -> { depth--; i++ }
            depth == 0 && s.startsWith(sep, i) -> {
                out += s.substring(last, i)
                i += sep.length
                last = i
            }
            else -> i++
        }
    }
    out += s.substring(last)
    return out
}

/** The index of the `}` closing the group that opens at [open], or the end. */
private fun groupEnd(s: String, open: Int): Int {
    var depth = 0
    var i = open
    while (i < s.length) {
        when (s[i]) {
            '\\' -> i++
            '{' -> depth++
            '}' -> if (--depth == 0) return i
        }
        i++
    }
    return s.length
}

private val SYMBOLS = mapOf(
    "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ϵ", "varepsilon" to "ε",
    "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ",
    "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π", "varpi" to "ϖ", "rho" to "ρ",
    "varrho" to "ϱ", "sigma" to "σ", "varsigma" to "ς", "tau" to "τ", "upsilon" to "υ", "phi" to "ϕ",
    "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
    "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π",
    "Sigma" to "Σ", "Upsilon" to "Υ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
    "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓", "ast" to "∗", "star" to "⋆",
    "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥", "neq" to "≠", "ne" to "≠", "approx" to "≈",
    "equiv" to "≡", "sim" to "∼", "simeq" to "≃", "cong" to "≅", "propto" to "∝", "ll" to "≪", "gg" to "≫",
    "infty" to "∞", "sum" to "∑", "prod" to "∏", "int" to "∫", "iint" to "∬", "oint" to "∮",
    "partial" to "∂", "nabla" to "∇", "in" to "∈", "notin" to "∉", "ni" to "∋", "subset" to "⊂",
    "subseteq" to "⊆", "supset" to "⊃", "supseteq" to "⊇", "cup" to "∪", "cap" to "∩", "emptyset" to "∅",
    "varnothing" to "∅", "forall" to "∀", "exists" to "∃", "neg" to "¬", "land" to "∧", "wedge" to "∧",
    "lor" to "∨", "vee" to "∨", "oplus" to "⊕", "otimes" to "⊗", "odot" to "⊙",
    "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "gets" to "←", "Rightarrow" to "⇒",
    "Leftarrow" to "⇐", "iff" to "⟺", "Leftrightarrow" to "⇔", "leftrightarrow" to "↔", "implies" to "⟹",
    "mapsto" to "↦", "uparrow" to "↑", "downarrow" to "↓", "longrightarrow" to "⟶",
    "ldots" to "…", "dots" to "…", "cdots" to "⋯", "vdots" to "⋮", "ddots" to "⋱",
    "circ" to "∘", "degree" to "°", "prime" to "′", "top" to "⊤", "bot" to "⊥", "perp" to "⊥",
    "parallel" to "∥", "angle" to "∠", "triangle" to "△", "hbar" to "ℏ", "ell" to "ℓ", "aleph" to "ℵ",
    "langle" to "⟨", "rangle" to "⟩", "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈", "rceil" to "⌉",
    "lvert" to "|", "rvert" to "|", "vert" to "|", "lVert" to "‖", "rVert" to "‖", "Vert" to "‖", "mid" to "∣",
    "quad" to "  ", "qquad" to "    ", "cdotp" to "·",
)

/** Names drawn upright, as TeX's operators are. */
private val FUNCTIONS = setOf(
    "sin", "cos", "tan", "sec", "csc", "cot", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh",
    "log", "ln", "lg", "exp", "max", "min", "sup", "inf", "lim", "liminf", "limsup", "det", "arg",
    "dim", "ker", "gcd", "deg", "Pr", "argmax", "argmin", "softmax", "tr", "rank", "diag",
)

private val BLACKBOARD = mapOf(
    'R' to "ℝ", 'N' to "ℕ", 'Z' to "ℤ", 'Q' to "ℚ", 'C' to "ℂ", 'P' to "ℙ", 'E' to "𝔼", 'H' to "ℍ",
)

/** Combining marks for accents, drawn over the argument's last character. */
private val ACCENTS = mapOf(
    "hat" to '\u0302', "widehat" to '\u0302', "bar" to '\u0304', "overline" to '\u0305', "tilde" to '\u0303',
    "widetilde" to '\u0303', "vec" to '\u20D7', "dot" to '\u0307', "ddot" to '\u0308', "check" to '\u030C',
)

/** Commands whose argument keeps its text, with a style. */
private val TEXT_COMMANDS = mapOf(
    "text" to SpanStyle(fontStyle = FontStyle.Normal),
    "textrm" to SpanStyle(fontStyle = FontStyle.Normal),
    "mathrm" to SpanStyle(fontStyle = FontStyle.Normal),
    "operatorname" to SpanStyle(fontStyle = FontStyle.Normal),
    "mathsf" to SpanStyle(fontStyle = FontStyle.Normal, fontFamily = FontFamily.SansSerif),
    "mathtt" to SpanStyle(fontStyle = FontStyle.Normal, fontFamily = FontFamily.Monospace),
    "texttt" to SpanStyle(fontStyle = FontStyle.Normal, fontFamily = FontFamily.Monospace),
    "textbf" to SpanStyle(fontStyle = FontStyle.Normal, fontWeight = FontWeight.Bold),
    "mathbf" to SpanStyle(fontStyle = FontStyle.Normal, fontWeight = FontWeight.Bold),
    "boldsymbol" to SpanStyle(fontWeight = FontWeight.Bold),
    "bm" to SpanStyle(fontWeight = FontWeight.Bold),
    "textit" to SpanStyle(fontStyle = FontStyle.Italic),
    "mathit" to SpanStyle(fontStyle = FontStyle.Italic),
    "mathcal" to SpanStyle(),
    "mathscr" to SpanStyle(),
    "mbox" to SpanStyle(fontStyle = FontStyle.Normal),
)

/** Commands dropped with nothing in their place (sizes, spacing, \left and \right). */
private val DROPPED = setOf(
    "left", "right", "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "biggl", "biggr",
    "displaystyle", "textstyle", "scriptstyle", "limits", "nolimits", "nonumber", "notag", "label",
    "middle", "phantom", "hphantom", "vphantom",
)

private val SUPERSCRIPT = SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = 0.7.em)
private val SUBSCRIPT = SpanStyle(baselineShift = BaselineShift.Subscript, fontSize = 0.7.em)
private val UPRIGHT = SpanStyle(fontStyle = FontStyle.Normal)

/** [tex] as text: letters italic as TeX sets them, the rest upright. */
fun mathText(tex: String): AnnotatedString = MathWriter(tex).write(0, tex.length)

private class MathWriter(private val s: String) {
    /** Whether the last command wrote a trailing space (\quad, or \text{… }). */
    private var commandSpace = false

    /** Writes `s[from, to)`. */
    fun write(from: Int, to: Int, italic: Boolean = true): AnnotatedString = buildAnnotatedString {
        var i = from
        var lastSpace = true
        fun text(t: String) {
            append(t)
            lastSpace = t.endsWith(" ")
        }
        while (i < to) {
            val c = s[i]
            when {
                c == '\\' && i + 1 < to && s[i + 1].isLetter() -> {
                    var j = i + 1
                    while (j < to && s[j].isLetter()) j++
                    val name = s.substring(i + 1, j)
                    commandSpace = name == "quad" || name == "qquad"
                    i = command(name, j, to, italic)
                    lastSpace = commandSpace
                }
                c == '\\' && i + 1 < to -> {
                    when (val next = s[i + 1]) {
                        '\\' -> text("\n")
                        ',', ':', ';', ' ', '>' -> if (!lastSpace) text(" ")
                        '!' -> {}
                        '{', '}', '%', '$', '#', '&', '_', '|' -> text(if (next == '|') "‖" else next.toString())
                        else -> text(next.toString())
                    }
                    i += 2
                }
                c == '^' || c == '_' -> {
                    val (start, end, next) = argument(i + 1, to)
                    val arg = s.substring(start, end).trim()
                    if (c == '^' && (arg == "\\prime" || arg == "'")) {
                        text("′")
                    } else {
                        withStyle(if (c == '^') SUPERSCRIPT else SUBSCRIPT) { append(write(start, end, italic)) }
                    }
                    i = next
                }
                c == '{' -> {
                    val close = groupEnd(s, i).coerceAtMost(to)
                    append(write(i + 1, close, italic))
                    i = close + 1
                }
                c == '}' -> i++
                c == '&' -> { text(if (lastSpace) " " else "  "); i++ }
                c == '~' -> { text(" "); i++ }
                c == '\'' -> { text("′"); i++ }
                c == '-' -> { text("−"); i++ }
                c.isWhitespace() -> {
                    if (!lastSpace && c != '\n') text(" ")
                    i++
                }
                c.isLetter() && italic -> {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(c) }
                    lastSpace = false
                    i++
                }
                else -> { text(c.toString()); i++ }
            }
        }
    }

    private inline fun AnnotatedString.Builder.withStyle(style: SpanStyle, block: AnnotatedString.Builder.() -> Unit) {
        pushStyle(style)
        block()
        pop()
    }

    /** The argument at [from]: a group's inside, one command, or one character; and the index after it. */
    private fun argument(from: Int, to: Int): Triple<Int, Int, Int> {
        var i = from
        while (i < to && s[i] == ' ') i++
        if (i >= to) return Triple(i, i, i)
        return when {
            s[i] == '{' -> {
                val close = groupEnd(s, i).coerceAtMost(to)
                Triple(i + 1, close, (close + 1).coerceAtMost(to))
            }
            s[i] == '\\' && i + 1 < to && s[i + 1].isLetter() -> {
                var j = i + 1
                while (j < to && s[j].isLetter()) j++
                Triple(i, j, j)
            }
            s[i] == '\\' && i + 1 < to -> Triple(i, i + 2, i + 2)
            else -> Triple(i, i + 1, i + 1)
        }
    }

    /** Writes \[name] whose arguments start at [after]; returns the index after them. */
    private fun AnnotatedString.Builder.command(name: String, after: Int, to: Int, italic: Boolean): Int {
        SYMBOLS[name]?.let {
            append(it)
            return after
        }
        when {
            name in FUNCTIONS -> {
                withStyle(UPRIGHT) { append(name) }
                return after
            }
            name in DROPPED -> {
                // \left. and \right. have no delimiter.
                var next = after
                if ((name == "left" || name == "right") && next < to && s[next] == '.') next++
                if (name == "label") next = argument(next, to).third
                return next
            }
            name == "frac" || name == "dfrac" || name == "tfrac" || name == "cfrac" -> {
                val (a0, a1, next) = argument(after, to)
                val (b0, b1, end) = argument(next, to)
                append(wrapped(write(a0, a1, italic)))
                append("/")
                append(wrapped(write(b0, b1, italic)))
                return end
            }
            name == "sqrt" -> {
                var next = after
                while (next < to && s[next] == ' ') next++
                if (next < to && s[next] == '[') {
                    val close = s.indexOf(']', next).takeIf { it in next until to } ?: to
                    withStyle(SUPERSCRIPT) { append(write(next + 1, close, italic)) }
                    next = (close + 1).coerceAtMost(to)
                }
                val (a0, a1, end) = argument(next, to)
                append("√")
                append(wrapped(write(a0, a1, italic)))
                return end
            }
            name == "mathbb" -> {
                val (a0, a1, end) = argument(after, to)
                s.substring(a0, a1).forEach { append(BLACKBOARD[it] ?: it.toString()) }
                return end
            }
            name in ACCENTS -> {
                val (a0, a1, end) = argument(after, to)
                append(write(a0, a1, italic))
                append(ACCENTS.getValue(name))
                return end
            }
            name in TEXT_COMMANDS -> {
                val (a0, a1, end) = argument(after, to)
                val plain = name.startsWith("text") || name == "mbox"
                withStyle(TEXT_COMMANDS.getValue(name)) {
                    // \text keeps its spaces and does not set letters in italic.
                    if (plain) append(s.substring(a0, a1)) else append(write(a0, a1, italic = name == "mathit"))
                    commandSpace = plain && s.substring(a0, a1).endsWith(" ")
                }
                return end
            }
            name == "begin" -> {
                matrixAt(s, after - "\\begin".length)?.let { (matrix, end) ->
                    append(inlineMatrix(matrix))
                    return end.coerceAtMost(to)
                }
                // aligned, cases, equation…: the body is written as it is.
                return argument(after, to).third
            }
            name == "end" -> return argument(after, to).third
            name == "not" -> {
                val (a0, a1, end) = argument(after, to)
                append(write(a0, a1, italic))
                append('\u0338')
                return end
            }
            name == "pmod" || name == "bmod" || name == "mod" -> {
                withStyle(UPRIGHT) { append(" mod ") }
                return after
            }
            else -> {
                withStyle(UPRIGHT) { append(name) }
                return after
            }
        }
    }

    private fun inlineMatrix(m: MathPart.Matrix): AnnotatedString = buildAnnotatedString {
        append(m.open.ifEmpty { "[" })
        m.rows.forEachIndexed { r, row ->
            if (r > 0) append("; ")
            row.forEachIndexed { c, cell ->
                if (c > 0) append(" ")
                append(mathText(cell))
            }
        }
        append(m.close.ifEmpty { "]" })
    }

    /** A fraction's side in parentheses when it is more than one term. */
    private fun wrapped(a: AnnotatedString): AnnotatedString =
        if (a.text.trim().any { it in " +−-×·/=±" }) buildAnnotatedString { append("("); append(a); append(")") } else a
}

/**
 * The `$…$` (or `\(…\)`) that starts at [i] in [text]: the math and the index
 * after it, or null. Pandoc's rule keeps prices text: the opening `$` has no
 * space after it, the closing one no space before it and no digit after it.
 */
fun inlineMathAt(text: String, i: Int): Pair<String, Int>? {
    if (text.startsWith("\\(", i)) {
        val end = text.indexOf("\\)", i + 2)
        return if (end > i + 2) text.substring(i + 2, end) to end + 2 else null
    }
    if (text[i] != '$' || (i > 0 && text[i - 1] == '\\')) return null
    if (text.startsWith("$$", i)) {
        val end = text.indexOf("$$", i + 2)
        return if (end > i + 2) text.substring(i + 2, end) to end + 2 else null
    }
    val first = text.getOrNull(i + 1) ?: return null
    if (first.isWhitespace() || first == '$') return null
    var j = i + 1
    while (j < text.length) {
        if (text[j] == '\\') {
            j += 2
            continue
        }
        if (text[j] == '$') {
            val ok = !text[j - 1].isWhitespace() && text.getOrNull(j + 1)?.isDigit() != true
            return if (ok) text.substring(i + 1, j) to j + 1 else null
        }
        j++
    }
    return null
}
