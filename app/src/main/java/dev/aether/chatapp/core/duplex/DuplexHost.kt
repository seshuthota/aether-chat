package dev.aether.chatapp.core.duplex

import android.util.Log
import dev.aether.chatapp.core.engine.EngineReservation
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Why a talk ended, as the screen says it (6.6). */
enum class TalkEnd {
    /** The model closed the conversation. */
    CLOSED,

    /** The talk reached its length (the context less its last 256 positions). */
    CONTEXT,

    /** The user stopped it. */
    STOPPED,

    /** The microphone went away. */
    MIC_LOST,

    /** The engine or a thread failed; [TalkState.Ended.error] says how. */
    FAILED,

    /** A clip pushed through the file path ran out ([DuplexHost.runClip]). */
    AUDIO_ENDED,

    /** The headphones were unplugged (T4/T5's route watch stops the talk with this). */
    HEADPHONES_REMOVED,

    /** A call or another app took the audio focus (T5). */
    INTERRUPTED,
}

/** A finished talk: its turns and numbers, for the end card and (T6) the history. */
data class TalkResult(
    val turns: List<TalkTurn>,
    /** The conversation's length in 80 ms frames (the CLI's `frames`). */
    val frames: Int,
    val positions: Int,
    val contextLength: Int,
    val stats: TalkStats,
    val startedAtMs: Long,
    val endedAtMs: Long,
    /** Whether the four files were the tested build (plan 4.1). */
    val filesTested: Boolean,
    /** The talk's audio when recording was on (6.7), written by the history after the talk. */
    val recording: TalkRecorder? = null,
    /** Text tokens the model wrote. */
    val textTokens: Int = 0,
    /** The engine's average step time ([StepTimer]), in ms. */
    val stepMs: Double = 0.0,
    /** Where the LM ran ([DuplexConversation.device]). */
    val device: String = "",
)

sealed interface TalkState {
    /** Nothing open. */
    data object Idle : TalkState

    /** Some of the four files are missing or unusable: Talk shows its setup. */
    data class NoFiles(val set: DuplexSet?) : TalkState

    /** `Duplex.open` is loading the files (seconds; it cannot be cancelled). */
    data object Opening : TalkState

    /** Opened and not started; [loadMs] is how long the open took. */
    data class Ready(val loadMs: Long, val filesTested: Boolean) : TalkState

    /**
     * [guarded]: the headphones and the audio focus are watched (TalkGuard);
     * only a device test without headphones turns it off.
     */
    data class Talking(val startedAtMs: Long, val guarded: Boolean = true) : TalkState

    /** [DuplexHost.stop] is waiting for the engine thread. */
    data object Stopping : TalkState

    data class Ended(val reason: TalkEnd, val error: String?, val result: TalkResult) : TalkState

    data class Failed(val message: String) : TalkState
}

/** What the screen shows during a talk; updated from the engine thread. */
data class LiveTalk(
    val turns: List<TalkTurn> = emptyList(),
    /** RMS of the last microphone block (DE2) and of the last speech block, 0..1. */
    val micLevel: Float = 0f,
    val outLevel: Float = 0f,
    val positions: Int = 0,
    val contextLength: Int = 0,
    val stats: TalkStats = TalkStats(),
    /** Text tokens the model wrote (its captions), for the text rate. */
    val textTokens: Int = 0,
    /** The engine's step time ([StepTimer]): the talk's average and the last 2 s, in ms of the 80 a step has. */
    val stepMs: Double = 0.0,
    val recentStepMs: Double = 0.0,
    /** Where the LM runs ([DuplexConversation.device]): the engine picks the GPU where it opens. */
    val device: String = "",
)

/**
 * The one owner of a `dev.aether.Duplex` (through [DuplexConversation]):
 * its state machine and its events turned into turns (6.3). Lives in
 * `AppContainer`, so a talk outlives the screen and rotation.
 *
 * - [open] reserves the engine (the text session is unloaded first: one
 *   model in memory), checks the memory, and opens the four files off the
 *   main thread.
 * - [start] runs the live loop; `TalkService` watches [state] and holds
 *   the process in the foreground while it is [TalkState.Talking].
 * - The listener never blocks: it updates in-memory turns and posts to
 *   [live] / [state]. When the engine says the talk ended, the stop and
 *   close run on [io], never on the engine thread.
 * - A `Duplex` starts once, so every talk ends with a close and the engine
 *   released; "Start again" opens a new one. Whether to reopen eagerly
 *   after a talk waits for T3's phone measurement of the open time.
 */
class DuplexHost(
    private val engine: EngineReservation,
    private val files: suspend () -> DuplexSet,
    private val opener: DuplexOpener,
    private val availableMemory: () -> Long,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String, Throwable?) -> Unit = { m, e -> Log.w(TAG, m, e) },
) {
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val lock = Mutex()

    private val _state = MutableStateFlow<TalkState>(TalkState.Idle)
    val state: StateFlow<TalkState> = _state.asStateFlow()

    private val _live = MutableStateFlow(LiveTalk())
    val live: StateFlow<LiveTalk> = _live.asStateFlow()

    /**
     * Gets each microphone block too (16 kHz mono, a copy), on the engine thread: the
     * user's transcript (UserTranscriber). It must not block; a throw is logged.
     */
    @Volatile var inputTap: ((FloatArray) -> Unit)? = null

    private var conversation: DuplexConversation? = null
    private var filesTested = false
    private var startedAt = 0L

    /** The app's own reason ([stop]'s), which wins over the engine's STOPPED. */
    @Volatile private var appReason: TalkEnd? = null

    /** Whether this talk's end was handled (the engine's onEnded, or a stop of a file run). */
    @Volatile private var ended = false

    /**
     * Opens a conversation. [paths] skips the file check (the device tests
     * read the engine's test folder); otherwise the files must be complete.
     */
    suspend fun open(options: TalkOptions = TalkOptions(), paths: DuplexPaths? = null): Result<Unit> = lock.withLock {
        if (conversation != null) return@withLock Result.success(Unit)
        _state.value = TalkState.Opening
        val use: DuplexPaths
        if (paths != null) {
            use = paths
            filesTested = false
        } else {
            val set = runCatching { files() }.getOrNull()
            val p = set?.paths
            if (p == null) {
                _state.value = TalkState.NoFiles(set)
                return@withLock Result.failure(IllegalStateException("The LFM3 Duplex files are not all there."))
            }
            use = p
            filesTested = set.tested
        }
        // The text model goes first, then the memory is what a talk can have.
        engine.reserve(OWNER)
        val available = availableMemory()
        if (available < MIN_AVAILABLE_BYTES) {
            engine.release()
            val message = "A talk needs about 2 GB of free memory; ${available / (1024 * 1024)} MB is available. " +
                "Close other apps and try again."
            _state.value = TalkState.Failed(message)
            return@withLock Result.failure(IllegalStateException(message))
        }
        val t0 = clock()
        try {
            conversation = withContext(io) { opener.open(use, options) }
        } catch (e: Throwable) {
            engine.release()
            _state.value = TalkState.Failed("Could not open LFM3 Duplex: ${e.message ?: e.javaClass.simpleName}")
            return@withLock Result.failure(e)
        }
        _state.value = TalkState.Ready(clock() - t0, filesTested)
        Result.success(Unit)
    }

    /**
     * Starts the live talk (microphone, engine, speaker). Needs RECORD_AUDIO
     * and [TalkState.Ready]. [recorder] keeps the audio (off by default);
     * [guarded] lets TalkGuard end the talk when the headphones go.
     */
    suspend fun start(
        route: TalkRoute = TalkRoute(),
        recorder: TalkRecorder? = null,
        guarded: Boolean = true,
    ): Result<Unit> = lock.withLock {
        val c = conversation
        if (c == null || _state.value !is TalkState.Ready) {
            return@withLock Result.failure(IllegalStateException("Open a talk first."))
        }
        val listener = begin(c, recorder)
        _state.value = TalkState.Talking(startedAt, guarded)
        try {
            withContext(io) { c.start(route) }
            Result.success(Unit)
        } catch (e: Throwable) {
            listener.dead = true
            c.events = null
            closeLocked()
            _state.value = TalkState.Failed("Could not start the microphone and speaker: ${e.message ?: e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    /**
     * The file path (an instrumented test, a "read a clip" demo): pushes
     * [samples] (16 kHz mono) in [block]s, finishes, and ends the talk with
     * [TalkEnd.AUDIO_ENDED] (or [TalkEnd.CLOSED] if the model closed it).
     */
    suspend fun runClip(samples: FloatArray, block: Int = 1_280): Result<TalkResult> = lock.withLock {
        val c = conversation
        if (c == null || _state.value !is TalkState.Ready) {
            return@withLock Result.failure(IllegalStateException("Open a talk first."))
        }
        val listener = begin(c)
        _state.value = TalkState.Talking(startedAt)
        try {
            withContext(io) {
                var at = 0
                while (at < samples.size && !c.done()) {
                    val end = minOf(at + block, samples.size)
                    c.push(samples.copyOfRange(at, end))
                    at = end
                }
                c.finish()
            }
            val reason = if (c.done()) TalkEnd.CLOSED else TalkEnd.AUDIO_ENDED
            val result = listener.result(c.frame())
            ended = true
            _state.value = TalkState.Ended(reason, null, result)
            Result.success(result)
        } catch (e: Throwable) {
            val result = listener.result(runCatching { c.frame() }.getOrDefault(0))
            _state.value = TalkState.Ended(TalkEnd.FAILED, e.message ?: e.javaClass.simpleName, result)
            Result.failure(e)
        } finally {
            listener.dead = true
            closeLocked()
        }
    }

    /**
     * Ends a talk ([reason] is what the end card says) and closes the
     * conversation. Off the main thread: it joins the engine thread.
     */
    suspend fun stop(reason: TalkEnd = TalkEnd.STOPPED) = lock.withLock {
        val c = conversation ?: return@withLock
        if (_state.value is TalkState.Talking) {
            appReason = reason
            _state.value = TalkState.Stopping
        }
        withContext(io) {
            try {
                c.stop()
            } catch (e: Throwable) {
                // onEnded carried it already (FAILED / MIC_LOST); log the rest.
                log("stop: ${e.message}", e)
            }
        }
        closeLocked()
        if (_state.value !is TalkState.Ended) _state.value = TalkState.Idle
    }

    /** Closes whatever is open (a talk is stopped first) and releases the engine. */
    suspend fun close() {
        stop(TalkEnd.STOPPED)
        lock.withLock {
            closeLocked()
            if (_state.value !is TalkState.Ended) _state.value = TalkState.Idle
        }
    }

    /** Back to [TalkState.Idle] after the end card (nothing open). */
    suspend fun dismiss() = lock.withLock {
        if (conversation == null && (_state.value is TalkState.Ended || _state.value is TalkState.Failed)) {
            _state.value = TalkState.Idle
        }
    }

    private suspend fun closeLocked() {
        val c = conversation ?: return
        conversation = null
        withContext(io) {
            try {
                c.events = null
                c.close()
            } catch (e: Throwable) {
                log("close: ${e.message}", e)
            }
        }
        engine.release()
    }

    private fun begin(c: DuplexConversation, recorder: TalkRecorder? = null): Listener {
        appReason = null
        ended = false
        startedAt = clock()
        val listener = Listener(c, recorder)
        val device = runCatching { c.device }.getOrDefault("")
        runCatching { Log.i(TAG, "talk opened on the $device") } // not mocked in the JVM tests
        _live.value = LiveTalk(positions = c.positions, contextLength = c.contextLength, device = device)
        c.events = listener
        return listener
    }

    /** The engine thread's side: copies what it needs and posts; never blocks, never throws. */
    private inner class Listener(private val c: DuplexConversation, private val recorder: TalkRecorder?) : DuplexEvents {
        val turns = TurnAssembler(c::detokenize, clock)
        @Volatile var dead = false
        private var blocks = 0
        private var textTokens = 0
        private val timer = StepTimer()

        fun result(frames: Int): TalkResult {
            turns.closeOpen()
            return TalkResult(
                turns = turns.turns(),
                frames = frames,
                positions = c.positions,
                contextLength = c.contextLength,
                stats = runCatching { c.stats }.getOrDefault(TalkStats()),
                startedAtMs = startedAt,
                endedAtMs = clock(),
                filesTested = filesTested,
                recording = recorder,
                textTokens = textTokens,
                stepMs = timer.also { it.blockDone() }.averageMs,
                device = runCatching { c.device }.getOrDefault(""),
            ).also(::logSummary)
        }

        /** One line a talk, for comparing devices from `adb logcat -s DuplexHost`. */
        private fun logSummary(r: TalkResult) {
            val st = r.stats
            val secs = (r.endedAtMs - r.startedAtMs) / 1000.0
            val speaking = r.turns.filter { !it.backchannel }.sumOf { it.audioSamples } / 24_000.0
            val line = "talk summary: device=%s seconds=%.1f frames=%d steps=%d late=%d (%.1f%%) stepAvgMs=%.1f slowestMs=%.1f underruns=%d micDropped=%d audioDropped=%d positions=%d/%d turns=%d speakingSeconds=%.1f textTokens=%d".format(
                r.device, secs, r.frames, st.steps, st.lateSteps, if (st.steps > 0) st.lateSteps * 100.0 / st.steps else 0.0,
                r.stepMs, st.maxStepMs, st.underruns, st.micDropped, st.audioDropped, r.positions, r.contextLength,
                r.turns.count { !it.backchannel }, speaking, r.textTokens,
            )
            runCatching { Log.i(TAG, line) } // not mocked in the JVM tests
        }

        private inline fun guard(what: String, block: () -> Unit) {
            if (dead) return
            try {
                block()
            } catch (e: Throwable) {
                // A throw here would end the talk as FAILED; keep the step going.
                log("listener $what: ${e.message}", e)
            }
        }

        private fun postTurns() {
            val list = turns.turns()
            _live.update { it.copy(turns = list) }
        }

        override fun onListening(frame: Int, pStart: Float, pAudioStart: Float, pBc: Float, started: Boolean, backchannel: Boolean) {
            if (!dead) timer.event()
        }

        override fun onText(token: Int) = guard("text") {
            timer.event()
            turns.onText(token)
            textTokens++
            val list = turns.turns()
            _live.update { it.copy(turns = list, textTokens = textTokens) }
        }

        override fun onTurnStart(frame: Int, backchannel: Boolean) = guard("turn start") {
            timer.event()
            recorder?.turnStart(frame)
            turns.onTurnStart(frame, backchannel)
            postTurns()
        }

        override fun onTurnEnd(start: Int, end: Int?, backchannel: Boolean, byItself: Boolean, r: Float) = guard("turn end") {
            timer.event()
            turns.onTurnEnd(start, end, backchannel, byItself)
            postTurns()
        }

        override fun onAudio(samples: FloatArray) = guard("audio") {
            timer.event()
            recorder?.audio(samples)
            turns.onAudio(samples.size)
            val level = rms(samples)
            _live.update { it.copy(outLevel = level) }
        }

        override fun onInput(samples: FloatArray) = guard("input") {
            timer.blockDone()
            recorder?.input(samples)
            inputTap?.let { tap -> guard("input tap") { tap(samples) } }
            val level = rms(samples)
            // Positions are a cached value; the stats about once a second.
            val stats = if (blocks++ % STATS_EVERY == 0) runCatching { c.stats }.getOrNull() else null
            val positions = c.positions
            _live.update {
                it.copy(micLevel = level, positions = positions, stats = stats ?: it.stats, stepMs = timer.averageMs, recentStepMs = timer.recentMs)
            }
            // Last: the engine runs this block as soon as onInput returns.
            timer.blockStarts()
        }

        override fun onEnded(reason: EngineEnd, error: Throwable?) = guard("ended") {
            if (ended) return@guard
            ended = true
            val result = result(c.frame())
            _live.update { it.copy(turns = result.turns, positions = result.positions, stats = result.stats) }
            val end = when (reason) {
                EngineEnd.CLOSED -> TalkEnd.CLOSED
                EngineEnd.CONTEXT -> TalkEnd.CONTEXT
                EngineEnd.STOPPED -> appReason ?: TalkEnd.STOPPED
                EngineEnd.MIC_LOST -> TalkEnd.MIC_LOST
                EngineEnd.FAILED -> TalkEnd.FAILED
            }
            _state.value = TalkState.Ended(end, error?.let { it.message ?: it.javaClass.simpleName }, result)
            // The engine thread must not stop or close itself: a stop() in
            // progress does it, or this does it from another thread.
            scope.launch { lock.withLock { closeLocked() } }
        }
    }

    companion object {
        const val OWNER = "Talk"
        private const val TAG = "DuplexHost"

        /** 6.2/4.2: about 1.35 GB for a talk; refuse below 2 GB available. */
        const val MIN_AVAILABLE_BYTES = 2L * 1024 * 1024 * 1024

        /** Microphone blocks (80 ms) between stats reads: about a second. */
        private const val STATS_EVERY = 12

        fun rms(samples: FloatArray): Float {
            if (samples.isEmpty()) return 0f
            var sum = 0.0
            for (s in samples) sum += s * s
            return sqrt(sum / samples.size).toFloat().coerceIn(0f, 1f)
        }
    }
}
