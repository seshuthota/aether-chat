package dev.aether.chatapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.chat.ChatMessage
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.FinishReason
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.ChatEvent
import dev.aether.chatapp.core.engine.EngineHost
import dev.aether.chatapp.core.engine.LoadOpts
import dev.aether.chatapp.core.engine.Sampling
import dev.aether.chatapp.core.models.LocalModel
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs on the phone with a tiny model pushed by scripts/phone-test.sh. These
 * check the app's wiring (load, streaming, stats, stop, reload), not the
 * engine's output; PLAN.md 11.2.
 */
@RunWith(AndroidJUnit4::class)
class EngineHostTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun model(): LocalModel {
        // Prefer a model already in the app's library (internal storage);
        // scripts/phone-test.sh's pushed test.gguf is the clean-device
        // fallback.
        val library = (File(context.filesDir, "models")
            .listFiles { f -> f.isFile && f.name.endsWith(".gguf", true) }
            ?.toList().orEmpty() +
            context.getExternalFilesDir(null)
                ?.listFiles { f -> f.isFile && f.name.endsWith(".gguf", true) }
                ?.toList().orEmpty())
            .sortedBy { it.length() }
        val file = library.firstOrNull() ?: File(context.filesDir, "test.gguf")
        assumeTrue("push $file with scripts/phone-test.sh", file.isFile)
        return LocalModel(file, file.nameWithoutExtension)
    }

    @Test
    fun cpuGreedyReplyHasStats() = runBlocking {
        val host = EngineHost(context.filesDir)
        try {
            val loaded = host.load(model(), Backend.CPU, LoadOpts(cores = "0")).getOrThrow()
            assertEquals(Backend.CPU, loaded.info.backend)
            val events = withTimeout(120_000) {
                host.chat(
                    listOf(ChatMessage(ChatRole.USER, "Hello")),
                    Sampling(temperature = 0f, topP = 0f, maxTokens = 8, seed = 1),
                ).toList()
            }
            val text = events.filterIsInstance<ChatEvent.Text>().joinToString("") { it.text }
            val done = events.filterIsInstance<ChatEvent.Done>().single()
            assertTrue("reply was empty", text.isNotBlank())
            assertTrue(done.stats.prefillTokens > 0)
            assertTrue(done.stats.replyTokens in 1..8)
        } finally {
            host.shutdown()
        }
    }

    @Test
    fun stopReturnsPromptlyAndTheNextTurnWorks() = runBlocking {
        val host = EngineHost(context.filesDir)
        try {
            host.load(model(), Backend.CPU, LoadOpts(cores = "0")).getOrThrow()
            val first = mutableListOf<ChatEvent>()
            val job = launch {
                host.chat(
                    listOf(ChatMessage(ChatRole.USER, "Count to a hundred")),
                    Sampling(maxTokens = 400),
                ).toList(first)
            }
            withTimeout(120_000) {
                while (first.none { it is ChatEvent.Text }) delay(50)
            }
            host.stop()
            withTimeout(30_000) { job.join() }
            val done = first.filterIsInstance<ChatEvent.Done>().single()
            assumeTrue("the model ended before Stop reached it", done.stats.finish == FinishReason.CANCELLED)

            host.resetStop()
            val again = withTimeout(120_000) {
                host.chat(
                    listOf(ChatMessage(ChatRole.USER, "Hi")),
                    Sampling(maxTokens = 4),
                ).toList()
            }
            assertTrue(again.filterIsInstance<ChatEvent.Text>().joinToString("") { it.text }.isNotBlank())
        } finally {
            host.shutdown()
        }
    }
}
