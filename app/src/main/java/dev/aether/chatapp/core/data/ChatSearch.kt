package dev.aether.chatapp.core.data

/** "50%_off" → `%50\%\_off%`: the typed text matched literally anywhere, for `LIKE … ESCAPE '\'`. */
fun likePattern(query: String): String =
    "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

/** Where [query] sits in a [snippet] line, as a range of the snippet's characters. */
data class Snippet(val text: String, val match: IntRange?)

/**
 * A one-line excerpt of [text] around the first [query] match (ignoring
 * case), about [width] characters, whitespace folded to single spaces, with
 * "…" where it was cut. Without a match, the start of the text.
 */
fun snippet(text: String, query: String, width: Int = 80): Snippet {
    val flat = text.replace(WHITESPACE, " ").trim()
    val q = query.trim()
    val at = if (q.isEmpty()) -1 else flat.indexOf(q, ignoreCase = true)
    if (at < 0) {
        val cut = flat.length > width
        return Snippet(if (cut) flat.take(width).trimEnd() + "…" else flat, null)
    }
    // Keep about a third of the room before the match, so it reads in context.
    var start = (at - (width - q.length).coerceAtLeast(0) / 3).coerceAtLeast(0)
    val end = (start + width).coerceAtMost(flat.length).coerceAtLeast(at + q.length)
    start = (end - width).coerceAtLeast(0).coerceAtMost(start)
    // Start at a word, not in the middle of one.
    if (start > 0) {
        val space = flat.indexOf(' ', start)
        if (space in (start + 1)..at) start = space + 1
    }
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < flat.length) "…" else ""
    val body = flat.substring(start, end)
    val from = prefix.length + (at - start)
    return Snippet(prefix + body + suffix, from until from + q.length)
}

private val WHITESPACE = Regex("""\s+""")
