package dev.aether.chatapp.core.models.moe

/** Too little free memory to open a mixture-of-experts model. */
class ExpertMemoryException(message: String) : IllegalStateException(message)

/** A mixture-of-experts model without its trained predictor, which the app requires (docs/moe.md). */
class PredictorMissingException(model: String) : IllegalStateException(
    "$model needs its expert predictor. Add it in Models, then try again.",
)

/**
 * The expert cache's size (docs/moe.md decision 3): the largest of 3500,
 * 3000 and 2000 MB that leaves 3.5 GB of the phone's memory free. On a
 * fuller phone it shrinks, down to 1 GB, below which the model is not worth
 * running.
 *
 * What counts is the app's own memory: the cache and the KV cache. The rest
 * of the model is mapped from its file, and Android can drop those pages, so
 * they stay "available" (X0: 3500 MB took 7.4 GB available to 3.9).
 */
object ExpertCache {
    val SIZES_MB = listOf(3500, 3000, 2000)
    private const val KEEP_FREE_MB = 3500L

    /** Kept free when no size leaves [KEEP_FREE_MB]. */
    private const val KEEP_FREE_TIGHT_MB = 2000L

    /** Kept free under a size the user chose. */
    private const val KEEP_FREE_CHOSEN_MB = 1000L
    private const val SMALLEST_MB = 1000L

    /** MiniCPM5's KV cache at F32: 28 layers, 2 heads of 128, keys and values. */
    private const val KV_BYTES_PER_TOKEN = 57_344L

    /** @param chosenMb the model's own setting, or null to decide from [availableBytes]. */
    fun sizeFor(availableBytes: Long, contextTokens: Int, chosenMb: Int?): Int {
        val room = (availableBytes - contextTokens * KV_BYTES_PER_TOKEN) / (1024 * 1024)
        if (chosenMb != null) {
            if (room - chosenMb < KEEP_FREE_CHOSEN_MB) {
                throw ExpertMemoryException(
                    "Not enough free memory for a $chosenMb MB expert cache. Close other apps, or set it to Automatic in the chat settings.",
                )
            }
            return chosenMb
        }
        SIZES_MB.firstOrNull { room - it >= KEEP_FREE_MB }?.let { return it }
        val tight = minOf(SIZES_MB.last().toLong(), (room - KEEP_FREE_TIGHT_MB) / 100 * 100)
        if (tight < SMALLEST_MB) {
            throw ExpertMemoryException("Not enough free memory for this model. Close other apps and try again.")
        }
        return tight.toInt()
    }
}
