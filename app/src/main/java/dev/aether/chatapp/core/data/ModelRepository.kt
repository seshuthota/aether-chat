package dev.aether.chatapp.core.data

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.EngineHost
import dev.aether.chatapp.core.models.ModelScanner
import dev.aether.chatapp.core.models.gguf.GgufParseException
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.moe.ExpertPaths
import dev.aether.chatapp.core.models.moe.PredictorCheck
import dev.aether.chatapp.core.models.moe.PredictorFile
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** What a picked file turned out to be. */
sealed interface Imported {
    data class Model(val model: ModelEntity) : Imported

    /** An expert predictor, stored next to [models]; [tested]: the file the engine was measured with. */
    data class Predictor(val models: List<String>, val tested: Boolean) : Imported
}

/**
 * The model library: .gguf files on disk, their GGUF facts, and the Room
 * rows the library and the chat picker share.
 */
class ModelRepository(
    private val context: Context,
    private val dao: ModelDao,
    private val engine: EngineHost,
    private val experts: ExpertRepository,
    /** The catalog's name for a file of a repo, if the catalog lists it. */
    private val catalogName: (repo: String, file: String) -> String? = { _, _ -> null },
) {
    val models: Flow<List<ModelEntity>> = dao.observeAll()

    suspend fun byId(id: String): ModelEntity? = dao.byId(id)

    /** Inserts .gguf files put on the phone outside the app (adb push). */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        renameFromCatalog()
        for (local in ModelScanner.scan(context.filesDir, context.getExternalFilesDir(null))) {
            if (SPLIT.containsMatchIn(local.file.name)) continue
            val existing = dao.byPath(local.file.path)
            if (existing == null || existing.sizeBytes != local.file.length()) {
                runCatching { insertParsed(local.file, source = "local", existing = existing) }
            }
        }
    }

    /**
     * Recomputes each model's backend set from its header after
     * [BACKENDS_RULE_VERSION] changes. Cheap (the header only), and it keeps
     * names, settings and the load-time fallbacks, except that a backend
     * recorded as refused under an older rule may become selectable again.
     */
    suspend fun reparseBackends() = withContext(Dispatchers.IO) {
        for (row in dao.observeAll().first()) {
            val file = File(row.path)
            if (!file.isFile) continue
            runCatching {
                val bits = GgufReader.parse(file).backends.toBits()
                if (bits != row.backends) dao.upsert(row.copy(backends = bits))
            }
        }
    }

    /**
     * Gives models downloaded from the catalog its name ("SmolLM2 1.7B
     * Instruct", which says it is an instruct model) in place of the name
     * inside the file ("Smollm2 1.7B 8k Mix7 Ep2 v2").
     */
    private suspend fun renameFromCatalog() {
        for (row in dao.observeAll().first()) {
            val (repo, file) = hfSource(row.source) ?: continue
            val name = catalogName(repo, file) ?: continue
            if (name != row.name) dao.upsert(row.copy(name = name))
        }
    }

    suspend fun touch(path: String) {
        val row = dao.byPath(path) ?: return
        dao.touch(row.id, System.currentTimeMillis())
    }

    /** Removes a backend that the engine refused, so the library shows what loaded. */
    suspend fun clearBackend(modelId: String, backend: Backend) {
        val row = dao.byId(modelId) ?: return
        val bit = setOf(backend).toBits()
        dao.setBackends(modelId, row.backends and bit.inv())
    }

    suspend fun delete(model: ModelEntity) {
        engine.unload()
        experts.cancel(File(model.path))
        // The model first: a pack build that finishes now sees it gone and
        // removes its pack (buildExpertPack).
        File(model.path).delete()
        ExpertPaths(File(model.path)).delete()
        File(model.path + ".part").delete()
        dao.delete(model.id)
    }

    suspend fun recordDownloaded(
        file: File,
        repo: String,
        revision: String,
        relativePath: String,
        sha256: String?,
    ): ModelEntity = withContext(Dispatchers.IO) {
        val existing = dao.byPath(file.absolutePath)
        val entity = parseEntity(
            file = file,
            id = "hf:$repo@$revision:$relativePath",
            source = "hf:$repo@$revision:$relativePath",
            sha256 = sha256,
            existing = existing,
        )
        requireSupported(entity)
        val named = catalogName(repo, relativePath)?.let { entity.copy(name = it) } ?: entity
        dao.upsert(named)
        named
    }

    suspend fun import(uri: Uri, onProgress: (Long, Long?) -> Unit = { _, _ -> }): Imported =
        withContext(Dispatchers.IO) {
            val displayName = queryName(uri) ?: "imported.gguf"
            val size = querySize(uri)
            if (size != null && size > 0) {
                val free = StatFs(context.filesDir.absolutePath).availableBytes
                if (free < size + size / 10) {
                    throw GgufParseException(
                        "Not enough free space: the file needs ${mib(size + size / 10)} MB, " +
                            "${mib(free)} MB available.",
                    )
                }
            }

            val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
            val target = uniqueTarget(modelsDir, sanitize(displayName))
            val part = File(target.path + ".part")
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(part).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            done += read
                            onProgress(done, size)
                        }
                        output.fd.sync()
                    }
                } ?: throw GgufParseException("The picker returned no file.")
                if (PredictorFile.shapes(part) != null) {
                    return@withContext try {
                        addPredictor(part)
                    } finally {
                        part.delete()
                    }
                }
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                val sha = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
                val entity = parseEntity(
                    file = target,
                    id = "import:${target.absolutePath}",
                    source = "imported",
                    sha256 = sha,
                    existing = null,
                )
                requireSupported(entity)
                dao.upsert(entity)
                Imported.Model(entity)
            } catch (e: Exception) {
                target.delete()
                part.delete()
                throw e
            }
        }

    /** Puts the predictor in [file] next to every model in the library it predicts. */
    private suspend fun addPredictor(file: File): Imported.Predictor {
        val models = dao.observeAll().first().mapNotNull { row -> experts.expertModel(File(row.path))?.let { row to it } }
        if (models.isEmpty()) {
            throw GgufParseException("This is an expert predictor. Add its mixture-of-experts model first, then import it again.")
        }
        val checks = models.map { (row, info) -> row to PredictorFile.check(file, info) }
        val fits = checks.filter { (_, check) -> check is PredictorCheck.Tested || check is PredictorCheck.Other }
        if (fits.isEmpty()) {
            val (row, check) = checks.first()
            throw GgufParseException(
                "This expert predictor is not ${row.name}'s. ${(check as? PredictorCheck.WrongModel)?.reason.orEmpty()}".trim(),
            )
        }
        for ((row, _) in fits) {
            val target = ExpertPaths(File(row.path)).predictor
            val part = File(target.path + ".part")
            try {
                file.copyTo(part, overwrite = true)
                if (!part.renameTo(target)) throw GgufParseException("The predictor could not be stored next to ${row.name}.")
            } finally {
                part.delete()
            }
        }
        experts.refresh()
        return Imported.Predictor(fits.map { it.first.name }, fits.all { it.second is PredictorCheck.Tested })
    }

    private suspend fun insertParsed(file: File, source: String, existing: ModelEntity?): ModelEntity {
        val entity = parseEntity(
            file = file,
            id = existing?.id ?: "local:${file.absolutePath}",
            source = existing?.source ?: source,
            sha256 = existing?.sha256,
            existing = existing,
        )
        dao.upsert(entity)
        return entity
    }

    private fun parseEntity(
        file: File,
        id: String,
        source: String,
        sha256: String?,
        existing: ModelEntity?,
    ): ModelEntity {
        val info = GgufReader.parse(file)
        if (info.isMultipart) throw GgufParseException("Split GGUF files are not supported; pick a single-file model.")
        val now = System.currentTimeMillis()
        return ModelEntity(
            id = id,
            name = info.name.ifBlank { file.nameWithoutExtension },
            family = info.family,
            architecture = info.architecture,
            fileType = info.quantization,
            path = file.absolutePath,
            sizeBytes = file.length(),
            sha256 = sha256 ?: existing?.sha256,
            source = source,
            contextLength = info.contextLength,
            backends = info.backends.toBits(),
            addedAt = existing?.addedAt ?: now,
            lastUsedAt = existing?.lastUsedAt,
        )
    }

    private fun requireSupported(entity: ModelEntity) {
        // The header reader marks the family; a failed load is still recorded
        // from the backend actually used (PLAN.md 8). Unsupported families
        // cannot chat, so the import is rejected.
        if (entity.family == "Unknown" || entity.backends == 0) {
            throw GgufParseException(
                "The engine cannot chat with this file (${entity.architecture}, ${entity.fileType}).",
            )
        }
    }

    private fun queryName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    private fun querySize(uri: Uri): Long? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null }

    private fun sanitize(name: String): String {
        val base = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (base.endsWith(".gguf", ignoreCase = true)) base else "$base.gguf"
    }

    private fun uniqueTarget(dir: File, name: String): File {
        val first = File(dir, name)
        if (!first.exists()) return first
        val base = name.removeSuffix(".gguf")
        var n = 1
        while (true) {
            val candidate = File(dir, "$base-$n.gguf")
            if (!candidate.exists()) return candidate
            n++
        }
    }

    private fun mib(bytes: Long) = bytes / (1024 * 1024)

    companion object {
        private val SPLIT = Regex("""-\d{5}-of-\d{5}\.gguf$""", RegexOption.IGNORE_CASE)

        /**
         * Bump when [GgufReader.computeBackends] changes: app start then
         * re-reads the stored models' headers and rewrites their backend sets.
         * 2: Gemma 4's per-layer matrices no longer keep GPU/DSP off, and its
         * DSP path is available.
         * 3: Q1_0 (Bonsai) matrices load on the CPU.
         */
        const val BACKENDS_RULE_VERSION = 3
    }
}

private val HF_SOURCE = Regex("""^hf:(.+?)@([^:@]+):(.+)$""")

/** The repo and file in a "hf:<repo>@<revision>:<file>" source, as recordDownloaded writes it. */
internal fun hfSource(source: String): Pair<String, String>? =
    HF_SOURCE.matchEntire(source)?.let { it.groupValues[1] to it.groupValues[3] }
