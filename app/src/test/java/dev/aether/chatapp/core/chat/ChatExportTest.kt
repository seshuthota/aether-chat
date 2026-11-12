package dev.aether.chatapp.core.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatExportTest {
    @Test
    fun aConversationWithASystemPromptAndAStoppedReply() {
        val messages = listOf(
            UiMessage(1, ChatRole.USER, "What is GGUF?"),
            UiMessage(2, ChatRole.ASSISTANT, "A file format.\n", modelName = "Qwen2.5 0.5B Instruct"),
            UiMessage(3, ChatRole.USER, "  More, please  "),
            UiMessage(4, ChatRole.ASSISTANT, "It holds", MessageState.STOPPED, modelName = "Qwen2.5 0.5B Instruct"),
        )

        assertEquals(
            """
            # GGUF

            > Be brief.
            >
            > Use lists.

            **You**

            What is GGUF?

            **Qwen2.5 0.5B Instruct**

            A file format.

            **You**

            More, please

            **Qwen2.5 0.5B Instruct**

            It holds

            *(stopped)*

            """.trimIndent(),
            conversationAsMarkdown("GGUF", "Be brief.\n\nUse lists.", messages),
        )
    }

    @Test
    fun failedAndEmptyRepliesAreLeftOut() {
        val messages = listOf(
            UiMessage(1, ChatRole.USER, "hi"),
            UiMessage(2, ChatRole.ASSISTANT, "out of memory", MessageState.ERROR),
            UiMessage(3, ChatRole.ASSISTANT, "", MessageState.STOPPED),
            UiMessage(4, ChatRole.ASSISTANT, "hello"),
        )

        assertEquals(
            "# Chat\n\n**You**\n\nhi\n\n**Assistant**\n\nhello\n",
            conversationAsMarkdown(" ", null, messages),
        )
    }
}
