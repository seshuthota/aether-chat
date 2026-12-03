package dev.aether.chatapp

import android.Manifest
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.duplex.TalkEnd
import dev.aether.chatapp.core.duplex.TalkOptions
import dev.aether.chatapp.core.duplex.TalkRoute
import dev.aether.chatapp.core.duplex.TalkService
import dev.aether.chatapp.core.duplex.TalkState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The live loop through the app (aether-chat-duplex.md T3): a talk starts
 * with RECORD_AUDIO granted, TalkService holds it in the foreground, it
 * runs 8 s and stops cleanly: the service is gone, no thread of the AAR is
 * alive, the engine is released, and `liveStats` counted the steps.
 *
 * Uses the app's own DuplexHost (the service watches that one) with the
 * engine tests' files, and deletes the history row the talk leaves. The
 * speaker plays whatever the model says: run it with headphones plugged
 * in, or expect a murmur in the room.
 */
@RunWith(AndroidJUnit4::class)
class TalkServiceDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val container = (context.applicationContext as AetherChatApp).container

    private fun aarThreads(): List<String> =
        Thread.getAllStackTraces().keys.filter { it.isAlive && it.name.startsWith("aether-duplex-") }.map { it.name }

    @Test
    fun aLiveTalkRunsEightSecondsAndStopsCleanly() = runBlocking {
        assumeTrue(DuplexTestFiles.MISSING, DuplexTestFiles.present)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        // Android 14+ starts a microphone service only while the app is visible.
        val activity = ActivityScenario.launch(MainActivity::class.java)
        val host = container.duplexHost
        var startedAt: Long? = null
        try {
            host.open(TalkOptions(), paths = DuplexTestFiles.paths).getOrThrow()
            // Unguarded: the test may run without headphones, which would end a guarded talk at once.
            host.start(TalkRoute(), guarded = false).getOrThrow()
            assertTrue(host.state.value is TalkState.Talking)
            withTimeout(10_000) { TalkService.running.first { it } }
            assertTrue("a talk holds the engine", container.engine.reserved)

            delay(8_000)
            val live = host.live.value
            DuplexTestFiles.report(
                "TalkMeasure: 8 s live: ${live.stats.steps} steps, ${live.stats.lateSteps} late, " +
                    "slowest ${"%.1f".format(live.stats.maxStepMs)} ms, ${live.stats.underruns} underruns, " +
                    "positions ${live.positions}/${live.contextLength}",
            )
            assertTrue("the room left is reported (DE3): ${live.positions}", live.positions > 0 && live.contextLength == 4096)

            host.stop()
            val ended = host.state.value as TalkState.Ended
            startedAt = ended.result.startedAtMs
            // The model may close the talk by itself; it must not fail or lose the microphone.
            assertTrue("ended ${ended.reason}: ${ended.error}", ended.reason == TalkEnd.STOPPED || ended.reason == TalkEnd.CLOSED)
            assertNull(ended.error)
            assertTrue("liveStats counted the steps: ${ended.result.stats}", ended.result.stats.steps >= 25)
            assertTrue("no turn left open", ended.result.turns.none { it.open })

            withTimeout(10_000) { TalkService.running.first { !it } }
            withTimeout(5_000) { while (aarThreads().isNotEmpty()) delay(100) }
            assertEquals(emptyList<String>(), aarThreads())
            assertFalse("the engine is released", container.engine.reserved)
        } finally {
            // The app's history keeps every ended talk: take this test's out again.
            startedAt?.let { at ->
                val saved = withTimeoutOrNull(5_000) {
                    container.talkHistory.summaries.first { list -> list.any { it.startedAt == at } }
                }
                saved?.filter { it.startedAt == at }?.forEach { container.talkHistory.delete(it.id) }
            }
            host.close()
            host.dismiss()
            activity.close()
        }
    }
}
