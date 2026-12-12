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
    /** The thinking setting a new model starts with: -1 the template's own default, 0 off, 1 on. */
    val firstThinking: Int = -1,
    /** The longest reply a new model starts with. */
    val firstMaxTokens: Int = 512,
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

    /** Gemma 3's generation_config.json. */
    val GEMMA3 = FamilySampling(temperature = 1.0f, topP = 0.95f, topK = 64)

    /** Gemma 4's generation_config.json. */
    val GEMMA4 = FamilySampling(temperature = 1.0f, topP = 0.95f, topK = 64)

    /**
     * Qwen3's model card for thinking mode (temperature 0.6, top-p 0.95,
     * top-k 20) and no repetition penalty; its template thinks by default.
     * Qwen3.5 uses the same card.
     */
    val QWEN3 = FamilySampling(temperature = 0.6f, topP = 0.95f, topK = 20, thinksByDefault = true)

    /** Llama 3.2's model card (temperature 0.6, top-p 0.9, no top-k). */
    val LLAMA3 = FamilySampling(temperature = 0.6f, topP = 0.9f, topK = 0)

    /**
     * MiniCPM5's own `general.sampling.*` keys (temperature 1.0, top-p 0.95,
     * no top-k), written by its authors into the GGUF. Its template reasons
     * unless thinking is turned off, and an open question can keep it
     * reasoning without end: 1536 tokens and then 3072, five minutes on the
     * phone, gave no answer (2026-12-12). So it starts with thinking off; a
     * larger [THINKING_ALLOWANCE] only made the wait longer.
     */
    val MINICPM5 = FamilySampling(
        temperature = 1.0f,
        topP = 0.95f,
        topK = 0,
        thinksByDefault = true,
        firstThinking = 0,
        firstMaxTokens = 1024,
    )

    /** Anything else: llama.cpp's defaults. */
    val OTHER = FamilySampling(temperature = 0.7f, topP = 0.9f, topK = 40, minP = 0.05f, repeatPenalty = 1.1f)

    fun of(architecture: String, family: String): FamilySampling = when {
        architecture.equals("lfm3", true) || family.contains("LFM3", true) -> LFM3
        architecture.equals("gemma4", true) || family.contains("Gemma 4", true) -> GEMMA4
        architecture.equals("gemma3", true) || family.contains("Gemma 3", true) -> GEMMA3
        family.contains("SmolLM", true) -> SMOLLM2
        architecture.equals("qwen2", true) -> QWEN2
        architecture.equals("qwen3", true) || architecture.equals("qwen35", true) -> QWEN3
        architecture.equals("llama", true) -> LLAMA3
        architecture.equals("minicpm5_moe", true) || family.contains("MiniCPM5", true) -> MINICPM5
        else -> OTHER
    }
}

/**
 * Extra reply tokens allowed when the model reasons first: the hidden
 * reasoning counts against max tokens, and 512 is often spent before the
 * answer starts.
 */
const val THINKING_ALLOWANCE = 1024

/**
 * A settings value of [UNLIMITED_MAX_TOKENS] means the reply runs until the
 * model ends it or the context fills. The engine has no unlimited value of its
 * own (max_tokens must be at least one and prompt + max_tokens must fit), so
 * the app sends the room the prompt leaves.
 */
const val UNLIMITED_MAX_TOKENS = 0

/** Room planning keeps for a reply when the budget is unlimited. */
const val MIN_REPLY_TOKENS = 64

/** Whether a reply reasons first: thinking on, or left to a family that does by default. */
fun thinkingOn(thinking: Int, family: FamilySampling): Boolean =
    thinking == 1 || (thinking == -1 && family.thinksByDefault)

/**
 * The reply budget a fixed setting asks for: max tokens, plus
 * [THINKING_ALLOWANCE] when the model reasons first, capped to [contextTokens]
 * so the engine's prompt + max_tokens check can pass. Unlimited takes the
 * whole context; planning narrows it to the room the prompt leaves.
 */
fun replyBudget(maxTokens: Int, thinking: Int, family: FamilySampling, contextTokens: Int): Int =
    if (maxTokens == UNLIMITED_MAX_TOKENS) {
        contextTokens
    } else {
        val wanted = if (thinkingOn(thinking, family)) maxTokens + THINKING_ALLOWANCE else maxTokens
        minOf(wanted, contextTokens)
    }

/**
 * What context planning keeps free before the prompt is measured. At most
 * half the context: a budget as large as the context (Supra's 512 with a
 * 512-token reply, or any budget plus [THINKING_ALLOWANCE] on a small
 * context) would leave no room for even a short prompt. The reply itself
 * still gets all the room the prompt leaves (ChatViewModel's budget).
 */
fun replyReserve(maxTokens: Int, thinking: Int, family: FamilySampling, contextTokens: Int): Int =
    if (maxTokens == UNLIMITED_MAX_TOKENS) {
        minOf(MIN_REPLY_TOKENS, contextTokens)
    } else {
        minOf(replyBudget(maxTokens, thinking, family, contextTokens), contextTokens / 2)
    }
