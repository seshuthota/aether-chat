package dev.aether.chatapp.core.duplex

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A talk's audio as the CLI writes it (`docs/duplex.md`, 6.7): a 24 kHz
 * stereo 16-bit WAV, the microphone on the left (16 kHz, resampled
 * linearly, as the CLI does) and the model on the right, each turn's audio
 * placed at its start frame (`start × 1920` samples).
 *
 * The engine thread feeds it ([input], [turnStart], [audio]): array writes
 * only, into buffers sized for the talk's length up front so a step never
 * waits for a large copy. [write] runs after the talk, off that thread.
 * Off by default: it is the user's voice.
 */
class TalkRecorder(contextLength: Int) {
    // About 25 positions a second, plus room for the tail.
    private val seconds = contextLength / 25 + 20
    private var mic = ShortArray(seconds * IN_RATE)
    private var micLength = 0
    private var model = ShortArray(seconds * OUT_RATE)
    private var modelLength = 0
    private var cursor = 0

    /** A microphone block (16 kHz), in order. */
    fun input(samples: FloatArray) {
        mic = ensure(mic, micLength + samples.size)
        for (s in samples) mic[micLength++] = pcm(s)
    }

    /** A turn opens: its audio goes from its start frame on. */
    fun turnStart(frame: Int) {
        cursor = frame * FRAME
    }

    /** The model's speech (24 kHz), at the cursor. */
    fun audio(samples: FloatArray) {
        val end = cursor + samples.size
        model = ensure(model, end)
        for ((i, s) in samples.withIndex()) model[cursor + i] = pcm(s)
        cursor = end
        if (end > modelLength) modelLength = end
    }

    /** The microphone at 24 kHz (linear: three output samples per two input). */
    internal fun micAt24k(): ShortArray {
        if (micLength == 0) return ShortArray(0)
        val n = (micLength.toLong() * OUT_RATE / IN_RATE).toInt()
        return ShortArray(n) { i ->
            val pos = i.toDouble() * IN_RATE / OUT_RATE
            val a = pos.toInt().coerceAtMost(micLength - 1)
            val b = (a + 1).coerceAtMost(micLength - 1)
            val t = pos - a
            (mic[a] * (1 - t) + mic[b] * t).toInt().toShort()
        }
    }

    /** The model channel as recorded (for the placement test). */
    internal fun modelChannel(): ShortArray = model.copyOf(modelLength)

    /** Writes the WAV; its length is the longer of the two channels. */
    fun write(file: File) {
        val left = micAt24k()
        val right = model
        val frames = maxOf(left.size, modelLength)
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            val data = frames.toLong() * 4
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt((36 + data).toInt()); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(2)
                putInt(OUT_RATE); putInt(OUT_RATE * 4); putShort(4); putShort(16)
                put("data".toByteArray()); putInt(data.toInt())
            }
            raf.write(header.array())
            val chunk = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until frames) {
                if (chunk.remaining() < 4) {
                    raf.write(chunk.array(), 0, chunk.position())
                    chunk.clear()
                }
                chunk.putShort(if (i < left.size) left[i] else 0)
                chunk.putShort(if (i < modelLength) right[i] else 0)
            }
            raf.write(chunk.array(), 0, chunk.position())
        }
    }

    private fun ensure(a: ShortArray, size: Int): ShortArray =
        if (size <= a.size) a else a.copyOf(maxOf(size, a.size + a.size / 2))

    private fun pcm(s: Float): Short = (s.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

    companion object {
        const val IN_RATE = 16_000
        const val OUT_RATE = 24_000

        /** One 80 ms frame at 24 kHz. */
        const val FRAME = 1_920
    }
}
