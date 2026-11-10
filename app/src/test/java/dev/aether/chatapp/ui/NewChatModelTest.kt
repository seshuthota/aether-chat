package dev.aether.chatapp.ui

import dev.aether.chatapp.core.data.ConversationSummary
import dev.aether.chatapp.core.data.ModelEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewChatModelTest {
    private fun model(id: String, addedAt: Long, lastUsedAt: Long? = null) = ModelEntity(
        id = id, name = id, family = "f", architecture = "a", fileType = "Q4_K_M", path = "/m/$id.gguf",
        sizeBytes = 1, sha256 = null, source = "hf", contextLength = 4096, backends = 1,
        addedAt = addedAt, lastUsedAt = lastUsedAt,
    )

    private fun emptyChat(modelId: String, updatedAt: Long) =
        ConversationSummary(1, "New chat", modelId, modelId, createdAt = updatedAt, updatedAt = updatedAt, lastMessage = null)

    @Test
    fun aModelJustDownloadedWinsOverTheOneUsedLast() {
        val used = model("qwen", addedAt = 100, lastUsedAt = 500)
        val fresh = model("gemma", addedAt = 900)

        assertEquals("gemma", modelForNewChat(listOf(used, fresh))!!.id)
    }

    @Test
    fun otherwiseTheOneUsedLast() {
        val used = model("qwen", addedAt = 100, lastUsedAt = 1_000)
        val older = model("gemma", addedAt = 900)

        assertEquals("qwen", modelForNewChat(listOf(older, used))!!.id)
        assertNull(modelForNewChat(emptyList()))
    }

    @Test
    fun anEmptyChatTakesAModelDownloadedAfterIt() {
        assertTrue(switchEmptyChat(emptyChat("qwen", updatedAt = 500), model("gemma", addedAt = 900)))
    }

    @Test
    fun anEmptyChatKeepsAModelPickedAfterTheDownload() {
        // The user picked qwen in the empty chat at 1000, after gemma arrived at 900.
        assertFalse(switchEmptyChat(emptyChat("qwen", updatedAt = 1_000), model("gemma", addedAt = 900)))
        assertFalse(switchEmptyChat(emptyChat("gemma", updatedAt = 500), model("gemma", addedAt = 900)))
    }
}
