package dev.aether.chatapp.core.duplex

import kotlin.math.sqrt

/**
 * When the user's voice starts, on the talk's audio clock: the microphone
 * blocks the engine takes, counted in samples from the talk's start (the
 * clock the model's turns use, 80 ms a frame).
 *
 * The recognizer's first words arrive about a second after the speech
 * begins, so a line stamped on arrival sorts after a reply the model began
 * in that second. An onset is a block at or above [threshold] RMS after
 * [quietMs] of blocks below it; [lineStart] gives a new line the first onset
 * after the previous line's.
 *
 * [block] runs on the engine thread, the rest on the main thread.
 */
class SpeechOnsets(
    private val sampleRate: Int = 16_000,
    private val threshold: Float = 0.01f,
    private val quietMs: Long = 300,
) {
    private val onsets = ArrayDeque<Long>()
    private var samples = 0L
    /** Samples since the last loud block, capped; the talk starts quiet. */
    private val quietCap = sampleRate * quietMs / 1000
    private var quietSamples = quietCap

    /** Milliseconds of microphone audio so far. */
    @get:Synchronized
    val nowMs: Long get() = samples * 1000 / sampleRate

    @Synchronized
    fun block(x: FloatArray) {
        var sum = 0.0
        for (v in x) sum += v * v
        val rms = if (x.isEmpty()) 0.0 else sqrt(sum / x.size)
        if (rms >= threshold) {
            if (quietSamples >= quietCap) {
                onsets.addLast(samples * 1000 / sampleRate)
                if (onsets.size > MAX_ONSETS) onsets.removeFirst()
            }
            quietSamples = 0
        } else {
            quietSamples = minOf(quietCap, quietSamples + x.size)
        }
        samples += x.size
    }

    /** Where a line heard now began: the first onset after [afterMs], else now. */
    @Synchronized
    fun lineStart(afterMs: Long): Long = onsets.firstOrNull { it > afterMs } ?: nowMs

    @Synchronized
    fun reset() {
        onsets.clear()
        samples = 0
        quietSamples = quietCap
    }

    private companion object {
        const val MAX_ONSETS = 64
    }
}
