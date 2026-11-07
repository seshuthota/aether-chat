package dev.aether.chatapp.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTest {
    private fun user(id: Long, text: String) = UiMessage(id, ChatRole.USER, text)
    private fun assistant(id: Long, text: String, state: MessageState = MessageState.COMPLETE) =
        UiMessage(id, ChatRole.ASSISTANT, text, state)

    @Test
    fun keepsTurnsInOrder() {
        val messages = listOf(user(1, "hi"), assistant(2, "hello"), user(3, "again"))
        assertEquals(
            listOf(
                ChatMessage(ChatRole.USER, "hi"),
                ChatMessage(ChatRole.ASSISTANT, "hello"),
                ChatMessage(ChatRole.USER, "again"),
            ),
            conversationForEngine(messages),
        )
    }

    @Test
    fun includesAStoppedReplyButNotAnError() {
        val messages = listOf(
            user(1, "tell me a story"),
            assistant(2, "once upon", MessageState.STOPPED),
            assistant(3, "boom", MessageState.ERROR),
        )
        assertEquals(
            listOf(
                ChatMessage(ChatRole.USER, "tell me a story"),
                ChatMessage(ChatRole.ASSISTANT, "once upon"),
            ),
            conversationForEngine(messages),
        )
    }

    @Test
    fun dropsTheStreamingPlaceholderAndBlanks() {
        val messages = listOf(user(1, "hi"), assistant(2, "", MessageState.STREAMING))
        assertEquals(listOf(ChatMessage(ChatRole.USER, "hi")), conversationForEngine(messages))
    }

    @Test
    fun aBlankConversationIsEmpty() {
        assertTrue(conversationForEngine(emptyList()).isEmpty())
    }
}
