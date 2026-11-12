package dev.aether.chatapp.core.chat

/**
 * A conversation as Markdown for the share sheet: the title, the system
 * prompt as a quote, then each turn under its author. Failed and empty
 * replies are left out; a stopped reply says so.
 */
fun conversationAsMarkdown(title: String, systemPrompt: String?, messages: List<UiMessage>): String =
    buildString {
        append("# ").append(title.ifBlank { "Chat" }).append("\n\n")
        if (!systemPrompt.isNullOrBlank()) {
            append(systemPrompt.trim().lines().joinToString("\n") { "> $it".trimEnd() })
            append("\n\n")
        }
        for (message in messages) {
            if (message.state == MessageState.ERROR || message.content.isBlank()) continue
            val author = when (message.role) {
                ChatRole.USER -> "You"
                ChatRole.ASSISTANT -> message.modelName ?: "Assistant"
                ChatRole.SYSTEM -> "System"
            }
            append("**").append(author).append("**\n\n")
            append(message.content.trim()).append("\n\n")
            if (message.state == MessageState.STOPPED) append("*(stopped)*\n\n")
        }
    }.trimEnd() + "\n"
