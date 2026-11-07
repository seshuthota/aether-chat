package dev.aether.chatapp.core.chat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextPlannerTest {
    private fun user(text: String) = ChatMessage(ChatRole.USER, text)
    private fun assistant(text: String) = ChatMessage(ChatRole.ASSISTANT, text)

    /** 10 tokens for a system message, one per character otherwise. */
    private fun measure(messages: List<ChatMessage>): Int = messages.sumOf {
        if (it.role == ChatRole.SYSTEM) 10 else it.content.length
    }

    @Test
    fun keepsTheSystemAndLastUserAndDropsOldPairs() = runBlocking {
        val messages = listOf(
            user("aaaa"),
            assistant("bbbb"),
            user("cccc"),
            assistant("dddd"),
            user("eeee"),
        )

        val plan = planContext("system", messages, contextTokens = 30, maxTokens = 5, ::measure)

        assertEquals(2, plan.droppedPairs)
        assertTrue(plan.fits)
        assertEquals(
            listOf(ChatMessage(ChatRole.SYSTEM, "system"), ChatMessage(ChatRole.USER, "eeee")),
            plan.messages,
        )
    }

    @Test
    fun doesNotDropWhenEverythingFits() = runBlocking {
        val messages = listOf(user("aaaa"), assistant("bbbb"), user("cccc"))

        val plan = planContext("system", messages, contextTokens = 30, maxTokens = 5, ::measure)

        assertEquals(0, plan.droppedPairs)
        assertTrue(plan.fits)
        assertEquals(3, plan.messages.count { it.role != ChatRole.SYSTEM })
    }

    @Test
    fun aSingleUserMessageThatIsTooLongDoesNotFit() = runBlocking {
        val plan = planContext(
            "system",
            listOf(user("x".repeat(30))),
            contextTokens = 30,
            maxTokens = 5,
            measure = ::measure,
        )

        assertFalse(plan.fits)
        assertEquals(2, plan.messages.size)
        assertEquals(ChatRole.USER, plan.messages.last().role)
    }

    @Test
    fun worksWithoutASystemPrompt() = runBlocking {
        val plan = planContext(
            null,
            listOf(user("aaaa"), assistant("bbbb"), user("cccc")),
            contextTokens = 12,
            maxTokens = 2,
            measure = ::measure,
        )

        assertTrue(plan.fits)
        assertEquals(ChatRole.USER, plan.messages.first().role)
        assertEquals(ChatRole.USER, plan.messages.last().role)
    }
}
