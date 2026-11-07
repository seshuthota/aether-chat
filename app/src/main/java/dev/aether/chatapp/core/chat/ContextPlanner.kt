package dev.aether.chatapp.core.chat

data class PlannedContext(
    val messages: List<ChatMessage>,
    val droppedPairs: Int,
    val promptTokens: Int,
    val fits: Boolean,
)

/**
 * Drops the oldest user/assistant pairs until the rendered conversation plus
 * [maxTokens] fits [contextTokens]. The system prompt and the last user
 * message are never dropped. If anything was dropped, it keeps dropping down
 * to ~60% of the context so the next turns do not drop again (PLAN.md 9.1).
 *
 * [measure] is the engine's promptLength for the candidate list; the caller
 * passes a suspend wrapper around EngineHost.promptLength.
 */
suspend fun planContext(
    systemPrompt: String?,
    messages: List<ChatMessage>,
    contextTokens: Int,
    maxTokens: Int,
    measure: suspend (List<ChatMessage>) -> Int,
): PlannedContext {
    val system = systemPrompt?.takeIf { it.isNotBlank() }?.let { ChatMessage(ChatRole.SYSTEM, it) }
    val body = messages.filter { it.role != ChatRole.SYSTEM }.toMutableList()

    fun build(): List<ChatMessage> = listOfNotNull(system) + body

    fun dropOldestPair(): Boolean {
        val firstUser = body.indexOfFirst { it.role == ChatRole.USER }
        if (firstUser < 0) return false
        // Keep the last user message (the turn being answered).
        if (body.drop(firstUser + 1).none { it.role == ChatRole.USER }) return false
        body.removeAt(firstUser)
        while (firstUser < body.size && body[firstUser].role == ChatRole.ASSISTANT) {
            body.removeAt(firstUser)
        }
        return true
    }

    var dropped = 0
    var prompt = measure(build())
    while (prompt + maxTokens > contextTokens && dropOldestPair()) {
        dropped++
        prompt = measure(build())
    }
    val fitsAfterDropping = prompt + maxTokens <= contextTokens

    if (dropped > 0 && fitsAfterDropping) {
        val target = (contextTokens * 6) / 10
        while (prompt + maxTokens > target && dropOldestPair()) {
            dropped++
            prompt = measure(build())
        }
    }

    return PlannedContext(
        messages = build(),
        droppedPairs = dropped,
        promptTokens = prompt,
        fits = prompt + maxTokens <= contextTokens,
    )
}
