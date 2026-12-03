package dev.aether.chatapp.core.duplex

/**
 * The engine's average step time, measured from the app: the AAR reports only
 * the slowest step. On the engine thread, `onInput` comes just before the
 * engine runs the block it hands over, and the step's events (its listening
 * reading, speech and text) arrive as the step computes them. So the time from
 * the end of `onInput` to the last event before the next `onInput` is the
 * step's work, without the wait for the microphone's next block. The first
 * block completes no step and has no events, so it does not count.
 *
 * Engine thread only. [now] is in nanoseconds.
 */
class StepTimer(private val now: () -> Long = System::nanoTime) {
    private var inBlock = false
    private var hadEvent = false
    private var blockStart = 0L
    private var lastEvent = 0L
    private var sumNs = 0L
    private var recentNs = 0L
    private var recent = 0

    /** Steps measured. */
    var count = 0
        private set

    /** The talk's average so far, in ms (0 before the first step). */
    val averageMs: Double get() = if (count == 0) 0.0 else sumNs / count / 1e6

    /** The average over the last [RECENT] steps (about 2 s), in ms. */
    var recentMs = 0.0
        private set

    /** At the start of `onInput`: the block before it is done. */
    fun blockDone() {
        if (inBlock && hadEvent) {
            val ns = lastEvent - blockStart
            sumNs += ns
            count++
            recentNs += ns
            if (++recent == RECENT) {
                recentMs = recentNs / RECENT / 1e6
                recentNs = 0
                recent = 0
            }
        }
        inBlock = false
    }

    /** At the end of `onInput`: the engine runs this block now. */
    fun blockStarts() {
        blockStart = now()
        inBlock = true
        hadEvent = false
    }

    /** Any event of a step. */
    fun event() {
        if (inBlock) {
            lastEvent = now()
            hadEvent = true
        }
    }

    companion object {
        const val RECENT = 25
    }
}
