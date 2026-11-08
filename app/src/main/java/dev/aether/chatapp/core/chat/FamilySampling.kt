package dev.aether.chatapp.core.chat

/**
 * The sampling a model family's authors recommend: the model's own
 * `generation_config.json` or model card. The engine's own family defaults
 * cover LFM3 only (every other family gets temperature 1.0 there), so the app
 * sends these values explicitly.
 *
 * [repeatPenalty] is llama.cpp's repetition penalty over the last
 * [repeatLastN] tokens; 1 is off.
 */
data class FamilySampling(
    val temperature: Float,
    val topP: Float,
    val topK: Int,
    val minP: Float = 0f,
    val repeatPenalty: Float = 1f,
    val repeatLastN: Int = 64,
    /** Whether the chat template reasons unless thinking is turned off. */
    val thinksByDefault: Boolean = false,
)

object FamilySamplings {
    /** Qwen2.5-Instruct's generation_config.json. */
    val QWEN2 = FamilySampling(temperature = 0.7f, topP = 0.8f, topK = 20, repeatPenalty = 1.1f)

    /**
     * SmolLM2-Instruct's model card (temperature 0.2, top-p 0.9); its
     * generation_config.json sets nothing. The small checkpoints loop without
     * a penalty, so the app adds the 1.1 the other small families use.
     */
    val SMOLLM2 = FamilySampling(temperature = 0.2f, topP = 0.9f, topK = 0, repeatPenalty = 1.1f)

    /** LFM3's generation_config.json; it reasons by default. */
    val LFM3 = FamilySampling(temperature = 0.1f, topP = 1.0f, topK = 50, repeatPenalty = 1.1f, thinksByDefault = true)

    /** Gemma 4's generation_config.json. */
    val GEMMA4 = FamilySampling(temperature = 1.0f, topP = 0.95f, topK = 64)

    /** Anything else: llama.cpp's defaults. */
    val OTHER = FamilySampling(temperature = 0.7f, topP = 0.9f, topK = 40, minP = 0.05f, repeatPenalty = 1.1f)

    fun of(architecture: String, family: String): FamilySampling = when {
        architecture.equals("lfm3", true) || family.contains("LFM3", true) -> LFM3
        architecture.equals("gemma4", true) || family.contains("Gemma 4", true) -> GEMMA4
        family.contains("SmolLM", true) -> SMOLLM2
        architecture.equals("qwen2", true) -> QWEN2
        else -> OTHER
    }
}

/**
 * Extra reply tokens allowed when the model reasons first: the hidden
 * reasoning counts against max tokens, and 512 is often spent before the
 * answer starts.
 */
const val THINKING_ALLOWANCE = 1024

/** Whether a reply reasons first: thinking on, or left to a family that does by default. */
fun thinkingOn(thinking: Int, family: FamilySampling): Boolean =
    thinking == 1 || (thinking == -1 && family.thinksByDefault)

/** The reply budget: max tokens, plus [THINKING_ALLOWANCE] when the model reasons first. */
fun replyBudget(maxTokens: Int, thinking: Int, family: FamilySampling): Int =
    if (thinkingOn(thinking, family)) maxTokens + THINKING_ALLOWANCE else maxTokens
