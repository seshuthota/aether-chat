package dev.aether.chatapp.core.agent

/** A file write or edit that waits for the user before anything is saved. */
data class FileChange(
    val name: String,
    val before: String?,
    val after: String,
)

data class ChangePreview(
    val name: String,
    val diff: String,
    val creating: Boolean,
)

fun ChangePreview(change: FileChange): ChangePreview = ChangePreview(
    name = change.name,
    diff = unifiedDiff(change.before.orEmpty(), change.after),
    creating = change.before == null,
)

/** A line diff the confirm card can show. Long files show the new text. */
fun unifiedDiff(before: String, after: String): String {
    if (before == after) return "No changes."
    val oldLines = before.lines()
    val newLines = after.lines()
    if (oldLines.size > 250 || newLines.size > 250) {
        val head = newLines.take(80).joinToString("\n") { "+$it" }
        return if (newLines.size > 80) "$head\n… ${newLines.size} lines" else head
    }
    return diffLines(oldLines, newLines).joinToString("\n").take(6_000).ifBlank { "No changes." }
}

private fun diffLines(before: List<String>, after: List<String>): List<String> {
    val n = before.size
    val m = after.size
    val rest = Array(n + 1) { IntArray(m + 1) }
    for (i in n - 1 downTo 0) {
        for (j in m - 1 downTo 0) {
            rest[i][j] = if (before[i] == after[j]) rest[i + 1][j + 1] + 1 else maxOf(rest[i + 1][j], rest[i][j + 1])
        }
    }
    val out = ArrayList<String>(n + m)
    var i = 0
    var j = 0
    while (i < n && j < m) {
        when {
            before[i] == after[j] -> {
                out += " ${before[i]}"
                i++
                j++
            }
            rest[i + 1][j] >= rest[i][j + 1] -> {
                out += "-${before[i]}"
                i++
            }
            else -> {
                out += "+${after[j]}"
                j++
            }
        }
    }
    while (i < n) out += "-${before[i++]}"
    while (j < m) out += "+${after[j++]}"
    return out
}
