package dev.aether.chatapp.core.models.catalog

import android.content.Context
import dev.aether.chatapp.core.engine.Backend
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CatalogFile(val models: List<CatalogModel>)

/** A file a model needs beside its own: MiniCPM5's expert predictor. */
@Serializable
data class CatalogCompanion(
    val repo: String,
    val revision: String,
    val file: String,
    val size: Long,
    val sha256: String,
)

@Serializable
data class CatalogModel(
    val id: String,
    val name: String,
    val family: String,
    val repo: String,
    val revision: String,
    val file: String,
    val size: Long,
    val sha256: String? = null,
    val backends: List<String> = emptyList(),
    val context: Int = 0,
    val notes: String? = null,
    /** A mixture-of-experts model's trained predictor, downloaded with it. */
    val predictor: CatalogCompanion? = null,
    /** The expert pack the app builds after the download; 0 for a dense model. */
    val expertPackBytes: Long = 0,
) {
    /** Everything the model ends up taking on the phone. */
    val totalBytes: Long get() = size + (predictor?.size ?: 0) + expertPackBytes

    /**
     * What it holds in memory, for "does it fit": a mixture of experts keeps
     * a cache of them (2 GB at least), not all.
     */
    val memoryBytes: Long get() = if (expertPackBytes > 0) size - expertPackBytes + 2_000_000_000 else size

    val backendSet: Set<Backend>
        get() = backends.mapNotNull { name ->
            Backend.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        }.toSet()

    val quantization: String?
        get() = QUANT.find(file)?.groupValues?.get(1)?.uppercase()

    companion object {
        private val QUANT = Regex("""-(q\d(?:_[a-z0-9]+)*|f16|f32|bf16)\.gguf$""", RegexOption.IGNORE_CASE)
    }
}

/** The bundled short list of models verified against the engine (PLAN.md 7.2). */
object Catalog {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(context: Context): List<CatalogModel> =
        context.assets.open("catalog.json").use { input ->
            json.decodeFromString<CatalogFile>(input.readBytes().decodeToString()).models
        }

    fun parse(text: String): List<CatalogModel> =
        json.decodeFromString<CatalogFile>(text).models
}
