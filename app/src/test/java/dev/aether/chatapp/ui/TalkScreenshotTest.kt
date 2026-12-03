package dev.aether.chatapp.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import dev.aether.chatapp.core.data.TalkSummary
import dev.aether.chatapp.core.data.TalkTurnEntity
import dev.aether.chatapp.core.duplex.DuplexRole
import dev.aether.chatapp.core.duplex.DuplexSet
import dev.aether.chatapp.core.duplex.FileState
import dev.aether.chatapp.core.duplex.HeardLine
import dev.aether.chatapp.core.duplex.Headset
import dev.aether.chatapp.core.duplex.HeadsetKind
import dev.aether.chatapp.core.duplex.LiveTalk
import dev.aether.chatapp.core.duplex.RouteState
import dev.aether.chatapp.core.duplex.TalkEnd
import dev.aether.chatapp.core.duplex.TalkResult
import dev.aether.chatapp.core.duplex.TalkState
import dev.aether.chatapp.core.duplex.TalkStats
import dev.aether.chatapp.core.duplex.TalkTurn
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Talk screen in each state (aether-chat-duplex.md T4), light and dark,
 * into app/build/screenshots/talk-*.png; plus the checks that matter on
 * them (Start is disabled without headphones, the end card's words):
 *
 *     ./gradlew :app:testDebugUnitTest --tests '*TalkScreenshotTest*'
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h860dp-xhdpi")
class TalkScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val out = File("build/screenshots").apply { mkdirs() }

    private fun capture(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Renders [states] one after another under one setContent (light and dark each). */
    private fun <T> shootAll(name: (T) -> String, states: List<T>, content: @Composable (T) -> Unit) {
        val dark = mutableStateOf(false)
        val current = mutableStateOf(states.first())
        compose.setContent { AetherChatTheme(dark = dark.value) { content(current.value) } }
        for (s in states) {
            current.value = s
            for (d in listOf(false, true)) {
                dark.value = d
                capture("${name(s)}-${if (d) "dark" else "light"}")
            }
        }
        dark.value = false
        compose.waitForIdle()
    }

    private fun shoot(name: String, state: TalkUiState) = shootAll({ name }, listOf(state)) { TalkContent(it, TalkActions()) }

    private val tested = DuplexSet(File("/d"), DuplexRole.entries.associateWith { FileState.Tested(File("/d/${it.fileName}")) })
    private val wired = RouteState.Ready(Headset(HeadsetKind.WIRED, "USB-C to 3.5mm", 5, 6))
    private val ready = TalkUiState(files = tested, licenseAcceptedAt = 1, route = wired, now = 60_000)

    private val answer = TalkTurn(1, 58, 118, false, true, "The capital of Australia is Canberra. Anything else you'd like to know?", open = false, audioSamples = 60 * 1920L)
    private val murmur = TalkTurn(0, 20, 23, true, true, "", open = false, audioSamples = 3 * 1920L)

    private fun talking(turns: List<TalkTurn>, mic: Float = 0.08f, out: Float = 0f) = ready.copy(
        talk = TalkState.Talking(startedAtMs = 0),
        live = LiveTalk(
            turns = turns, micLevel = mic, outLevel = out, positions = 1150, contextLength = 4096,
            stats = TalkStats(steps = 450, lateSteps = 3, maxStepMs = 131.0), textTokens = 40, stepMs = 52.4, recentStepMs = 58.1,
        ),
        now = 42_000,
    )

    private fun result(turns: List<TalkTurn>) = TalkResult(turns, 1900, 3840, 4096, TalkStats(steps = 1900, lateSteps = 12), 0, 154_000, true)

    @Test
    fun theMetricsLine() {
        val m = talkMetrics(TalkStats(steps = 500, lateSteps = 10, maxStepMs = 120.0), 40, listOf(answer), 1150, 4096, 40_000)
        org.junit.Assert.assertEquals(12.5, m.stepsPerSecond, 1e-9)
        org.junit.Assert.assertEquals(2.0, m.latePercent, 1e-9)
        // 60 frames of speech are 4.8 s: 40 tokens over them.
        org.junit.Assert.assertEquals(40 / 4.8, m.textTokensPerSecond!!, 1e-9)
    }

    @Test
    fun license() {
        shoot("talk-license", TalkUiState())
        compose.onNodeWithText("Continue").assertIsNotEnabled()
    }

    @Test
    fun setup() = shoot(
        "talk-setup",
        TalkUiState(
            licenseAcceptedAt = 1,
            files = DuplexSet(
                File("/d"),
                mapOf(
                    DuplexRole.MODEL to FileState.Other(File("/d/model.gguf"), "This language model is Q4_K_M: on the phone Q4_K_M runs at about half real time (the tested build is Q4_0), so a talk will stutter and fall behind."),
                    DuplexRole.MMPROJ to FileState.Tested(File("/d/mmproj.gguf")),
                    DuplexRole.SIDECAR to FileState.Missing,
                    DuplexRole.EARHEAD to FileState.Bad(File("/d/earhead.safetensors"), "This file is the sidecar, not the ear head."),
                ),
            ),
            importing = ImportProgress("duplex.json", 12_000, 25_943, 2, 4),
            importNotes = listOf("LFM3-Duplex-2B-Q4_K_M.gguf: language model. This language model is Q4_K_M…", "mmproj-LFM3-Duplex-Q8_0.gguf: audio mmproj, the tested build."),
        ),
    )

    @Test
    fun readyWithoutHeadphones() {
        shoot("talk-no-headphones", ready.copy(route = RouteState.NoHeadphones))
        compose.onNodeWithText("Start").assertIsNotEnabled()
    }

    @Test
    fun bluetoothOnly() {
        shoot("talk-bluetooth", ready.copy(route = RouteState.Unsupported(Headset(HeadsetKind.BLUETOOTH, "Buds", 4))))
        compose.onNodeWithText("Start").assertIsNotEnabled()
    }

    @Test
    fun readyWithHeadphones() {
        shoot("talk-ready", ready)
        compose.onNodeWithText("Start").assertIsEnabled()
    }

    @Test
    fun opening() = shoot("talk-opening", ready.copy(talk = TalkState.Opening))

    @Test
    fun listening() {
        shoot("talk-listening", talking(emptyList(), mic = 0.12f))
        compose.onNodeWithText("Listening").assertIsDisplayed()
        compose.onNodeWithText("Stop").assertIsEnabled()
    }

    @Test
    fun speaking() {
        val heard = listOf(
            HeardLine(0, 1_200, "What's the capital of Australia?", final = true),
            HeardLine(1, 9_900, "And how many people live", final = false),
        )
        shoot("talk-speaking", talking(listOf(murmur, answer.copy(open = true, text = "The capital of Australia is Canberra."))).copy(heard = heard))
        compose.onNodeWithText("Speaking").assertIsDisplayed()
        compose.onNodeWithText("What's the capital of Australia?").assertIsDisplayed()
    }

    @Test
    fun murmuring() {
        shoot("talk-murmur", talking(listOf(murmur.copy(open = true)), out = 0.05f))
        compose.onNodeWithText("Mm-hm").assertIsDisplayed()
    }

    @Test
    fun warm() {
        shoot("talk-warm", talking(listOf(murmur, answer)).copy(hot = true))
        compose.onNodeWithText("The phone is warm; replies may stutter.").assertIsDisplayed()
    }

    @Test
    fun endedForEachReason() {
        val reasons = TalkEnd.entries.filter { it != TalkEnd.AUDIO_ENDED }
        shootAll({ r -> "talk-ended-${r.name.lowercase()}" }, reasons) { r ->
            TalkContent(
                ready.copy(talk = TalkState.Ended(r, if (r == TalkEnd.FAILED) "AudioRecord.read failed: -6" else null, result(listOf(murmur, answer)))),
                TalkActions(),
            )
        }
        compose.onNodeWithText("Start again").assertIsEnabled()
    }

    @Test
    fun failed() = shoot("talk-failed", ready.copy(talk = TalkState.Failed("A talk needs about 2 GB of free memory; 1480 MB is available. Close other apps and try again.")))

    private val summary = TalkSummary(1, 1_764_700_000_000, 1_764_700_154_000, "CONTEXT", 1900, "/talks/t.wav", 3, 7, answer.text)

    @Test
    fun history() = shoot(
        "talk-history",
        ready.copy(tab = TalkTab.HISTORY, history = listOf(summary, summary.copy(id = 2, endReason = "STOPPED", audioPath = null, answers = 0, murmurs = 2, firstAnswer = null))),
    )

    @Test
    fun historyDetail() = shoot(
        "talk-history-detail",
        ready.copy(
            tab = TalkTab.HISTORY,
            opened = OpenedTalk(
                summary,
                listOf(
                    TalkTurnEntity(1, 1, 0, 20, 23, true, true, "", 3),
                    TalkTurnEntity(2, 1, 1, 58, 118, false, true, answer.text, 60),
                ),
            ),
        ),
    )
}
