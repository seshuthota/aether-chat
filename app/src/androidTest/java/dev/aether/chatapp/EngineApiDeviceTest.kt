package dev.aether.chatapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.agent.TOOL_WEB_SEARCH
import dev.aether.chatapp.core.agent.callsFromReply
import dev.aether.chatapp.core.agent.messagesJson
import dev.aether.chatapp.core.agent.storedCall
import dev.aether.chatapp.core.agent.toolResultMessage
import dev.aether.chatapp.core.agent.toolsJson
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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The engine's app API as the app uses it: prompt progress and Stop while a
 * prompt is read, the GPU's refusal of a model it has no path for, and tool
 * calls through chatJson. Models from scripts/phone-test.sh (files/eval) or
 * the library; a missing one skips its test.
 */
@RunWith(AndroidJUnit4::class)
class EngineApiDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun file(name: String): File {
        val f = listOf("models", "eval").map { File(context.filesDir, "$it/$name") }.firstOrNull { it.isFile }
        assumeTrue("no $name on the phone", f != null)
        return f!!
    }

    /** The smallest model in the library, else the script's test.gguf. */
    private fun small(): LocalModel {
        val f = File(context.filesDir, "models").listFiles { it: File -> it.name.endsWith(".gguf", true) }
            ?.minByOrNull { it.length() }
            ?: File(context.filesDir, "test.gguf")
        assumeTrue("push $f with scripts/phone-test.sh", f.isFile)
        return LocalModel(f, f.nameWithoutExtension)
    }

    /** About [tokens] tokens of plain text. */
    private fun longPrompt(tokens: Int) = (1..tokens / 4).joinToString(" ") { "item$it" }

    @Test
    fun aLongPromptReportsProgressAndStopsMidwayAsStopped() = runBlocking {
        val host = EngineHost(context.filesDir)
        try {
            // SmolLM2-360M: an 8K context, so the prompt is several chunks.
            val f = file("smollm2-360m-instruct-q8_0.gguf")
            host.load(LocalModel(f, f.nameWithoutExtension), Backend.CPU, LoadOpts(cores = "0", maxSeq = 4096)).getOrThrow()
            val messages = listOf(ChatMessage(ChatRole.USER, longPrompt(2400) + "\nSummarize."))
            val prompt = host.promptLength(messages)!!
            assumeTrue("prompt of $prompt tokens is one chunk", prompt > 600)

            val maxTotal = AtomicInteger(0)
            val stoppedAt = AtomicInteger(-1)
            val watcher = launch(Dispatchers.Default) {
                while (isActive) {
                    val live = host.live.value
                    if (live != null) {
                        maxTotal.accumulateAndGet(live.promptTotal, ::maxOf)
                        if (stoppedAt.get() < 0 && live.promptDone >= 256 && live.promptDone < live.promptTotal) {
                            stoppedAt.set(live.promptDone)
                            host.stop()
                        }
                    }
                    delay(5)
                }
            }
            val first = withTimeout(180_000) { host.chat(messages, Sampling(maxTokens = 16, seed = 1)).toList() }
            watcher.cancel()
            first.filterIsInstance<ChatEvent.Failed>().firstOrNull()?.let { throw AssertionError("stopped at ${stoppedAt.get()}: ${it.error}", it.error) }
            val done = first.filterIsInstance<ChatEvent.Done>().single()
            assertTrue("progress total ${maxTotal.get()} for a $prompt-token prompt", maxTotal.get() > 256)
            assumeTrue("the prompt was read before Stop was seen", stoppedAt.get() > 0)
            assertEquals(FinishReason.CANCELLED, done.stats.finish)
            assertEquals("no reply after a Stop in the prompt", 0, done.stats.replyTokens)
            assertTrue(first.none { it is ChatEvent.Text })

            // The chunks read before the Stop stay in the cache.
            host.resetStop()
            val again = withTimeout(180_000) { host.chat(messages, Sampling(maxTokens = 4, seed = 1)).toList() }
            val second = again.filterIsInstance<ChatEvent.Done>().single().stats
            assertTrue("reused ${second.reusedTokens} after stopping at ${stoppedAt.get()}", second.reusedTokens >= 256)
            assertTrue(second.finish != FinishReason.CANCELLED)
        } finally {
            host.shutdown()
        }
    }

    @Test
    fun aStopBeforeThePromptEndsTheTurnAtOnce() = runBlocking {
        val host = EngineHost(context.filesDir)
        try {
            host.load(small(), Backend.CPU, LoadOpts(cores = "0")).getOrThrow()
            host.stop()
            val events = withTimeout(60_000) {
                host.chat(listOf(ChatMessage(ChatRole.USER, "Hello")), Sampling(maxTokens = 32, seed = 1)).toList()
            }
            val done = events.filterIsInstance<ChatEvent.Done>().single()
            assertEquals(FinishReason.CANCELLED, done.stats.finish)
            assertEquals(0, done.stats.replyTokens)
        } finally {
            host.shutdown()
        }
    }

    /** Supra has no GPU path: the engine says UNSUPPORTED and the app runs it on the CPU. */
    @Test
    fun aModelWithoutAGpuPathFallsBackToTheCpu() = runBlocking {
        val f = file("Supra2.5-65M-fixed.Q4_0.gguf")
        val host = EngineHost(context.filesDir)
        try {
            val loaded = host.load(LocalModel(f, f.nameWithoutExtension), Backend.GPU, LoadOpts(cores = "0")).getOrThrow()
            assertEquals(Backend.GPU, loaded.fallbackFrom)
            assertEquals(Backend.CPU, loaded.info.backend)
            assertNotNull(loaded.fallbackError)
        } finally {
            host.shutdown()
        }
    }

    /** A search request becomes a web_search call; its result then gets a text answer. */
    @Test
    fun lfm3CallsAToolThroughChatJsonAndAnswersFromTheResult() = runBlocking {
        val f = file("LFM3-1.7B-Q4_K_M.gguf")
        val host = EngineHost(context.filesDir)
        try {
            val loaded = host.load(LocalModel(f, f.nameWithoutExtension), Backend.CPU, LoadOpts(maxSeq = 4096)).getOrThrow()
            assertTrue("LFM3 renders tools", loaded.info.tools)
            val tools = toolsJson(agent = false, webSearch = true, hasFiles = false)!!
            assertTrue(host.toolsLength(tools) > 20)
            val sampling = Sampling(temperature = 0f, topP = 1f, maxTokens = 200, seed = 1, thinking = false)
            val question = ChatMessage(ChatRole.USER, "Search the web for today's weather in Paris.")

            val first = withTimeout(300_000) { host.chatTools(messagesJson(listOf(question)), tools, sampling).toList() }
            val done = first.filterIsInstance<ChatEvent.Done>().single()
            val reply = done.toolReply
            assertNotNull("no tool call; text: ${first.filterIsInstance<ChatEvent.Text>().joinToString("") { it.text }}", reply)
            val call = callsFromReply(reply!!).calls.single()
            assertEquals(TOOL_WEB_SEARCH, call.tool)
            assertTrue("query ${call.query}", call.query.orEmpty().contains("Paris", ignoreCase = true))

            val result = toolResultMessage(call, "Paris today: sunny, 21 C, light wind.")
            val history = listOf(question, ChatMessage(ChatRole.ASSISTANT, storedCall(call)), ChatMessage(ChatRole.USER, result))
            val second = withTimeout(300_000) { host.chatTools(messagesJson(history), tools, sampling).toList() }
            val answer = second.filterIsInstance<ChatEvent.Text>().joinToString("") { it.text }
            assertNull("called again: $answer", second.filterIsInstance<ChatEvent.Done>().single().toolReply)
            assertTrue("answer: $answer", answer.contains("21"))
        } finally {
            host.shutdown()
        }
    }

    /** SmolLM2's template has no tools, so the app keeps its TOOL lines for it. */
    @Test
    fun aModelWithoutToolsSaysSo() = runBlocking {
        val f = file("smollm2-360m-instruct-q8_0.gguf")
        val host = EngineHost(context.filesDir)
        try {
            val loaded = host.load(LocalModel(f, f.nameWithoutExtension), Backend.CPU, LoadOpts(cores = "0")).getOrThrow()
            assertTrue(!loaded.info.tools)
        } finally {
            host.shutdown()
        }
    }
}
