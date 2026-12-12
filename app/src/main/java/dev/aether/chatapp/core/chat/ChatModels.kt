package dev.aether.chatapp.core.chat

/** Who wrote a message; the same three roles the engine's chat template takes. */
enum class ChatRole { SYSTEM, USER, ASSISTANT }

/** One message as the engine sees it. */
data class ChatMessage(val role: ChatRole, val content: String)

/** What kind of reply a stored message is. */
enum class MessageState { COMPLETE, STREAMING, STOPPED, ERROR }

/** Why a reply ended, independent of the engine's own enum. */
enum class FinishReason { LENGTH, END_OF_TURN, STOP, CANCELLED }

/**
 * What a mixture-of-experts model's cache did for one reply (docs/moe.md X4):
 * experts needed that were in memory or not, the bytes read from storage and
 * the time the reply waited for them.
 */
data class ExpertStats(val cacheMb: Int, val hits: Long, val misses: Long, val bytesRead: Long, val waitMs: Double) {
    val hitPercent: Double? get() = (hits + misses).takeIf { it > 0 }?.let { hits * 100.0 / it }

    /** MB read for each token worked through, the prompt's included. */
    fun mbPerToken(tokens: Int): Double? = tokens.takeIf { it > 0 }?.let { bytesRead / 1e6 / it }
}

/** What one reply did, copied out of the engine's Stats. */
data class ChatStats(
    val prefillTokens: Int,
    val prefillMs: Double,
    val decodeTokens: Int,
    val decodeMs: Double,
    val reusedTokens: Int,
    val replyTokens: Int,
    val finish: FinishReason,
    val experts: ExpertStats? = null,
)

/** A message as the UI shows it. [modelName] is the model that wrote a reply. */
data class UiMessage(
    val id: Long,
    val role: ChatRole,
    val content: String,
    val state: MessageState = MessageState.COMPLETE,
    val stats: ChatStats? = null,
    val modelName: String? = null,
    val position: Int = 0,
    val backend: String? = null,
    /** The model's reasoning before [content]: shown, never sent back to it. */
    val thinking: String = "",
    /** How long it reasoned; null while it still does, and for messages without. */
    val thinkingMs: Long? = null,
)

/**
 * The turns to send to the engine: everything with text, in order, except a
 * failed reply. Stopped replies count — the engine's cache holds their text
 * and the next turn reuses it (PLAN.md 9.2).
 */
fun conversationForEngine(messages: List<UiMessage>): List<ChatMessage> =
    messages
        .filter { it.state != MessageState.ERROR && it.content.isNotBlank() }
        .map { ChatMessage(it.role, it.content) }
