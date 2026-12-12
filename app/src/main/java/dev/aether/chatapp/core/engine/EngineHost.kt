package dev.aether.chatapp.core.engine

import android.util.Log
import dev.aether.Aether
import dev.aether.AetherException
import dev.aether.Utf8Stream
import dev.aether.chatapp.core.chat.ChatMessage
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.ChatStats
import dev.aether.chatapp.core.chat.ExpertStats
import dev.aether.chatapp.core.chat.FinishReason
import dev.aether.chatapp.core.chat.formatStats
import dev.aether.chatapp.core.models.LocalModel
import dev.aether.chatapp.core.models.gguf.GgufInfo
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.moe.ExpertCache
import dev.aether.chatapp.core.models.moe.ExpertPaths
import dev.aether.chatapp.core.models.moe.PredictorMissingException
import dev.aether.chatapp.core.models.moe.packReady
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlin.coroutines.CoroutineContext

enum class Backend(val label: String) { CPU("CPU"), GPU("GPU"), DSP("DSP") }

data class LoadOpts(
    val cores: String = "2-7",
    val maxSeq: Int = 4096,
    /** A mixture-of-experts model's cache; null decides from the free memory ([ExpertCache]). */
    val expertCacheMb: Int? = null,
)

/** How a mixture-of-experts model was opened. */
data class ExpertInfo(
    val cacheMb: Int,
    /** Reading from the expert pack; else from the model file, about a fifth slower. */
    val fromPack: Boolean,
    /** There was a pack and the engine refused it: it was deleted and needs building again. */
    val packRefused: Boolean = false,
)

data class EngineInfo(
    val modelName: String,
    val backend: Backend,
    val loadMs: Long,
    val promptOnCpu: Boolean,
    val contextLength: Int,
    /** Whether the model's template renders tools, for [EngineHost.chatTools]. */
    val tools: Boolean = false,
    /** Set for a mixture-of-experts model. */
    val experts: ExpertInfo? = null,
)

data class Loaded(
    val info: EngineInfo,
    val fallbackFrom: Backend? = null,
    val fallbackError: String? = null,
    /** The session was already open. */
    val reused: Boolean = false,
)

sealed interface EngineState {
    data object Idle : EngineState
    data class Loading(val modelName: String, val backend: Backend) : EngineState
    data class Ready(val info: EngineInfo) : EngineState
    data class Generating(val info: EngineInfo) : EngineState
    data class Failed(val message: String, val modelName: String?, val backend: Backend?) : EngineState

    /** Another part of the app holds the engine (a talk, M6): no text model loads until it is released. */
    data class Reserved(val owner: String) : EngineState
}

/** A [EngineHost.load] refused because [owner] holds the engine ([EngineHost.reserve]). */
class EngineReservedException(val owner: String) : IllegalStateException("$owner is using the engine")

/**
 * One model in memory (PLAN.md rule 7): the part of [EngineHost] a talk
 * needs, so `DuplexHost` can be tested without the engine.
 */
interface EngineReservation {
    /** Unloads the text session (a reply in progress is stopped first) and refuses loads until [release]. */
    suspend fun reserve(owner: String)

    /** Lets text models load again. */
    suspend fun release()
}

data class Sampling(
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val maxTokens: Int = 512,
    val seed: Long = 0L,
    val lookup: Int = 0,
    val hideThink: Boolean = true,
    val thinking: Boolean? = null,
    /** -1: as top-p says (the engine's family default with a negative top-p, else off). */
    val topK: Int = -1,
    val minP: Float = 0f,
    val repeatPenalty: Float = 1f,
    val repeatLastN: Int = 64,
)

/**
 * A reply in progress, for live numbers. [tokens] counts the engine's
 * per-token callbacks; times are [System.nanoTime]. [promptDone] of
 * [promptTotal] new prompt tokens are read (the cached ones not counted);
 * both 0 until the engine first reports.
 */
data class LiveReply(
    val startedNs: Long,
    val firstTokenNs: Long?,
    val tokens: Int,
    val lastTokenNs: Long?,
    val promptDone: Int = 0,
    val promptTotal: Int = 0,
) {
    /** The prompt's progress while a long one (more than one engine chunk) is read, else null. */
    val readingPrompt: Float?
        get() = if (firstTokenNs == null && promptTotal > PROMPT_CHUNK && promptDone < promptTotal) {
            promptDone.toFloat() / promptTotal
        } else {
            null
        }

    private companion object {
        /** The engine reads a CPU prompt 256 new tokens at a time. */
        const val PROMPT_CHUNK = 256
    }
}

sealed interface ChatEvent {
    data class Text(val text: String) : ChatEvent
    /** [toolReply]: a [EngineHost.chatTools] reply that called tools, as OpenAI's assistant message. */
    data class Done(val stats: ChatStats, val toolReply: String? = null) : ChatEvent
    data class Failed(val error: Throwable) : ChatEvent
}

/**
 * The only class that touches dev.aether.Aether. Every engine call runs on
 * one dedicated thread: the engine pins the thread that opens a session and
 * must be called from that thread afterwards.
 *
 * One session at a time; [load] closes the current one when the model,
 * backend or options change, and reuses it otherwise (so the KV cache
 * survives between turns).
 */
class EngineHost(
    private val filesDir: File,
    /** The phone's free memory, which sizes a mixture-of-experts model's cache. */
    private val availableMemory: () -> Long = { Long.MAX_VALUE },
) : EngineReservation {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "aether-engine") }
    private val dispatcher: CoroutineContext = thread.asCoroutineDispatcher()

    private val _state = MutableStateFlow<EngineState>(EngineState.Idle)
    val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _live = MutableStateFlow<LiveReply?>(null)

    /** The reply being written, or null between replies. */
    val live: StateFlow<LiveReply?> = _live.asStateFlow()

    private var session: Aether? = null
    private var info: EngineInfo? = null
    private var loadedKey: String? = null
    private val stopFlag = AtomicBoolean(false)

    /** Who holds the engine ([reserve]); read and written on the engine thread. */
    @Volatile private var reservedBy: String? = null

    /** Whether a talk (or another owner) holds the engine; safe from any thread. */
    val reserved: Boolean get() = reservedBy != null

    suspend fun load(model: LocalModel, backend: Backend, opts: LoadOpts = LoadOpts()): Result<Loaded> =
        withContext(dispatcher) {
            reservedBy?.let { return@withContext Result.failure(EngineReservedException(it)) }
            val key = keyOf(model, backend, opts)
            val current = info
            if (session != null && loadedKey == key && current != null) {
                _state.value = EngineState.Ready(current)
                return@withContext Result.success(Loaded(current, reused = true))
            }

            closeLocked()
            _state.value = EngineState.Loading(model.name, backend)
            val started = System.nanoTime()
            try {
                val loaded = openInfo(model, backend, opts, started)
                Result.success(Loaded(loaded))
            } catch (e: Exception) {
                if (backend == Backend.CPU || !cpuMayLoad(e)) {
                    fail(e, model, backend)
                    Result.failure(e)
                } else {
                    // PLAN.md 8: a backend that cannot load this model falls
                    // back to the CPU and the UI says so.
                    try {
                        val loaded = openInfo(model, Backend.CPU, opts, System.nanoTime())
                        Result.success(Loaded(loaded, fallbackFrom = backend, fallbackError = e.message))
                    } catch (cpu: Exception) {
                        fail(cpu, model, backend)
                        Result.failure(cpu)
                    }
                }
            }
        }

    private fun openInfo(model: LocalModel, backend: Backend, opts: LoadOpts, started: Long): EngineInfo {
        // A mixture-of-experts file opened whole would map every expert into
        // memory (MiniCPM5: 9 GB): it has its own way in.
        val moe = runCatching { GgufReader.parse(model.file) }.getOrNull()?.takeIf { it.hasRoutedExperts }
        val experts = moe?.let { openExperts(model, it, opts) }
        if (experts == null) session = when (backend) {
            Backend.CPU -> Aether.open(model.file.path, opts.cores, opts.maxSeq)
            Backend.GPU -> Aether.openGpu(model.file.path, opts.cores, opts.maxSeq)
            Backend.DSP -> Aether.openDsp(model.file.path, filesDir.path, opts.maxSeq)
        }
        val s = session ?: error("engine returned no session")
        val loaded = EngineInfo(
            modelName = model.name,
            // Experts run on the CPU only, whatever the setting says.
            backend = if (experts != null) Backend.CPU else backend,
            loadMs = (System.nanoTime() - started) / 1_000_000,
            promptOnCpu = s.promptOnCpu,
            contextLength = s.contextLength,
            tools = s.hasTools(),
            experts = experts,
        )
        info = loaded
        loadedKey = keyOf(model, backend, opts)
        _state.value = EngineState.Ready(loaded)
        return loaded
    }

    /**
     * What a session was opened with. An expert pack that has come (or gone)
     * since makes it another session: the next turn then reads from the pack.
     */
    private fun keyOf(model: LocalModel, backend: Backend, opts: LoadOpts): String {
        val pack = ExpertPaths(model.file).pack.exists()
        return "${model.file.absolutePath}|$backend|${opts.cores}|${opts.maxSeq}|${opts.expertCacheMb}|$pack"
    }

    /** Opens a mixture-of-experts model: its predictor (required), its pack when there is one. */
    private fun openExperts(model: LocalModel, info: GgufInfo, opts: LoadOpts): ExpertInfo {
        val paths = ExpertPaths(model.file)
        if (!paths.predictor.isFile) throw PredictorMissingException(model.name)
        val cacheMb = ExpertCache.sizeFor(availableMemory(), opts.maxSeq, opts.expertCacheMb)
        fun open(pack: File?) = Aether.openExperts(
            model.file.path,
            opts.cores,
            opts.maxSeq,
            cacheMb,
            expertPack = pack?.path,
            expertPredictor = paths.predictor.path,
        )
        if (!packReady(paths.pack, info)) {
            session = open(null)
            return ExpertInfo(cacheMb, fromPack = false)
        }
        try {
            session = open(paths.pack)
            return ExpertInfo(cacheMb, fromPack = true)
        } catch (e: AetherException) {
            // If the model opens without the pack, the pack was at fault (one
            // of another file, or damaged): it is only a copy, so drop it.
            // Anything else fails the same way again and is shown.
            session = open(null)
            Log.w(TAG, "the expert pack of ${model.name} was refused: ${e.message}")
            paths.pack.delete()
            return ExpertInfo(cacheMb, fromPack = false, packRefused = true)
        }
    }

    private fun fail(e: Exception, model: LocalModel, backend: Backend) {
        closeLocked()
        _state.value = EngineState.Failed(
            message = e.message ?: e.javaClass.simpleName,
            modelName = model.name,
            backend = backend,
        )
    }

    fun chat(messages: List<ChatMessage>, sampling: Sampling = Sampling()): Flow<ChatEvent> =
        reply { s, onPrompt, onText ->
            val engineMessages = messages.map { Aether.Message(it.role.toAether(), it.content) }
            s.chat(engineMessages, sampling.toOptions(), onPrompt, onText) to null
        }

    /**
     * A reply through the engine's tool calling ([EngineInfo.tools]):
     * [messages] and [tools] are OpenAI's arrays. A reply that calls tools
     * ends with [ChatEvent.Done.toolReply] set; its text holds no call markup.
     */
    fun chatTools(messages: String, tools: String, sampling: Sampling = Sampling()): Flow<ChatEvent> =
        reply { s, onPrompt, onText ->
            val r = s.chatJson(messages, tools, sampling.toOptions(), onPrompt, onText)
            r.stats to r.message.takeIf { r.stats.finish == Aether.Finish.TOOL_CALLS }
        }

    /**
     * About how many tokens [tools] add to a prompt: the engine measures only
     * conversations without them. The planner adds this, and a turn that
     * still does not fit comes back as [ContextFullException].
     */
    suspend fun toolsLength(tools: String): Int = withContext(dispatcher) {
        val s = session ?: return@withContext 0
        val user = Aether.Message(Aether.Role.USER, "x")
        val with = s.promptLength(listOf(Aether.Message(Aether.Role.SYSTEM, tools), user))
        (with - s.promptLength(listOf(user))).coerceAtLeast(0)
    }

    private fun reply(
        call: (Aether, Aether.OnPrompt, Aether.OnText) -> Pair<Aether.Stats, String?>,
    ): Flow<ChatEvent> = callbackFlow {
        val out = this
        val open = AtomicBoolean(true)
        val job = launch(dispatcher) {
            val s = session
            if (s == null) {
                out.trySend(ChatEvent.Failed(IllegalStateException("No model loaded")))
                close()
                return@launch
            }
            info?.let { _state.value = EngineState.Generating(it) }
            _live.value = LiveReply(System.nanoTime(), null, 0, null)
            val utf8 = Utf8Stream()
            try {
                val cacheBefore = s.expertCacheStats()
                val (stats, toolReply) = call(
                    s,
                    Aether.OnPrompt { done, total ->
                        _live.value = _live.value?.copy(promptDone = done, promptTotal = total)
                        !stopFlag.get() && open.get()
                    },
                    Aether.OnText { bytes ->
                        // One call per generated token, empty when the think filter holds it back.
                        val now = System.nanoTime()
                        _live.value = _live.value?.let { it.copy(firstTokenNs = it.firstTokenNs ?: now, tokens = it.tokens + 1, lastTokenNs = now) }
                        val text = utf8.feed(bytes)
                        if (text.isNotEmpty()) out.trySend(ChatEvent.Text(text))
                        !stopFlag.get() && open.get()
                    },
                )
                val experts = info?.experts?.let { expertStats(it, cacheBefore, s.expertCacheStats()) }
                val done = stats.toChatStats().copy(experts = experts)
                if (experts != null) Log.i(TAG, "reply: ${formatStats(done)}, cache ${experts.cacheMb} MB, pack ${info?.experts?.fromPack}")
                out.trySend(ChatEvent.Done(done, toolReply))
            } catch (e: AetherException) {
                out.trySend(ChatEvent.Failed(if (e.kind == AetherException.Kind.CONTEXT_FULL) ContextFullException(e) else e))
            } catch (e: Throwable) {
                out.trySend(ChatEvent.Failed(e))
            } finally {
                _live.value = null
                _state.value = info?.let { EngineState.Ready(it) } ?: EngineState.Idle
                close()
            }
        }
        awaitClose {
            // `open` alone ends a generation whose collector went away; the
            // shared stop flag stays for stop(), so a finished turn does not
            // leave it set and cancel the next one.
            open.set(false)
            job.cancel()
        }
    }.buffer(Channel.UNLIMITED)

    /** The tokens [messages] take in the chat template of the open session. */
    suspend fun promptLength(messages: List<ChatMessage>): Int? = withContext(dispatcher) {
        session?.promptLength(messages.map { Aether.Message(it.role.toAether(), it.content) })
    }

    /** The context (maxSeq) of the open session, or null when nothing is loaded. */
    suspend fun contextLength(): Int? = withContext(dispatcher) { session?.contextLength }

    /** Makes the engine's callback return false after the current piece. */
    fun stop() {
        stopFlag.set(true)
    }

    /** Clears a Stop from the previous turn, before a new one starts. */
    fun resetStop() {
        stopFlag.set(false)
    }

    /**
     * Closes the text session. A reserved engine holds none, and stays
     * reserved: the idle timer and onTrimMemory call this, and a talk is
     * foreground work they leave alone (aether-chat-duplex.md 6.3).
     */
    suspend fun unload() = withContext(dispatcher) {
        closeLocked()
        if (reservedBy == null) _state.value = EngineState.Idle
    }

    override suspend fun reserve(owner: String) {
        // A reply holds the engine thread until it returns: stop it first,
        // or the reservation would wait for the whole reply.
        stop()
        withContext(dispatcher) {
            closeLocked()
            reservedBy = owner
            _state.value = EngineState.Reserved(owner)
        }
    }

    override suspend fun release() = withContext(dispatcher) {
        if (reservedBy != null) {
            reservedBy = null
            _state.value = EngineState.Idle
        }
    }

    fun shutdown() {
        thread.execute { session?.close() }
        thread.shutdown()
    }

    private fun closeLocked() {
        session?.close()
        session = null
        info = null
        loadedKey = null
    }

    private companion object {
        const val TAG = "AetherMoe"
    }
}

/** One reply's part of the session's running counts. */
private fun expertStats(info: ExpertInfo, before: Aether.ExpertCacheStats?, after: Aether.ExpertCacheStats?): ExpertStats? {
    if (after == null) return null
    return ExpertStats(
        cacheMb = info.cacheMb,
        hits = after.hits - (before?.hits ?: 0),
        misses = after.misses - (before?.misses ?: 0),
        bytesRead = after.bytesRead - (before?.bytesRead ?: 0),
        waitMs = after.waitMs - (before?.waitMs ?: 0.0),
    )
}

/**
 * Whether a GPU or DSP failure is worth a CPU try: the backend cannot run
 * this model or phone ([AetherException.Kind.UNSUPPORTED]), or the device
 * failed while loading ([AetherException.Kind.BACKEND]). A bad file
 * ([AetherException.Kind.LOAD]) fails on the CPU too, so it is shown as is.
 */
internal fun cpuMayLoad(e: Exception): Boolean = when ((e as? AetherException)?.kind) {
    AetherException.Kind.UNSUPPORTED, AetherException.Kind.BACKEND -> true
    else -> false
}

/** A turn the engine refused because it does not fit the context. */
class ContextFullException(cause: AetherException) : IllegalStateException(
    "This turn does not fit the model's context. Start a new chat, or raise the context length in the chat settings.",
    cause,
)

/** Every setting for one call: nothing stays in the session between turns. */
internal fun Sampling.toOptions(): Aether.ChatOptions = Aether.ChatOptions(
    maxTokens = maxTokens,
    // 0: a new seed each reply, as the engine's older chat did.
    seed = seed.takeIf { it != 0L },
    temperature = temperature,
    topP = topP,
    topK = topK.takeIf { it >= 0 },
    // With lookup the engine drops min-p and the penalty itself (Stats.dropped).
    minP = minP,
    repeatPenalty = repeatPenalty,
    repeatLastN = repeatLastN,
    lookup = lookup,
    thinking = thinking,
    hideThink = hideThink,
)

private fun ChatRole.toAether(): Aether.Role = when (this) {
    ChatRole.SYSTEM -> Aether.Role.SYSTEM
    ChatRole.USER -> Aether.Role.USER
    ChatRole.ASSISTANT -> Aether.Role.ASSISTANT
}

private fun Aether.Stats.toChatStats(): ChatStats = ChatStats(
    prefillTokens = prefillTokens,
    prefillMs = prefillMs,
    decodeTokens = decodeTokens,
    decodeMs = decodeMs,
    reusedTokens = reusedTokens,
    replyTokens = replyTokens,
    finish = when (finish) {
        Aether.Finish.LENGTH -> FinishReason.LENGTH
        Aether.Finish.END_OF_TURN -> FinishReason.END_OF_TURN
        Aether.Finish.STOP -> FinishReason.STOP
        Aether.Finish.CANCELLED -> FinishReason.CANCELLED
        // Only chatJson ends this way, and the app calls chat; the model did end its turn.
        Aether.Finish.TOOL_CALLS -> FinishReason.END_OF_TURN
        // UNKNOWN, or a reason added later: not "cut at limit", which LENGTH alone means.
        else -> FinishReason.END_OF_TURN
    },
)
