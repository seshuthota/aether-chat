package dev.aether.chatapp.core.models.hf

import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.gguf.ModelSupport

/**
 * The GGUF variants of a Hugging Face repository (F16, Q8_0, Q4_K_M, …), what
 * each one is, whether the engine is likely to run it, and which one to pick
 * on this phone.
 *
 * The name of a file only predicts what is inside: bartowski's Q4_0 carries a
 * few Q4_1 tensors and every Q4_K_S carries Q5_K, neither of which the engine
 * runs. The header check (GgufReader over HTTP ranges) is what decides; this
 * file decides what to check first and what to tell the user before that.
 */

/** What the name of a quantization says about it. */
data class QuantInfo(
    /** As the file names it, upper case: Q4_K_M, UD-Q4_K_XL, BF16. */
    val label: String,
    /** Bits per weight, roughly (llama.cpp's figures); orders variants by size and quality. */
    val bits: Double,
    /** 1 (heavy loss) to 5 (as trained). */
    val quality: Int,
    val qualityText: String,
    val prediction: Prediction,
    /** Why the engine will not run it, when [prediction] is [Prediction.WONT_RUN]. */
    val reason: String? = null,
)

enum class Prediction { LIKELY, WONT_RUN, UNKNOWN }

object Quant {
    // A quantization label between separators (-, _, . or a folder), as
    // bartowski, unsloth, TheBloke and the official repos name their files.
    private val LABEL = Regex(
        """(?i)(?:^|[-._/])((?:UD-)?(?:IQ[1-4]_(?:XXS|XS|NL|S|M)|Q[2-8]_K(?:_(?:XXL|XL|S|M|L))?|Q[12]_0|Q[4-8]_[01](?:_[48]_[48])?|BF16|FP16|F16|F32|MXFP4|TQ[12]_0))(?=$|[-._/])""",
    )
    private val SPLIT = Regex("""-\d{5}-of-(\d{5})\.gguf$""", RegexOption.IGNORE_CASE)

    /** The quantization a path names, or null; the folder counts when the file does not say. */
    fun parse(path: String): String? {
        val bare = path.replace(SPLIT, "").removeSuffix(".gguf").removeSuffix(".GGUF")
        val label = LABEL.findAll(bare).lastOrNull()?.groupValues?.get(1)?.uppercase() ?: return null
        return if (label == "FP16") "F16" else label
    }

    fun info(label: String): QuantInfo {
        val base = label.removePrefix("UD-")
        val (bits, quality, text) = when {
            base == "F32" -> Triple(32.0, 5, "Full precision, as trained")
            base == "F16" || base == "BF16" -> Triple(16.0, 5, "Original quality, as released")
            base.startsWith("Q8") -> Triple(8.5, 5, "Practically the original")
            base.startsWith("Q6") -> Triple(6.6, 4, "Very close to the original")
            base.startsWith("Q5") -> Triple(5.5, 4, "Very good, larger than 4-bit")
            base == "Q4_K_M" || base == "Q4_K_L" || base == "Q4_K_XL" -> Triple(4.85, 3, "Balanced: good quality, small")
            base.startsWith("Q4") || base.startsWith("IQ4") || base == "MXFP4" -> Triple(4.5, 3, "Small, a little quality lost")
            base.startsWith("Q3") || base.startsWith("IQ3") -> Triple(3.6, 2, "Smaller, noticeably weaker")
            base.startsWith("Q2") || base.startsWith("IQ2") -> Triple(2.8, 1, "Tiny, much weaker")
            base == "Q1_0" -> Triple(1.13, 1, "One bit a weight: smallest, much weaker")
            else -> Triple(2.0, 1, "Extremely compressed, much weaker")
        }
        val (prediction, reason) = predict(label, base)
        return QuantInfo(label, bits, quality, text, prediction, reason)
    }

    /** The engine runs F32/F16/BF16, Q8_0, Q6_K, Q5_0, Q4_0 and Q4_K (with Q6_K); not Q5_K, Q4_1, Q3/Q2_K or the IQ formats. */
    private fun predict(label: String, base: String): Pair<Prediction, String?> = when {
        label.startsWith("UD-") -> Prediction.UNKNOWN to null // dynamic mixes: only the header tells
        base == "Q1_0" -> Prediction.LIKELY to null // CPU only
        base in setOf("F32", "F16", "BF16", "Q8_0", "Q6_K", "Q6_K_L", "Q5_0", "Q4_0", "Q4_K_M", "Q4_K_L") ->
            Prediction.LIKELY to null
        base == "Q2_0" ->
            Prediction.WONT_RUN to "Q2_0 is ternary; the engine has no Q2_0 kernels yet."
        base == "Q4_K_S" || base.startsWith("Q5_K") ->
            Prediction.WONT_RUN to "Its layers use Q5_K, which the engine cannot run yet."
        base.startsWith("IQ") || base.startsWith("TQ") || base == "MXFP4" ->
            Prediction.WONT_RUN to "The engine cannot run the $base format yet."
        base.startsWith("Q3") || base.startsWith("Q2") ->
            Prediction.WONT_RUN to "The engine cannot run ${base.take(4)} weights yet."
        base == "Q4_1" || base == "Q5_1" || Regex("""Q4_0_\d_\d""").matches(base) ->
            Prediction.WONT_RUN to "The engine cannot run the $base format."
        else -> Prediction.UNKNOWN to null
    }
}

/** One downloadable variant: a single file, or the parts of a split one. */
data class GgufVariant(
    val label: String?,
    val files: List<HfFile>,
) {
    val sizeBytes: Long get() = files.sumOf { it.sizeBytes }
    val isSplit: Boolean get() = files.size > 1
    /** The file the app downloads (the only one, for a variant it can load). */
    val file: HfFile get() = files.first()
    /** Stable key: the first file's path. */
    val key: String get() = file.path
    val info: QuantInfo? get() = label?.let(Quant::info)

    companion object {
        private val SPLIT = Regex("""-(\d{5})-of-(\d{5})\.gguf$""", RegexOption.IGNORE_CASE)

        /**
         * The text GGUFs of a repository tree as variants: split parts joined,
         * multimodal projectors and multi-token-prediction heads left out
         * (the engine is text only), sorted from the largest (best quality) down.
         */
        fun fromTree(entries: List<HfTreeEntry>): List<GgufVariant> {
            val files = entries.asSequence()
                .filter { it.type == "file" && it.path.endsWith(".gguf", ignoreCase = true) }
                .map { HfFile(it.path, it.size, it.lfs?.oid) }
                .filter { file ->
                    val name = file.fileName.lowercase()
                    !name.startsWith("mmproj") && !name.startsWith("mtp-") && "-mmproj" !in name && "imatrix" !in name
                }
                .toList()
            return files
                .groupBy { it.path.replace(SPLIT, "") }
                .values
                .map { parts -> GgufVariant(Quant.parse(parts.first().path), parts.sortedBy { it.path }) }
                .sortedWith(compareByDescending<GgufVariant> { it.sizeBytes })
        }
    }
}

/** How a variant fits this phone's memory. */
enum class Fit { COMFORTABLE, TIGHT, TOO_LARGE }

/**
 * The model's file is mapped into memory and needs room for its KV cache
 * and Android besides: up to 30 % of the phone's RAM runs comfortably (Gemma
 * 4 E2B's 2.8 GB on a 12–16 GB phone), up to 45 % may be killed in the
 * background, beyond that it will not load reliably.
 */
fun fitFor(sizeBytes: Long, totalRamBytes: Long): Fit = when {
    totalRamBytes <= 0 -> Fit.COMFORTABLE
    sizeBytes <= totalRamBytes * 0.30 -> Fit.COMFORTABLE
    sizeBytes <= totalRamBytes * 0.45 -> Fit.TIGHT
    else -> Fit.TOO_LARGE
}

/** Reply speed follows the bytes read per token: a rough tier from the size alone. */
enum class Speed(val label: String) { FAST("Fast"), MODERATE("Moderate"), SLOW("Slow") }

fun speedFor(sizeBytes: Long): Speed = when {
    sizeBytes < 1_500_000_000L -> Speed.FAST
    sizeBytes < 3_500_000_000L -> Speed.MODERATE
    else -> Speed.SLOW
}

/** What the header check found for a variant, as far as the choice is concerned. */
enum class Checked { RUNS, FAILS }

/** A variant's state: the prediction until the header check replaces it. */
fun GgufVariant.runs(checked: Checked?): Prediction = when {
    isSplit -> Prediction.WONT_RUN
    checked == Checked.RUNS -> Prediction.LIKELY
    checked == Checked.FAILS -> Prediction.WONT_RUN
    else -> info?.prediction ?: Prediction.UNKNOWN
}

data class Recommendation(
    /** The one to download: good quality for its size, fits, likely runs. */
    val recommended: GgufVariant?,
    val why: String?,
    /** The highest quality that still fits comfortably, when it differs. */
    val bestQuality: GgufVariant?,
    /** The smallest that runs, when it differs. */
    val smallest: GgufVariant?,
    /** Variants to header-check next, most wanted first. */
    val toCheck: List<GgufVariant>,
)

/**
 * The choice for this phone. Among the single-file variants that fit
 * comfortably and are not known to fail: a small model (Q8_0 under 1 GB)
 * keeps 8 bits, since 4-bit costs a small model the most and saves little;
 * otherwise Q4_K_M (or bartowski's Q4_K_L), then Q4_0, Q5_0, Q6_K, Q8_0 and
 * the 16-bit files, the first one present.
 */
fun recommend(variants: List<GgufVariant>, totalRamBytes: Long, checked: Map<String, Checked>): Recommendation {
    val candidates = variants.filter { v ->
        v.label != null && v.runs(checked[v.key]) != Prediction.WONT_RUN &&
            fitFor(v.sizeBytes, totalRamBytes) == Fit.COMFORTABLE
    }
    fun pick(vararg labels: String) = labels.firstNotNullOfOrNull { l -> candidates.firstOrNull { it.label == l } }

    val q8 = pick("Q8_0")
    val (recommended, why) = when {
        q8 != null && q8.sizeBytes < 1_000_000_000L ->
            q8 to "A small model keeps nearly all its quality at 8 bits, and is still under 1 GB."
        else -> {
            val balanced = pick("Q4_K_M", "Q4_K_L")
            when {
                balanced != null -> balanced to "The best balance of quality, size and speed for chatting on a phone."
                else -> pick("Q4_0", "Q5_0", "Q6_K", "Q6_K_L", "Q8_0", "BF16", "F16")
                    ?.let { it to "The best of the variants this phone can run comfortably." }
                    ?: (null to null)
            }
        }
    }
    val bestQuality = candidates.maxWithOrNull(compareBy<GgufVariant> { it.info?.bits ?: 0.0 }.thenBy { it.sizeBytes })
        ?.takeIf { it != recommended }
    val smallest = variants
        .filter { it.label != null && it.runs(checked[it.key]) != Prediction.WONT_RUN }
        .minByOrNull { it.sizeBytes }
        ?.takeIf { it != recommended }
    val toCheck = listOfNotNull(recommended, bestQuality, smallest).distinctBy { it.key }.filter { it.key !in checked }
    return Recommendation(recommended, why, bestQuality, smallest, toCheck)
}

/** Whether the app can chat with a repository's model, from the metadata the Hub lists for it. */
data class RepoSupport(val support: ModelSupport, val reason: String?)

fun repoSupport(gguf: HfGguf?, repoId: String): RepoSupport {
    val arch = gguf?.architecture ?: return RepoSupport(ModelSupport.EXPERIMENTAL, null)
    val support = GgufReader.supportFor(arch, repoId, gguf.chatTemplate)
    val reason = when {
        support != ModelSupport.UNSUPPORTED -> when {
            arch == "qwen3" -> "Qwen3 runs on the CPU only; it thinks by default."
            arch == "qwen35" -> "Qwen3.5 runs on the CPU only."
            arch == "minicpm5_moe" ->
                "MiniCPM5 is a mixture of experts: it runs on the CPU only, reads its experts from storage, " +
                    "and needs its expert predictor. The catalog has it with everything it needs."
            arch in GgufReader.CHAT_ARCHITECTURES && gguf.chatTemplate == null ->
                "No chat template: a base model, which continues text rather than answers."
            support == ModelSupport.EXPERIMENTAL -> "Chats in plain ChatML; not checked for this model."
            else -> null
        }
        arch in GgufReader.CHAT_ARCHITECTURES -> "The engine does not render this model's chat template yet."
        else -> "The engine does not run the $arch architecture yet. It runs Qwen2.5, Qwen3, Qwen3.5, SmolLM2, " +
            "Llama 3.2, LFM3, Gemma 3, Gemma 4 and MiniCPM5."
    }
    return RepoSupport(support, reason)
}

/**
 * Whether a search result is a model the engine runs: the Hub names its
 * architecture and the engine supports it. Repositories the Hub has no GGUF
 * metadata for are left out too; there is nothing to show about them.
 */
val HfModel.engineRuns: Boolean
    get() = gguf?.architecture != null && repoSupport(gguf, id).support != ModelSupport.UNSUPPORTED

/**
 * The variants worth showing: those not known to fail (by name, by a header
 * check, or split into parts the app cannot load). The count of the others
 * goes in a footnote.
 */
fun shownVariants(variants: List<GgufVariant>, checked: Map<String, Checked>): List<GgufVariant> =
    variants.filter { it.runs(checked[it.key]) != Prediction.WONT_RUN }

/** "1.5B", "494M": a parameter count as model pages write it. */
fun paramsLabel(total: Long?): String? = when {
    total == null || total <= 0 -> null
    total >= 1_000_000_000L -> String.format(java.util.Locale.US, "%.1fB", total / 1e9).replace(".0B", "B")
    else -> "${total / 1_000_000}M"
}
