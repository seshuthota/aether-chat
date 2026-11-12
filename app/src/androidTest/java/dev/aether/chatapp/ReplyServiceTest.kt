package dev.aether.chatapp

import android.app.ActivityManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.chat.ChatMessage
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.FinishReason
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.ChatEvent
import dev.aether.chatapp.core.engine.EngineState
import dev.aether.chatapp.core.engine.LoadOpts
import dev.aether.chatapp.core.engine.ReplyService
import dev.aether.chatapp.core.engine.Sampling
import dev.aether.chatapp.core.models.LocalModel
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A reply started in the app keeps going after the app leaves the
 * foreground: ReplyService holds the process out of the cached-app freezer,
 * which otherwise stops the engine thread mid-reply (seen 2026-11-09 with
 * LFM3 and Gemma 4 reasoning). Uses the app's own EngineHost, since the
 * service watches that one.
 */
@RunWith(AndroidJUnit4::class)
class ReplyServiceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val engine = (context.applicationContext as AetherChatApp).container.engine

    @Suppress("DEPRECATION") // getRunningServices still lists the caller's own services.
    private fun serviceRunning(): Boolean =
        context.getSystemService(ActivityManager::class.java).getRunningServices(50)
            .any { it.service.className == ReplyService::class.java.name && it.foreground }

    @Test
    fun aReplyFinishesAfterTheAppLeavesTheForeground() = runBlocking {
        val file = listOf("models", "eval").map { File(context.filesDir, "$it/qwen2.5-0.5b-instruct-q4_0.gguf") }
            .firstOrNull { it.isFile }
        assumeTrue("no Qwen2.5 0.5B on the phone", file != null)
        val activity = ActivityScenario.launch(MainActivity::class.java)
        try {
            engine.load(LocalModel(file!!, file.nameWithoutExtension), Backend.CPU, LoadOpts(cores = "0")).getOrThrow()
            engine.resetStop()
            // Long enough (1024 tokens on one core) to outlast the freezer's
            // delay once the app is in the background.
            val reply = async {
                engine.chat(
                    listOf(ChatMessage(ChatRole.USER, "Write a long story about a lighthouse keeper, in many chapters.")),
                    Sampling(temperature = 0.7f, topP = 0.9f, maxTokens = 1024, seed = 1),
                ).toList()
            }
            withTimeout(30_000) { engine.state.first { it is EngineState.Generating } }
            withTimeout(10_000) { while (!serviceRunning()) delay(100) }

            activity.close()
            val events = withTimeout(600_000) { reply.await() }

            events.filterIsInstance<ChatEvent.Failed>().firstOrNull()?.let { throw it.error }
            val stats = events.filterIsInstance<ChatEvent.Done>().single().stats
            assertTrue("the reply stopped at ${stats.replyTokens} tokens (${stats.finish})", stats.replyTokens > 200)
            assertTrue(stats.finish == FinishReason.LENGTH || stats.finish == FinishReason.END_OF_TURN)
            withTimeout(10_000) { while (serviceRunning()) delay(100) }
            assertFalse(serviceRunning())
        } finally {
            activity.close()
            engine.unload()
        }
    }

    /** The notification's Stop action ends the reply as the chat screen's Stop does. */
    @Test
    fun theNotificationStopEndsTheReply() = runBlocking {
        val file = listOf("models", "eval").map { File(context.filesDir, "$it/qwen2.5-0.5b-instruct-q4_0.gguf") }
            .firstOrNull { it.isFile }
        assumeTrue("no Qwen2.5 0.5B on the phone", file != null)
        val activity = ActivityScenario.launch(MainActivity::class.java)
        try {
            engine.load(LocalModel(file!!, file.nameWithoutExtension), Backend.CPU, LoadOpts(cores = "0")).getOrThrow()
            engine.resetStop()
            val reply = async {
                engine.chat(
                    listOf(ChatMessage(ChatRole.USER, "Write a long story about a lighthouse keeper.")),
                    Sampling(temperature = 0.7f, topP = 0.9f, maxTokens = 1024, seed = 1),
                ).toList()
            }
            withTimeout(10_000) { while (!serviceRunning()) delay(100) }
            context.startService(
                android.content.Intent(context, ReplyService::class.java).setAction(ReplyService.ACTION_STOP),
            )
            val stats = withTimeout(60_000) { reply.await() }.filterIsInstance<ChatEvent.Done>().single().stats
            assertEquals(FinishReason.CANCELLED, stats.finish)
            withTimeout(10_000) { while (serviceRunning()) delay(100) }
        } finally {
            activity.close()
            engine.resetStop()
            engine.unload()
        }
    }
}
