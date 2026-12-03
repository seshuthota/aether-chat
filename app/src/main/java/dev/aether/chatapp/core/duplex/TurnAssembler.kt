package dev.aether.chatapp.core.duplex

/**
 * A turn of the model's: an answer with its caption, or a murmur
 * ([backchannel], no text). Frames are 80 ms steps from the talk's start.
 * [endFrame] is null when the audio ran out or a text token closed it
 * (the engine's `end`), [open] while it is still being spoken.
 */
data class TalkTurn(
    val index: Int,
    val startFrame: Int,
    val endFrame: Int? = null,
    val backchannel: Boolean = false,
    val byItself: Boolean = false,
    val text: String = "",
    val open: Boolean = true,
    /** 24 kHz samples of speech this turn produced so far. */
    val audioSamples: Long = 0,
) {
    val startSeconds: Double get() = startFrame * FRAME_SECONDS
    val endSeconds: Double? get() = endFrame?.let { it * FRAME_SECONDS }

    /** Its speech in 80 ms frames, as the CLI's `speech_frames` counts them. */
    val speechFrames: Int get() = ((audioSamples + FRAME_SAMPLES - 1) / FRAME_SAMPLES).toInt()

    companion object {
        const val FRAME_SECONDS = 0.08

        /** One 80 ms frame at 24 kHz. */
        const val FRAME_SAMPLES = 1_920L
    }
}

/**
 * Turns the engine's events into [TalkTurn]s (6.3). Called on the engine
 * thread only; every call returns at once (the step's budget is 80 ms).
 *
 * - `onTurnStart` opens a turn. A murmur and an answer can be open at the
 *   same time: a murmur may close in the step an answer opens, in either
 *   order (the `bc-overlap` case), so open turns are found by their start
 *   frame and kind, not by "the last one".
 * - `onText` goes to the open answer (a murmur has no text). Its caption
 *   is the answer's tokens detokenized again, at most once per
 *   [captionEveryMs] ([clock]); `onTurnEnd` takes the final text.
 * - [closeOpen] closes whatever the engine left open (a failure before its
 *   tail was delivered), so a finished talk has no open turn.
 */
class TurnAssembler(
    private val detokenize: (IntArray) -> String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val captionEveryMs: Long = 200,
) {
    private class Open(val index: Int, val start: Int, val backchannel: Boolean) {
        val tokens = ArrayList<Int>()
        var samples = 0L
        var caption = ""
        var captionAt = Long.MIN_VALUE
    }

    private val done = ArrayList<TalkTurn>()
    private val open = ArrayList<Open>()
    private var next = 0

    /** Detokenize calls made for captions (for the throttle's test). */
    var captionCalls = 0
        private set

    fun onTurnStart(frame: Int, backchannel: Boolean) {
        open += Open(next++, frame, backchannel)
    }

    fun onText(token: Int) {
        val turn = open.lastOrNull { !it.backchannel } ?: return
        turn.tokens += token
        val now = clock()
        if (turn.captionAt == Long.MIN_VALUE || now - turn.captionAt >= captionEveryMs) {
            turn.caption = detokenize(turn.tokens.toIntArray())
            turn.captionAt = now
            captionCalls++
        }
    }

    /** Speech goes to the open answer, or else to the open murmur (the engine's test counts it so). */
    fun onAudio(samples: Int) {
        val turn = open.lastOrNull { !it.backchannel } ?: open.lastOrNull() ?: return
        turn.samples += samples
    }

    fun onTurnEnd(start: Int, end: Int?, backchannel: Boolean, byItself: Boolean) {
        val i = open.indexOfFirst { it.start == start && it.backchannel == backchannel }
            .takeIf { it >= 0 }
            // An end for a turn we never saw open: keep it rather than lose it.
            ?: run {
                open += Open(next++, start, backchannel)
                open.size - 1
            }
        val turn = open.removeAt(i)
        done += TalkTurn(
            index = turn.index,
            startFrame = turn.start,
            endFrame = end,
            backchannel = backchannel,
            byItself = byItself,
            text = if (backchannel || turn.tokens.isEmpty()) "" else detokenize(turn.tokens.toIntArray()),
            open = false,
            audioSamples = turn.samples,
        )
    }

    /** Closes every turn still open, with the text it has. */
    fun closeOpen() {
        for (turn in open.toList()) onTurnEnd(turn.start, null, turn.backchannel, byItself = false)
    }

    /** Every turn so far, closed and open, in the order they opened. */
    fun turns(): List<TalkTurn> = (
        done + open.map {
            TalkTurn(it.index, it.start, null, it.backchannel, false, it.caption, open = true, audioSamples = it.samples)
        }
        ).sortedBy { it.index }
}
