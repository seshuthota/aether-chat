package dev.aether.chatapp

import android.app.ActivityManager
import android.os.Debug
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.duplex.AarDuplex
import dev.aether.chatapp.core.duplex.DuplexFiles
import dev.aether.chatapp.core.duplex.DuplexHost
import dev.aether.chatapp.core.duplex.TalkEnd
import dev.aether.chatapp.core.duplex.TalkOptions
import dev.aether.chatapp.core.duplex.TalkState
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * q1.wav through the app's DuplexHost (the file path: push, then finish)
 * gives the engine CLI's turn list for the same files and options
 * (aether-chat-duplex.md T3; the D8 oracle, `q1-cli.json`, made with
 * `-c 8192 -t 8 -ctk f16 -ctv f16`). This checks the app's wiring (the
 * options, the file paths, the events turned into turns), not the model.
 *
 * Also the T3 measurement: how long `Duplex.open` takes and what it costs
 * in memory, printed into `am instrument`'s output.
 */
@RunWith(AndroidJUnit4::class)
class DuplexHostDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val engine = (context.applicationContext as AetherChatApp).container.engine

    private fun availMem(): Long = ActivityManager.MemoryInfo()
        .also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        .availMem

    @Test
    fun q1GivesTheClisTurnList() = runBlocking {
        assumeTrue(DuplexTestFiles.MISSING, DuplexTestFiles.present && DuplexTestFiles.q1.canRead())
        // A visible activity keeps the vendor freezer off this process.
        val activity = ActivityScenario.launch(MainActivity::class.java)
        // Identified and hashed as the app does, with a cache outside filesDir/duplex. The
        // engine's folder also keeps its benchmark builds (Q4_K_M, an F32 mmproj), which the
        // app rightly refuses as two of one role: the test's folder links only the tested four.
        val files = DuplexFiles(
            dir = File(context.cacheDir, "duplex-test"),
            adbDir = { DuplexTestFiles.linkedFolder(File(context.cacheDir, "duplex-test-adb")) },
            licenseAccepted = { true },
        )
        val host = DuplexHost(engine, files = { files.check() }, opener = AarDuplex.opener(), availableMemory = ::availMem)
        try {
            val set = files.check()
            assertTrue("the phone's files are the tested build (plan 4.1): ${set.states}", set.tested)

            val pssBefore = Debug.getPss()
            host.open(TalkOptions(context = 8192)).getOrThrow()
            val ready = host.state.value as TalkState.Ready
            assertTrue("a talk reserves the engine", engine.reserved)
            DuplexTestFiles.report("TalkMeasure: Duplex.open ${ready.loadMs} ms, PSS +${(Debug.getPss() - pssBefore) / 1024} MB")

            val result = host.runClip(DuplexTestFiles.wav(DuplexTestFiles.q1)).getOrThrow()

            assertEquals("the conversation's frames (the CLI's `frames`)", 131, result.frames)
            val answers = result.turns.filter { !it.backchannel }
            assertEquals("answers: ${result.turns}", 1, answers.size)
            val t = answers.single()
            assertEquals("start_s", 4.64, t.startSeconds, 0.005)
            assertEquals("end_s", 9.44, t.endSeconds!!, 0.005)
            assertEquals("speech_frames", 60, t.speechFrames)
            assertEquals("The capital of Australia is Canberra. Anything else you’d like to know?", t.text.trim())

            // The oracle on the phone, when the engine's script left it there.
            if (DuplexTestFiles.q1Cli.canRead()) {
                val want = JSONObject(DuplexTestFiles.q1Cli.readText())
                assertEquals("q1-cli.json frames", want.getInt("frames"), result.frames)
                val rows = want.getJSONArray("turns")
                assertEquals("q1-cli.json turns", rows.length(), answers.size)
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    assertEquals("turn $i start_s", row.getDouble("start_s"), answers[i].startSeconds, 0.005)
                    assertEquals("turn $i speech_frames", row.getInt("speech_frames"), answers[i].speechFrames)
                    assertEquals("turn $i ended_by_itself", row.getBoolean("ended_by_itself"), answers[i].endFrame != null)
                    assertEquals("turn $i text", row.getString("text"), answers[i].text.trim())
                }
            }

            assertEquals(TalkEnd.AUDIO_ENDED, (host.state.value as TalkState.Ended).reason)
            assertFalse("the engine is released after the talk", engine.reserved)
        } finally {
            host.close()
            activity.close()
        }
    }
}
