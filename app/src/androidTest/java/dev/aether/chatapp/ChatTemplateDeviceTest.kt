package dev.aether.chatapp

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.chat.ChatMessage
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.ChatStats
import dev.aether.chatapp.core.chat.FamilySampling
import dev.aether.chatapp.core.chat.FamilySamplings
import dev.aether.chatapp.core.chat.FinishReason
import dev.aether.chatapp.core.chat.replyBudget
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The engine renders each model's own chat template, hides its reasoning
 * span, and the app sends the family's sampling (top-k, repetition penalty)
 * through setSampling. Runs with instruct models in the app's library or in
 * files/eval/ (outside the library), where scripts/phone-test.sh copies
 * SmolLM2-360M-Instruct, LFM3-1.7B and Gemma 4 E2B when the host has them;
 * each test is skipped when its model is absent.
 *
 * The app stays in the foreground while they run: a reasoning reply on one
 * core takes minutes, and a background process is frozen by the cached-app
 * freezer (the engine thread sits in do_freezer_trap and the test hangs).
 */
@RunWith(AndroidJUnit4::class)
class ChatTemplateDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var activity: ActivityScenario<MainActivity>? = null

    @Before
    fun foreground() {
        activity = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun background() {
        activity?.close()
    }

    /** Template markers and reasoning tags of every family: none may reach the reply. */
    private val leaks = listOf(
        "<|im_start|>", "<|im_end|>", "<|endoftext|>", "<think>", "</think>",
        "<|turn>", "<turn|>", "<|channel>", "<channel|>", "<start_of_turn>", "<end_of_turn>",
    )

    private data class Turn(val text: String, val stats: ChatStats)

    /**
     * A conversation as ChatViewModel runs it: the family's sampling, the
     * reply budget with the reasoning allowance, reasoning hidden, the stop
     * flag cleared before each turn, and the visible reply fed back.
     */
    private fun chat(
        file: String,
        family: FamilySampling,
        vararg turns: String,
        thinking: Boolean? = null,
        maxTokens: Int = 128,
    ): List<Turn> = runBlocking {
        val f = listOf("models", "eval").map { File(context.filesDir, "$it/$file") }.firstOrNull { it.isFile }
        assumeTrue("no $file on the phone", f != null)
        f!!
        val host = EngineHost(context.filesDir)
        try {
            // The instrumented process runs in the background cpuset, where the
            // app's 2-7 pinning is refused; EngineHostTest pins core 0 too.
            host.load(LocalModel(f, f.nameWithoutExtension), Backend.CPU, LoadOpts(cores = "0")).getOrThrow()
            val thinkingSetting = when (thinking) { null -> -1; true -> 1; false -> 0 }
            val contextTokens = host.contextLength() ?: 4096
            val sampler = replyBudget(maxTokens, thinkingSetting, family, contextTokens)
            val messages = mutableListOf<ChatMessage>()
            val out = mutableListOf<Turn>()
            for (t in turns) {
                messages += ChatMessage(ChatRole.USER, t)
                // As ChatViewModel starts every turn (clears a Stop pressed
                // after the last reply ended).
                host.resetStop()
                val sampling = Sampling(
                    temperature = family.temperature, topP = family.topP, topK = family.topK,
                    minP = family.minP, repeatPenalty = family.repeatPenalty,
                    repeatLastN = family.repeatLastN, seed = 1, thinking = thinking,
                    maxTokens = minOf(sampler, contextTokens - (host.promptLength(messages) ?: 0))
                        .coerceAtLeast(1),
                )
                val events = withTimeout(600_000) { host.chat(messages, sampling).toList() }
                events.filterIsInstance<ChatEvent.Failed>().firstOrNull()?.let { throw it.error }
                val text = events.filterIsInstance<ChatEvent.Text>().joinToString("") { it.text }.trim()
                val stats = events.filterIsInstance<ChatEvent.Done>().single().stats
                android.util.Log.i(
                    "ChatTemplateTest",
                    "$file turn=${out.size + 1} finish=${stats.finish} tokens=${stats.replyTokens} " +
                        "reply=${text.replace("\n", " / ")}",
                )
                out += Turn(text, stats)
                messages += ChatMessage(ChatRole.ASSISTANT, text)
            }
            out
        } finally {
            host.shutdown()
        }
    }

    private fun assertClean(turn: Turn) {
        assertTrue("reply was empty (${turn.stats.finish})", turn.text.isNotBlank())
        leaks.forEach { assertFalse("leaked $it: ${turn.text}", turn.text.contains(it)) }
        assertEquals("the reply did not end its turn: ${turn.text}", FinishReason.END_OF_TURN, turn.stats.finish)
    }

    private fun Turn.mentions(vararg words: String) = words.any { it in text.lowercase() }

    @Test
    fun smolLm2UsesItsOwnSystemMessage() {
        val (who) = chat("smollm2-360m-instruct-q8_0.gguf", FamilySamplings.SMOLLM2,
            "Hi! Who are you, and who made you? One sentence.")
        assertClean(who)
        assertTrue("SmolLM2 did not name Hugging Face: ${who.text}", who.mentions("hugging face", "smollm"))
        assertFalse("SmolLM2 still thinks it is Qwen: ${who.text}", who.mentions("qwen", "alibaba"))
    }

    @Test
    fun qwen25NamesItselfAndRemembersAcrossTurns() {
        val (who) = chat("qwen2.5-0.5b-instruct-q4_0.gguf", FamilySamplings.QWEN2, "Who made you? One sentence.")
        assertClean(who)
        assertTrue("Qwen did not name Alibaba/Qwen: ${who.text}", who.mentions("qwen", "alibaba"))
        val recall = chat("qwen2.5-0.5b-instruct-q4_0.gguf", FamilySamplings.QWEN2,
            "My name is Priya and my favourite game is chess. Just say hello.",
            "What is my name, and what game do I like?").last()
        assertClean(recall)
        assertTrue("Qwen forgot: ${recall.text}", recall.mentions("priya") && recall.mentions("chess"))
    }

    /** LFM3 reasons by default: the span stays hidden and the budget leaves room for the answer. */
    @Test
    fun lfm3ReasonsHiddenAndAnswers() {
        val turns = chat("LFM3-1.7B-Q4_K_M.gguf", FamilySamplings.LFM3,
            "My name is Priya. What is 17 * 23? Reply with just the number.",
            "What is my name?")
        turns.forEach(::assertClean)
        assertTrue("LFM3 got the sum wrong: ${turns[0].text}", "391" in turns[0].text)
        assertTrue("LFM3 forgot the name: ${turns[1].text}", turns[1].mentions("priya"))
    }

    @Test
    fun lfm3AnswersWithThinkingOff() {
        val (who) = chat("LFM3-1.7B-Q4_K_M.gguf", FamilySamplings.LFM3,
            "Who are you, and who made you? One sentence.", thinking = false)
        assertClean(who)
        assertTrue("LFM3 did not name itself: ${who.text}", who.mentions("lfm", "liquid"))
    }

    @Test
    fun gemma4NamesItselfAndRemembersAcrossTurns() {
        val turns = chat("gemma-4-E2B-it-Q4_0.gguf", FamilySamplings.GEMMA4,
            "Who are you, and who made you? One sentence.",
            "My favourite game is chess. What is my favourite game?")
        turns.forEach(::assertClean)
        assertTrue("Gemma did not name itself: ${turns[0].text}", turns[0].mentions("gemma", "google"))
        assertTrue("Gemma forgot: ${turns[1].text}", turns[1].mentions("chess"))
    }

    @Test
    fun gemma4HidesItsReasoningWhenThinking() {
        val (sum) = chat("gemma-4-E2B-it-Q4_0.gguf", FamilySamplings.GEMMA4,
            "What is 17 * 23? Reply with just the number.", thinking = true)
        assertClean(sum)
        assertTrue("Gemma got the sum wrong: ${sum.text}", "391" in sum.text)
    }
}
