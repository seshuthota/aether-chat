package dev.aether.chatapp.core.duplex

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the user said, as Android's recognizer heard it: [atMs] where the voice began, on the talk's audio clock. */
data class HeardLine(val id: Int, val atMs: Long, val text: String, val final: Boolean)

/**
 * Writes down the user's side of a talk: the duplex model only hears audio
 * and never transcribes. The same 16 kHz microphone blocks the engine takes
 * ([DuplexHost.inputTap]) go through a pipe into Android's on-device
 * recognizer (API 33+: `EXTRA_AUDIO_SOURCE`, one segmented session), so the
 * microphone is opened once, by the engine.
 *
 * [feed] runs on the engine thread and never blocks: blocks go into a small
 * queue (dropped when it is full) that a writer thread empties into the pipe.
 * The recognizer's callbacks arrive on the main thread. When a session ends
 * early (an error, the service gives up), it is started again while the talk
 * runs.
 */
class UserTranscriber(private val context: Context) {
    private val _lines = MutableStateFlow<List<HeardLine>>(emptyList())
    val lines: StateFlow<List<HeardLine>> = _lines.asStateFlow()

    /** Why the transcript stopped or never started, for the screen; null while it works. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayBlockingQueue<ByteArray>(QUEUE_BLOCKS)
    private var recognizer: SpeechRecognizer? = null
    private var readEnd: ParcelFileDescriptor? = null

    @Volatile private var out: OutputStream? = null

    @Volatile private var running = false
    private var writer: Thread? = null
    private val onsets = SpeechOnsets(SAMPLE_RATE)
    private var lastLineAtMs = -1L
    private var nextId = 0
    private var openLine: HeardLine? = null
    private var restarts = 0

    /** Blocks dropped because the recognizer fell behind (the queue was full). */
    @Volatile var dropped = 0
        private set

    @MainThread
    fun start() {
        if (running) return
        if (!available(context)) {
            _problem.value = "Android's on-device speech recognition is not available on this phone."
            return
        }
        running = true
        onsets.reset()
        lastLineAtMs = -1L
        _lines.value = emptyList()
        _problem.value = null
        queue.clear()
        writer = Thread({ writeLoop() }, "talk-transcriber").apply { isDaemon = true; start() }
        if (Build.VERSION.SDK_INT >= 33) session()
    }

    /** One microphone block (16 kHz mono f32), from the engine thread. */
    fun feed(samples: FloatArray) {
        if (!running) return
        onsets.block(samples)
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            bytes[2 * i] = (s and 0xff).toByte()
            bytes[2 * i + 1] = (s shr 8 and 0xff).toByte()
        }
        if (!queue.offer(bytes)) dropped++
    }

    /** Ends the session: the pipe's end lets the recognizer give its last segment first. */
    @MainThread
    fun stop() {
        if (!running) return
        running = false
        writer?.interrupt()
        writer = null
        closeOut()
        val r = recognizer
        recognizer = null
        val read = readEnd
        readEnd = null
        // Room for the final segment, then let the service go.
        main.postDelayed({
            runCatching { r?.destroy() }
            runCatching { read?.close() }
            finishOpenLine()
        }, FINAL_GRACE_MS)
    }

    @MainThread
    @RequiresApi(33)
    private fun session() {
        if (!running) return
        val (read, write) = ParcelFileDescriptor.createPipe()
        val r = recognizer ?: SpeechRecognizer.createOnDeviceSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        runCatching { readEnd?.close() }
        readEnd = read
        closeOut()
        out = ParcelFileDescriptor.AutoCloseOutputStream(write)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE)
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        }
        r.startListening(intent)
    }

    private fun writeLoop() {
        while (running) {
            val block = try {
                queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
            } catch (_: InterruptedException) {
                return
            }
            try {
                out?.write(block)
            } catch (_: IOException) {
                // The session closed its end; the restart opens a new pipe.
            }
        }
    }

    private fun closeOut() {
        val o = out
        out = null
        runCatching { o?.close() }
    }

    /** A new line's time: when the voice began in the audio, not when the words arrived. */
    private fun lineAt(): Long = onsets.lineStart(lastLineAtMs).also { lastLineAtMs = it }

    @MainThread
    private fun partial(text: String) {
        if (text.isBlank()) return
        val line = openLine?.copy(text = text) ?: HeardLine(nextId++, lineAt(), text, final = false)
        openLine = line
        _lines.update { list -> list.filter { it.id != line.id } + line }
    }

    @MainThread
    private fun final(text: String) {
        val open = openLine
        openLine = null
        if (text.isBlank()) {
            if (open != null) _lines.update { list -> list.filter { it.id != open.id } }
            return
        }
        val line = (open ?: HeardLine(nextId++, lineAt(), text, final = true)).copy(text = text, final = true)
        _lines.update { list -> list.filter { it.id != line.id } + line }
    }

    private fun finishOpenLine() {
        val open = openLine ?: return
        openLine = null
        _lines.update { list -> list.map { if (it.id == open.id) it.copy(final = true) else it } }
    }

    private fun Bundle.best(): String = getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle) = partial(partialResults.best())

        override fun onSegmentResults(segmentResults: Bundle) = final(segmentResults.best())

        override fun onResults(results: Bundle) {
            final(results.best())
            restart("results")
        }

        override fun onEndOfSegmentedSession() = restart("end of session")

        override fun onError(error: Int) {
            Log.w(TAG, "recognizer error $error (${errorName(error)})")
            finishOpenLine()
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT,
                -> {
                    _problem.value = "Speech recognition stopped: ${errorName(error)}."
                    stop()
                }
                else -> restart(errorName(error))
            }
        }
    }

    @MainThread
    private fun restart(why: String) {
        if (!running) return
        if (++restarts > MAX_RESTARTS) {
            _problem.value = "Speech recognition kept stopping ($why); the rest of this talk is not written down."
            stop()
            return
        }
        Log.i(TAG, "session ended ($why); starting again")
        main.postDelayed({ if (Build.VERSION.SDK_INT >= 33) session() }, RESTART_DELAY_MS)
    }

    companion object {
        private const val TAG = "UserTranscriber"
        private const val SAMPLE_RATE = 16_000
        private const val QUEUE_BLOCKS = 64
        private const val FINAL_GRACE_MS = 2_000L
        private const val RESTART_DELAY_MS = 300L
        private const val MAX_RESTARTS = 30

        fun available(context: Context): Boolean =
            Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

        fun errorName(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network timeout"
            SpeechRecognizer.ERROR_NETWORK -> "network"
            SpeechRecognizer.ERROR_AUDIO -> "audio"
            SpeechRecognizer.ERROR_SERVER -> "server"
            SpeechRecognizer.ERROR_CLIENT -> "client"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "no speech"
            SpeechRecognizer.ERROR_NO_MATCH -> "no match"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "busy"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "no permission"
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "too many requests"
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "service disconnected"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "language not supported"
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "language not downloaded"
            SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> "cannot check support"
            else -> "error $error"
        }
    }
}
