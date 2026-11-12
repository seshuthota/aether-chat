package dev.aether.chatapp

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.data.AppDatabase
import dev.aether.chatapp.core.data.ConversationEntity
import dev.aether.chatapp.core.data.MessageEntity
import dev.aether.chatapp.core.data.likePattern
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The drawer's search query on a real SQLite (Room's SQL can't run on the PC here). */
@RunWith(AndroidJUnit4::class)
class ChatSearchDaoTest {
    private lateinit var db: AppDatabase

    @Before
    fun setUp(): Unit = runBlocking {
        db =Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java)
            .build()
        val older = chat("Quantization notes", updatedAt = 1)
        message(older, 0, "What is Q4_K_M?")
        message(older, 1, "A 4-bit k-quant with 50% smaller files.")
        val newer = chat("Trip plan", updatedAt = 2)
        message(newer, 0, "Plan a trip to Goa")
        message(newer, 1, "Day 1: beaches. Q4 is not a beach.")
        chat("Empty", updatedAt = 3)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun chat(title: String, updatedAt: Long): Long = db.conversations().insert(
        ConversationEntity(title = title, modelId = null, modelName = "M", systemPrompt = null, createdAt = 0, updatedAt = updatedAt),
    )

    private suspend fun message(chat: Long, position: Int, content: String) {
        db.messages().insert(
            MessageEntity(conversationId = chat, position = position, role = "user", content = content, state = "complete", createdAt = 0),
        )
    }

    private fun search(q: String) = runBlocking { db.conversations().search(likePattern(q)) }

    @Test
    fun findsMessagesNewestChatFirstWithTheLatestMatch() {
        val hits = search("q4")
        assertEquals(listOf("Trip plan", "Quantization notes"), hits.map { it.title })
        assertEquals("Day 1: beaches. Q4 is not a beach.", hits[0].matchText)
        assertEquals("What is Q4_K_M?", hits[1].matchText)
    }

    @Test
    fun aTitleMatchHasNoMessage() {
        val hit = search("quantization").single()
        assertEquals("Quantization notes", hit.title)
        assertNull(hit.matchText)
    }

    @Test
    fun percentAndUnderscoreAreLiteral() {
        assertEquals(listOf("Quantization notes"), search("50%").map { it.title })
        assertEquals(listOf("Quantization notes"), search("Q4_K").map { it.title })
        // Unescaped, "_" would match any character: "Q4 i" has none.
        assertEquals(emptyList<String>(), search("Q4_i").map { it.title })
    }
}
