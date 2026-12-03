package dev.aether.chatapp.core.duplex

import dev.aether.chatapp.core.engine.EngineReservation
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DuplexHost's wiring over a fake conversation: event sequences of the
 * shapes the engine emits (its own tests fix those shapes), the end
 * reasons, the state machine and the engine reservation. The model's
 * choices are the engine's to test, not these.
 */
class DuplexHostTest {
    private class FakeEngine : EngineReservation {
        var reserved = false
        val calls = mutableListOf<String>()

        override suspend fun reserve(owner: String) {
            calls += "reserve:$owner"
            reserved = true
        }

        override suspend fun release() {
            calls += "release"
            reserved = false
        }
    }

    /** Stands in for dev.aether.Duplex; the test plays the engine thread through [events]. */
    private class FakeConversation : DuplexConversation {
        override var events: DuplexEvents? = null
        var startError: Throwable? = null
        var started = false
        var stopped = false
        var closed = false
        var endedSent = false
        val pushed = mutableListOf<Int>()
        var finished = false
        var frames = 0
        var isDone = false
        var detokenizeError: Throwable? = null

        override fun push(samples: FloatArray) {
            pushed += samples.size
            frames += samples.size / 1280
        }

        override fun finish() {
            finished = true
        }

        override fun frame(): Int = frames
        override fun done(): Boolean = isDone

        override fun detokenize(tokens: IntArray): String {
            detokenizeError?.let { throw it }
            return tokens.joinToString(" ") { "t$it" }
        }

        override fun start(route: TalkRoute) {
            startError?.let { throw it }
            started = true
        }

        /** The engine's loop ends with onEnded(STOPPED) when stopped while running. */
        override fun stop() {
            stopped = true
            if (started && !endedSent) {
                endedSent = true
                events?.onEnded(EngineEnd.STOPPED, null)
            }
        }

        override fun close() {
            stop()
            closed = true
        }

        override val positions: Int get() = 40 + frames * 2
        override val contextLength: Int = 4096
        override val stats: TalkStats get() = TalkStats(steps = frames.toLong(), lateSteps = 1)

        fun end(reason: EngineEnd, error: Throwable? = null) {
            endedSent = true
            events!!.onEnded(reason, error)
        }
    }

    private val tested = DuplexSet(
        File("/d"),
        DuplexRole.entries.associateWith { FileState.Tested(File("/d/${it.fileName}")) },
    )

    private class Rig(
        val engine: FakeEngine = FakeEngine(),
        val conversation: FakeConversation = FakeConversation(),
        var set: DuplexSet,
        var memory: Long = 6L shl 30,
        var openError: Throwable? = null,
        var now: Long = 1_000,
    ) {
        val opened = mutableListOf<Pair<DuplexPaths, TalkOptions>>()
        val logs = mutableListOf<String>()
        val host = DuplexHost(
            engine = engine,
            files = { set },
            opener = { p, o ->
                opened += p to o
                openError?.let { throw it }
                conversation
            },
            availableMemory = { memory },
            io = Dispatchers.Unconfined,
            clock = { now },
            log = { m, _ -> logs += m },
        )
        val events: DuplexEvents get() = conversation.events!!
    }

    private fun rig() = Rig(set = tested)

    private fun talking(r: Rig = rig()): Rig = runBlocking {
        assertTrue(r.host.open().isSuccess)
        assertTrue(r.host.start().isSuccess)
        r
    }

    // ------------------------------------------------------------ the state machine

    @Test
    fun openReservesTheEngineAndOpensWithTheTalkOptions() = runBlocking {
        val r = rig()
        r.host.open()
        assertEquals(listOf("reserve:Talk"), r.engine.calls)
        assertTrue(r.engine.reserved)
        val (paths, options) = r.opened.single()
        assertEquals(File("/d/model.gguf"), paths.model)
        assertEquals(File("/d/mmproj.gguf"), paths.mmproj)
        assertEquals(File("/d/duplex.json"), paths.sidecar)
        // 6.3's defaults: 4096 positions, f16 KV, all eight cores, murmurs on.
        assertEquals(TalkOptions(context = 4096, kvF16 = true, cores = "0-7", backchannels = true), options)
        assertEquals(TalkState.Ready(0, filesTested = true), r.host.state.value)
        // A second open reuses the open conversation.
        r.host.open()
        assertEquals(1, r.opened.size)
    }

    @Test
    fun missingFilesShowTheSetupAndReserveNothing() = runBlocking {
        val r = Rig(set = DuplexSet(File("/d"), DuplexRole.entries.associateWith { FileState.Missing }))
        assertTrue(r.host.open().isFailure)
        assertTrue(r.host.state.value is TalkState.NoFiles)
        assertTrue(r.engine.calls.isEmpty())
        assertTrue(r.opened.isEmpty())
    }

    @Test
    fun tooLittleMemoryRefusesAfterTheTextModelIsUnloaded() = runBlocking {
        val r = rig().apply { memory = 1L shl 30 }
        assertTrue(r.host.open().isFailure)
        // Reserved first (that unloads the text model), measured, released.
        assertEquals(listOf("reserve:Talk", "release"), r.engine.calls)
        assertTrue((r.host.state.value as TalkState.Failed).message.contains("2 GB"))
        assertTrue(r.opened.isEmpty())
    }

    @Test
    fun aFailedOpenReleasesTheEngine() = runBlocking {
        val r = rig().apply { openError = IllegalStateException("bad sidecar") }
        assertTrue(r.host.open().isFailure)
        assertFalse(r.engine.reserved)
        assertTrue((r.host.state.value as TalkState.Failed).message.contains("bad sidecar"))
    }

    @Test
    fun aFailedStartClosesAndReleases() = runBlocking {
        val r = rig()
        r.conversation.startError = IllegalStateException("AudioRecord: no 16 kHz VOICE_COMMUNICATION input")
        r.host.open()
        assertTrue(r.host.start().isFailure)
        assertTrue(r.conversation.closed)
        assertFalse(r.engine.reserved)
        assertTrue((r.host.state.value as TalkState.Failed).message.contains("AudioRecord"))
    }

    @Test
    fun startNeedsAnOpenTalk() = runBlocking {
        assertTrue(rig().host.start().isFailure)
    }

    @Test
    fun startedTalksAreTalking() {
        val r = talking()
        assertEquals(TalkState.Talking(1_000), r.host.state.value)
        assertTrue(r.conversation.started)
        assertTrue(r.engine.reserved)
    }

    // ------------------------------------------------------------ end reasons

    private fun endedBy(reason: EngineEnd, error: Throwable? = null): Pair<Rig, TalkState.Ended> {
        val r = talking()
        r.conversation.end(reason, error)
        return r to r.host.state.value as TalkState.Ended
    }

    @Test
    fun everyEngineEndReasonReachesEnded() {
        val expected = mapOf(
            EngineEnd.CLOSED to TalkEnd.CLOSED,
            EngineEnd.CONTEXT to TalkEnd.CONTEXT,
            EngineEnd.STOPPED to TalkEnd.STOPPED,
            EngineEnd.MIC_LOST to TalkEnd.MIC_LOST,
            EngineEnd.FAILED to TalkEnd.FAILED,
        )
        for ((engineEnd, talkEnd) in expected) {
            val error = if (engineEnd == EngineEnd.MIC_LOST || engineEnd == EngineEnd.FAILED) IllegalStateException("AudioRecord.read failed: -6") else null
            val (r, ended) = endedBy(engineEnd, error)
            assertEquals(engineEnd.name, talkEnd, ended.reason)
            assertEquals(engineEnd.name, error?.message, ended.error)
            // The close ran off the engine thread's call (here: after it), and the engine is free.
            assertTrue(engineEnd.name, r.conversation.closed)
            assertFalse(engineEnd.name, r.engine.reserved)
        }
    }

    @Test
    fun theUsersStopIsStopped() = runBlocking {
        val r = talking()
        r.host.stop()
        assertEquals(TalkEnd.STOPPED, (r.host.state.value as TalkState.Ended).reason)
        assertTrue(r.conversation.stopped)
        assertTrue(r.conversation.closed)
        assertFalse(r.engine.reserved)
    }

    @Test
    fun theAppsOwnReasonWinsOverTheEnginesStopped() = runBlocking {
        val r = talking()
        r.host.stop(TalkEnd.HEADPHONES_REMOVED)
        assertEquals(TalkEnd.HEADPHONES_REMOVED, (r.host.state.value as TalkState.Ended).reason)
        // The next talk starts clean: its engine STOPPED is the user's again.
        val r2 = talking()
        r2.host.stop()
        assertEquals(TalkEnd.STOPPED, (r2.host.state.value as TalkState.Ended).reason)
    }

    @Test
    fun aTalkEndsOnceAndAStopAfterTheEndKeepsItsReason() = runBlocking {
        val (r, _) = endedBy(EngineEnd.CONTEXT)
        r.host.stop()
        r.conversation.events?.onEnded(EngineEnd.STOPPED, null)
        assertEquals(TalkEnd.CONTEXT, (r.host.state.value as TalkState.Ended).reason)
    }

    @Test
    fun closingAReadyTalkGoesIdle() = runBlocking {
        val r = rig()
        r.host.open()
        r.host.close()
        assertEquals(TalkState.Idle, r.host.state.value)
        assertTrue(r.conversation.closed)
        assertFalse(r.engine.reserved)
    }

    @Test
    fun dismissClearsTheEndCard() = runBlocking {
        val (r, _) = endedBy(EngineEnd.CLOSED)
        r.host.dismiss()
        assertEquals(TalkState.Idle, r.host.state.value)
    }

    // ------------------------------------------------------------ events into turns

    @Test
    fun aReplyWithText() {
        val r = talking()
        r.events.onTurnStart(58, false)
        r.events.onAudio(FloatArray(1920))
        r.events.onText(11)
        r.events.onText(12)
        r.events.onAudio(FloatArray(1920))
        r.events.onTurnEnd(58, 118, false, true, 0.9f)
        val turn = r.host.live.value.turns.single()
        assertEquals(TalkTurn(0, 58, 118, backchannel = false, byItself = true, text = "t11 t12", open = false, audioSamples = 3840), turn)
        assertEquals(4.64, turn.startSeconds, 1e-9)
        assertEquals(9.44, turn.endSeconds!!, 1e-9)
        assertEquals(2, turn.speechFrames)
    }

    @Test
    fun aMurmurHasNoText() {
        val r = talking()
        r.events.onTurnStart(30, true)
        repeat(3) { r.events.onAudio(FloatArray(1920)) }
        r.events.onTurnEnd(30, 33, true, true, Float.NaN)
        val turn = r.host.live.value.turns.single()
        assertTrue(turn.backchannel)
        assertEquals("", turn.text)
        assertEquals(3, turn.speechFrames)
        assertFalse(turn.open)
    }

    @Test
    fun aTurnStillOpenAtTheEndIsClosedWithItsText() {
        val r = talking()
        r.events.onTurnStart(40, false)
        r.events.onText(5)
        // A failure before the engine delivered its tail: nothing closed the turn.
        r.conversation.end(EngineEnd.FAILED, IllegalStateException("boom"))
        val ended = r.host.state.value as TalkState.Ended
        val turn = ended.result.turns.single()
        assertEquals(TalkTurn(0, 40, null, false, false, "t5", open = false), turn)
        assertEquals(listOf(turn), r.host.live.value.turns)
    }

    @Test
    fun theOpenTurnShowsItsCaptionWhileSpoken() {
        val r = talking()
        r.events.onTurnStart(10, false)
        r.events.onText(1)
        val open = r.host.live.value.turns.single()
        assertTrue(open.open)
        assertEquals("t1", open.text)
    }

    /** bc-overlap: a murmur closes in the step an answer opens, in either order. */
    @Test
    fun aMurmurClosingAsAReplyOpens() {
        for (endFirst in listOf(true, false)) {
            val r = talking()
            r.events.onTurnStart(20, true)
            r.events.onAudio(FloatArray(1920)) // the overlay's last row: still the murmur's
            if (endFirst) {
                r.events.onTurnEnd(20, 25, true, true, Float.NaN)
                r.events.onTurnStart(25, false)
            } else {
                r.events.onTurnStart(25, false)
                r.events.onTurnEnd(20, 25, true, true, Float.NaN)
            }
            r.events.onText(7)
            r.events.onTurnEnd(25, 40, false, true, 0.8f)
            val turns = r.host.live.value.turns
            assertEquals("endFirst=$endFirst", 2, turns.size)
            assertEquals(TalkTurn(0, 20, 25, true, true, "", open = false, audioSamples = 1920), turns[0])
            assertEquals(TalkTurn(1, 25, 40, false, true, "t7", open = false), turns[1])
        }
    }

    @Test
    fun textWhileAMurmurAndAReplyAreOpenGoesToTheReply() {
        val r = talking()
        r.events.onTurnStart(25, false)
        r.events.onTurnStart(26, true)
        r.events.onText(3)
        r.events.onTurnEnd(26, 28, true, true, Float.NaN)
        r.events.onTurnEnd(25, null, false, false, Float.NaN)
        val reply = r.host.live.value.turns.first { !it.backchannel }
        assertEquals("t3", reply.text)
        assertNull(reply.endFrame)
    }

    @Test
    fun aThrowingListenerNeverReachesTheEngine() {
        val r = talking()
        r.conversation.detokenizeError = IllegalStateException("the conversation is closed")
        r.events.onTurnStart(5, false)
        r.events.onText(1) // would throw into the engine thread
        assertTrue(r.logs.single().contains("the conversation is closed"))
    }

    @Test
    fun levelsAndRoomLeftFollowTheBlocks() {
        val r = talking()
        r.events.onInput(FloatArray(1280) { 0.5f })
        r.events.onAudio(FloatArray(1920) { -0.25f })
        val live = r.host.live.value
        assertEquals(0.5f, live.micLevel, 1e-6f)
        assertEquals(0.25f, live.outLevel, 1e-6f)
        assertEquals(4096, live.contextLength)
        assertEquals(40, live.positions)
        assertEquals(1L, live.stats.lateSteps)
    }

    @Test
    fun aRecordingGetsTheTalksAudio() = runBlocking {
        val r = rig()
        r.host.open()
        val recorder = TalkRecorder(4096)
        r.host.start(recorder = recorder)
        r.events.onInput(FloatArray(1280) { 0.1f })
        r.events.onTurnStart(3, false)
        r.events.onAudio(FloatArray(1920) { 0.2f })
        r.events.onTurnEnd(3, 4, false, true, 0.9f)
        r.conversation.end(EngineEnd.CLOSED)
        val ended = r.host.state.value as TalkState.Ended
        assertTrue(ended.result.recording === recorder)
        assertEquals(1920, recorder.micAt24k().size)
        assertEquals(4 * 1920, recorder.modelChannel().size)
    }

    @Test
    fun aTalkIsGuardedUnlessTheCallerSaysOtherwise() = runBlocking {
        val r = rig()
        r.host.open()
        r.host.start(guarded = false)
        assertEquals(TalkState.Talking(1_000, guarded = false), r.host.state.value)
    }

    // ------------------------------------------------------------ the file path

    @Test
    fun aClipRunsThroughPushAndFinish() = runBlocking {
        val r = rig()
        r.host.open(TalkOptions(context = 8192))
        r.conversation.events // set by runClip
        val samples = FloatArray(1280 * 3 + 100)
        val result = r.host.runClip(samples).getOrThrow()
        assertEquals(listOf(1280, 1280, 1280, 100), r.conversation.pushed)
        assertTrue(r.conversation.finished)
        assertEquals(3, result.frames)
        assertEquals(TalkEnd.AUDIO_ENDED, (r.host.state.value as TalkState.Ended).reason)
        assertTrue(r.conversation.closed)
        assertFalse(r.engine.reserved)
        assertEquals(8192, r.opened.single().second.context)
    }
}
