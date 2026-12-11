package dev.aether.chatapp.core.duplex

import android.media.AudioDeviceInfo
import dev.aether.Duplex

/** Why the engine says a started conversation ended ([Duplex.EndReason]). */
enum class EngineEnd { CLOSED, CONTEXT, STOPPED, MIC_LOST, FAILED }

/** [Duplex.LiveStats], without the AAR's type. */
data class TalkStats(
    val steps: Long = 0,
    val lateSteps: Long = 0,
    val maxStepMs: Double = 0.0,
    val micDropped: Long = 0,
    val audioDropped: Long = 0,
    val underruns: Int = 0,
)

/** The engine's events ([Duplex.Listener]), delivered on the engine thread. */
interface DuplexEvents {
    fun onListening(frame: Int, pStart: Float, pAudioStart: Float, pBc: Float, started: Boolean, backchannel: Boolean) {}
    fun onText(token: Int) {}
    fun onTurnStart(frame: Int, backchannel: Boolean) {}
    fun onTurnEnd(start: Int, end: Int?, backchannel: Boolean, byItself: Boolean, r: Float) {}
    fun onAudio(samples: FloatArray) {}
    fun onInput(samples: FloatArray) {}
    fun onEnded(reason: EngineEnd, error: Throwable?) {}
}

/**
 * Where a talk's audio goes ([Duplex.start]'s `input` / `output`; null leaves it to the system),
 * and the speaker's [android.media.AudioAttributes] usage (voice communication on the phone's speaker).
 */
data class TalkRoute(
    val input: AudioDeviceInfo? = null,
    val output: AudioDeviceInfo? = null,
    val usage: Int = android.media.AudioAttributes.USAGE_MEDIA,
)

/**
 * Where the model's steps run ([Duplex.Device], in order). [AUTO]: the engine
 * picks the GPU where it opens, else the CPU. The ear and the speech stay on
 * the CPU's cores whatever this is.
 */
enum class TalkDevice { AUTO, CPU, GPU, DSP }

/** What a talk is opened with (6.3): context 4096 (about 2.5 minutes of talk), f16 KV, all eight cores. */
data class TalkOptions(
    val context: Int = 4096,
    val kvF16: Boolean = true,
    val cores: String = "0-7",
    val backchannels: Boolean = true,
    val device: TalkDevice = TalkDevice.AUTO,
)

/**
 * What `DuplexHost` needs of one `dev.aether.Duplex`: [AarDuplex] wraps
 * the real one, the JVM tests a fake. One conversation: it starts once.
 */
interface DuplexConversation {
    var events: DuplexEvents?

    /** The file path: 16 kHz mono samples, then [finish]. Not mixed with [start]. */
    fun push(samples: FloatArray)
    fun finish()
    fun frame(): Int
    fun done(): Boolean
    fun detokenize(tokens: IntArray): String

    /** The live path: microphone, engine and speaker threads. Throws if there is no 16 kHz input or 24 kHz output. */
    fun start(route: TalkRoute)

    /** Joins the engine thread; never from [events]. Rethrows a thread's failure. */
    fun stop()
    fun close()

    val positions: Int
    val contextLength: Int
    val stats: TalkStats

    /** Where the LM's steps run, as the engine chose it: "CPU", "GPU" or "DSP". */
    val device: String get() = "CPU"
}

/** Opens a conversation on the four files; seconds and about 1.35 GB. */
fun interface DuplexOpener {
    fun open(paths: DuplexPaths, options: TalkOptions): DuplexConversation
}

/** The AAR's [Duplex] as a [DuplexConversation]. */
class AarDuplex(private val duplex: Duplex) : DuplexConversation {
    override var events: DuplexEvents? = null
        set(value) {
            field = value
            duplex.listener = value?.let(::Bridge)
        }

    override fun push(samples: FloatArray) = duplex.push(samples)
    override fun finish() = duplex.finish()
    override fun frame(): Int = duplex.frame()
    override fun done(): Boolean = duplex.done()
    override fun detokenize(tokens: IntArray): String = duplex.detokenize(tokens)
    override fun start(route: TalkRoute) = duplex.start(route.input, route.output, route.usage)
    override fun stop() = duplex.stop()
    override fun close() = duplex.close()
    override val positions: Int get() = duplex.positions
    override val contextLength: Int get() = duplex.contextLength
    override val device: String get() = duplex.device.name
    override val stats: TalkStats
        get() = duplex.liveStats.let {
            TalkStats(it.steps, it.lateSteps, it.maxStepMs, it.micDropped, it.audioDropped, it.underruns)
        }

    private class Bridge(private val e: DuplexEvents) : Duplex.Listener {
        override fun onListening(frame: Int, pStart: Float, pAudioStart: Float, pBc: Float, started: Boolean, backchannel: Boolean) =
            e.onListening(frame, pStart, pAudioStart, pBc, started, backchannel)

        override fun onText(token: Int) = e.onText(token)
        override fun onTurnStart(frame: Int, backchannel: Boolean) = e.onTurnStart(frame, backchannel)
        override fun onTurnEnd(start: Int, end: Int?, backchannel: Boolean, byItself: Boolean, r: Float) =
            e.onTurnEnd(start, end, backchannel, byItself, r)

        override fun onAudio(samples: FloatArray) = e.onAudio(samples)
        override fun onInput(samples: FloatArray) = e.onInput(samples)
        override fun onEnded(reason: Duplex.EndReason, error: Throwable?) = e.onEnded(
            when (reason) {
                Duplex.EndReason.CLOSED -> EngineEnd.CLOSED
                Duplex.EndReason.CONTEXT -> EngineEnd.CONTEXT
                Duplex.EndReason.STOPPED -> EngineEnd.STOPPED
                Duplex.EndReason.MIC_LOST -> EngineEnd.MIC_LOST
                Duplex.EndReason.FAILED -> EngineEnd.FAILED
            },
            error,
        )
    }

    companion object {
        /** The real opener: [Duplex.open] with the talk's options; [dspDir] is where the DSP's library is written. */
        fun opener(dspDir: String? = null) = DuplexOpener { paths, o ->
            AarDuplex(
                Duplex.open(
                    model = paths.model.path,
                    mmproj = paths.mmproj.path,
                    sidecar = paths.sidecar.path,
                    cores = o.cores,
                    context = o.context,
                    kvCache = if (o.kvF16) Duplex.KvCache.F16 else Duplex.KvCache.F32,
                    backchannels = o.backchannels,
                    device = Duplex.Device.entries[o.device.ordinal],
                    dspDir = dspDir,
                ),
            )
        }
    }
}
