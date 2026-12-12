package dev.aether.chatapp.core.chat

/**
 * Whether the engine's prompt already opens the reasoning span, so a reply
 * starts inside it with no opening tag: LFM3 and MiniCPM5 unless thinking is
 * off, Qwen3.5 only when it is on (the engine's chat.rs). Qwen3 and Gemma 4
 * write the opening tag themselves. [thinking] is the setting: -1, 0 or 1.
 */
fun promptOpensThinking(architecture: String, thinking: Int): Boolean = when (architecture.lowercase()) {
    "lfm3", "minicpm5_moe" -> thinking != 0
    "qwen35" -> thinking == 1
    else -> false
}

/**
 * Parts a streamed reply into the model's reasoning and its answer. Pieces
 * may split a tag, so the last few characters wait until it is clear whether
 * they start one.
 *
 * A closing tag nothing opened means the prompt had opened the span without
 * [startsInside] saying so (Gemma 4 after a tool's result): with [mayThink],
 * what came before it was reasoning.
 */
class ThinkingSplitter(private val startsInside: Boolean, private val mayThink: Boolean = true) {
    private val held = StringBuilder()
    private val reasoning = StringBuilder()
    private val reply = StringBuilder()
    private var sawTag = false

    /** Whether the model is reasoning now. */
    var inside = startsInside
        private set

    /** Gemma 4 names its span on the first line ("thought"). */
    val thinking: String
        get() {
            val text = reasoning.toString().trimStart()
            return if (CHANNEL_NAME.startsWith(text)) "" else text.removePrefix(CHANNEL_NAME)
        }

    val answer: String get() = if (sawTag) reply.toString().trimStart() else reply.toString()

    fun feed(text: String) {
        held.append(text)
        while (true) {
            val (at, tag) = held.findAnyOf(if (inside) CLOSE else OPEN + CLOSE) ?: break
            val before = held.substring(0, at)
            when {
                inside -> {
                    reasoning.append(before)
                    inside = false
                }
                tag in OPEN -> {
                    reply.append(before)
                    if (reasoning.isNotEmpty()) reasoning.append("\n\n")
                    inside = true
                }
                mayThink && !sawTag -> {
                    reasoning.append(reply).append(before)
                    reply.clear()
                }
                // The answer's own text: it is about the tag.
                else -> reply.append(before).append(tag)
            }
            if (inside || tag in OPEN || mayThink) sawTag = true
            held.delete(0, at + tag.length)
        }
        val keep = (OPEN + CLOSE).maxOf { tag ->
            (minOf(tag.length - 1, held.length) downTo 1).firstOrNull { held.endsWith(tag.substring(0, it)) } ?: 0
        }
        (if (inside) reasoning else reply).append(held, 0, held.length - keep)
        held.delete(0, held.length - keep)
    }

    /**
     * The reply is over. [ended]: the model ended it itself. If it then never
     * closed a span only [startsInside] had opened, the template was not the
     * expected one, or the model skipped the tag: the text is the answer, which
     * must not end up folded away as reasoning.
     */
    fun finish(ended: Boolean) {
        (if (inside) reasoning else reply).append(held)
        held.clear()
        if (ended && inside && !sawTag) {
            reply.append(reasoning)
            reasoning.clear()
        }
        inside = false
    }

    private companion object {
        val OPEN = listOf("<think>", "<|channel>")
        val CLOSE = listOf("</think>", "<channel|>")
        const val CHANNEL_NAME = "thought\n"
    }
}
