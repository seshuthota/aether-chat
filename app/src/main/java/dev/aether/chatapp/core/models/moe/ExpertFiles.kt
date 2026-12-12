package dev.aether.chatapp.core.models.moe

import dev.aether.chatapp.core.models.gguf.FileSource
import dev.aether.chatapp.core.models.gguf.GgufInfo
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * The files next to a mixture-of-experts model (docs/moe.md X2):
 * `<name>.gguf` has its expert pack in `<name>.experts` and its trained
 * predictor in `<name>.predictor.safetensors`.
 */
class ExpertPaths(val model: File) {
    private val base = model.nameWithoutExtension
    val pack = File(model.parentFile, "$base.experts")

    /** Where the engine writes the pack before renaming it: the pack's name with `.partial` for `.experts`. */
    val packPartial = File(model.parentFile, "$base.partial")
    val predictor = File(model.parentFile, "$base$PREDICTOR_SUFFIX")

    companion object {
        const val PREDICTOR_SUFFIX = ".predictor.safetensors"
    }

    /** The bytes the companions take on disk. */
    fun bytes(): Long = pack.length() + packPartial.length() + predictor.length()

    fun delete() {
        pack.delete()
        packPartial.delete()
        predictor.delete()
    }
}

/**
 * Whether [file] is a finished pack. Cheap, for the library: the engine
 * renames a pack into place only when it is whole, so this looks at the size;
 * whether it was made from this model is the engine's check at load.
 */
fun packReady(file: File, info: GgufInfo): Boolean {
    val experts = info.expertBytes ?: return file.length() > 0
    return file.isFile && file.length() >= experts
}

/** What a file is, as a predictor of a model's experts. */
sealed interface PredictorCheck {
    /** The file the engine was measured with. */
    data object Tested : PredictorCheck

    /** Fits the model, but is not the measured file. */
    data object Other : PredictorCheck

    /** A predictor, of another model. */
    data class WrongModel(val reason: String) : PredictorCheck

    data object NotAPredictor : PredictorCheck
}

/**
 * Identifies a trained expert predictor by content, with the engine's rule
 * (`Transformer::load_expert_predictor`): a safetensors file with
 * `blk.N.ffn_gate_inp_pred.weight`, `[experts, dim]`, for every layer with
 * experts, and optionally `..._pred_prev.weight` of the same shape.
 */
object PredictorFile {
    /** OpenBMB's `MiniCPM5-15B-A2_5B-expert_prefetch_predictor.safetensors`, measured in docs/moe.md X0. */
    const val TESTED_BYTES = 35_395_232L
    const val TESTED_SHA256 = "fb16788d18e9b7317042738e107364fe7a2b9bd2f7a3f1195bc493b7e7b40ad4"

    private const val MAX_HEADER = 4L * 1024 * 1024
    private val PRED = Regex("""blk\.\d+\.ffn_gate_inp_pred\.weight""")
    private val LAYER = Regex("""blk\.(\d+)\..*""")

    /** The tensors' shapes, or null when [file] is not a whole safetensors file with a predictor's tensors. */
    fun shapes(file: File): Map<String, List<Long>>? = runCatching {
        FileSource(file).use { source ->
            val head = source.read(0, 8)
            var n = 0L
            for (i in 7 downTo 0) n = (n shl 8) or (head[i].toLong() and 0xff)
            if (n <= 2 || n > MAX_HEADER || n > source.size - 8) return null
            val json = Json.parseToJsonElement(source.read(8, n.toInt()).decodeToString()) as? JsonObject ?: return null
            var end = 0L
            val shapes = json.filterKeys { it != "__metadata__" }.mapValues { (_, v) ->
                val tensor = v as JsonObject
                end = maxOf(end, tensor.getValue("data_offsets").jsonArray[1].jsonPrimitive.long)
                tensor.getValue("shape").jsonArray.map { it.jsonPrimitive.long }
            }
            shapes.takeIf { it.keys.any(PRED::matches) && 8 + n + end == source.size }
        }
    }.getOrNull()

    fun check(file: File, model: GgufInfo, testedBytes: Long = TESTED_BYTES, testedSha: String = TESTED_SHA256): PredictorCheck {
        val shapes = shapes(file) ?: return PredictorCheck.NotAPredictor
        val layers = model.tensors.filter { it.isRoutedExpert }
            .mapNotNull { LAYER.matchEntire(it.name)?.groupValues?.get(1)?.toInt() }.distinct().sorted()
        if (layers.isEmpty()) return PredictorCheck.WrongModel("The model has no experts to predict.")
        val routers = model.tensors.associateBy { it.name }
        for (layer in layers) {
            // ggml lists a matrix's dimensions the other way round: the
            // router is [dim, experts] there, [experts, dim] here.
            val want = routers["blk.$layer.ffn_gate_inp.weight"]?.dims?.reversed()
            val name = "blk.$layer.ffn_gate_inp_pred.weight"
            val pred = shapes[name] ?: return PredictorCheck.WrongModel("It has no $name.")
            if (pred != want) return PredictorCheck.WrongModel("Its $name is $pred, not $want.")
            val prev = shapes["blk.$layer.ffn_gate_inp_pred_prev.weight"]
            if (prev != null && prev != want) return PredictorCheck.WrongModel("Layer $layer's previous-token part is $prev, not $want.")
        }
        val tested = file.length() == testedBytes && sha256(file) == testedSha
        return if (tested) PredictorCheck.Tested else PredictorCheck.Other
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
    }
}
