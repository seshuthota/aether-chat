package dev.aether.chatapp.core.models.catalog

import android.content.Context
import dev.aether.chatapp.core.engine.Backend
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CatalogFile(val models: List<CatalogModel>)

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
) {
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
