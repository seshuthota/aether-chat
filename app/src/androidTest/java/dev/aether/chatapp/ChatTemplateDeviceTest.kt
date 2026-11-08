package dev.aether.chatapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.chat.ChatMessage
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.FamilySampling
import dev.aether.chatapp.core.chat.FamilySamplings
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.ChatEvent
import dev.aether.chatapp.core.engine.EngineHost
import dev.aether.chatapp.core.engine.LoadOpts
import dev.aether.chatapp.core.engine.Sampling
import dev.aether.chatapp.core.models.LocalModel
import java.io.File
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The engine renders each model's own chat template and the app sends the
 * family's sampling (top-k, repetition penalty) through setSampling. Runs
 * with instruct models in the app's library; each is skipped when absent.
 * scripts/phone-test.sh copies SmolLM2-360M-Instruct into files/eval/ when the
 * host has it.
 */
@RunWith(AndroidJUnit4::class)
class ChatTemplateDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val leaks = listOf("<|im_start|>", "<|im_end|>", "<|endoftext|>", "<think>", "</think>")

    private fun reply(file: String, family: FamilySampling, vararg turns: String): String = runBlocking {
        // The app's library, or files/eval/ (outside the library) where
        // scripts/phone-test.sh copies test models.
        val f = listOf("models", "eval").map { File(context.filesDir, "$it/$file") }.firstOrNull { it.isFile }
        assumeTrue("no $file on the phone", f != null)
        f!!
        val host = EngineHost(context.filesDir)
        try {
            // The instrumented process runs in the background cpuset, where the
            // app's 2-7 pinning is refused; EngineHostTest pins core 0 too.
            host.load(LocalModel(f, f.nameWithoutExtension), Backend.CPU, LoadOpts(cores = "0")).getOrThrow()
            val sampling = Sampling(
                temperature = family.temperature, topP = family.topP, topK = family.topK,
                minP = family.minP, repeatPenalty = family.repeatPenalty,
                repeatLastN = family.repeatLastN, maxTokens = 96, seed = 1,
            )
            val messages = mutableListOf<ChatMessage>()
            var last = ""
            for (t in turns) {
                messages += ChatMessage(ChatRole.USER, t)
                // As ChatViewModel starts every turn: a closed flow leaves the
                // stop flag set.
                host.resetStop()
                val events = withTimeout(180_000) { host.chat(messages, sampling).toList() }
                last = events.filterIsInstance<ChatEvent.Text>().joinToString("") { it.text }.trim()
                android.util.Log.i("ChatTemplateTest", "$file turn=${messages.size} done=${events.filterIsInstance<ChatEvent.Done>().singleOrNull()?.stats} reply=${last.replace("\n", " / ")}")
                messages += ChatMessage(ChatRole.ASSISTANT, last)
            }
            last
        } finally {
            host.shutdown()
        }
    }

    private fun assertClean(text: String) {
        assertTrue("reply was empty", text.isNotBlank())
        leaks.forEach { assertFalse("leaked $it: $text", text.contains(it)) }
    }

    @Test
    fun smolLm2UsesItsOwnSystemMessage() {
        val text = reply("smollm2-360m-instruct-q8_0.gguf", FamilySamplings.SMOLLM2,
            "Hi! Who are you, and who made you? One sentence.")
        assertClean(text)
        val low = text.lowercase()
        assertTrue("SmolLM2 did not name Hugging Face: $text", "hugging face" in low || "smollm" in low)
        assertFalse("SmolLM2 still thinks it is Qwen: $text", "qwen" in low || "alibaba" in low)
    }

    @Test
    fun qwen25NamesItselfAndRemembersAcrossTurns() {
        val who = reply("qwen2.5-0.5b-instruct-q4_0.gguf", FamilySamplings.QWEN2, "Who made you? One sentence.")
        assertClean(who)
        assertTrue("Qwen did not name Alibaba/Qwen: $who", "qwen" in who.lowercase() || "alibaba" in who.lowercase())
        val recall = reply("qwen2.5-0.5b-instruct-q4_0.gguf", FamilySamplings.QWEN2,
            "My name is Priya and my favourite game is chess. Just say hello.",
            "What is my name, and what game do I like?")
        assertClean(recall)
        assertTrue("Qwen forgot: $recall", "priya" in recall.lowercase() && "chess" in recall.lowercase())
    }
}
