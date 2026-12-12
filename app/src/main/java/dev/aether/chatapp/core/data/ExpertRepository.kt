package dev.aether.chatapp.core.data

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.aether.chatapp.core.models.gguf.GgufInfo
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.moe.ExpertPackWorker
import dev.aether.chatapp.core.models.moe.ExpertPaths
import dev.aether.chatapp.core.models.moe.PredictorCheck
import dev.aether.chatapp.core.models.moe.PredictorFile
import dev.aether.chatapp.core.models.moe.packReady
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** The expert pack of a model in the library. */
sealed interface PackState {
    /** Not there; [error] is why the last build failed. */
    data class Missing(val error: String? = null) : PackState

    data class Building(val done: Long, val total: Long) : PackState

    data object Ready : PackState
}

/** A mixture-of-experts model's companion files; [predictor] is null when there is none. */
data class ExpertState(val pack: PackState, val predictor: PredictorCheck?, val bytes: Long)

/** The companion files of the library's mixture-of-experts models, and the work that builds their packs. */
class ExpertRepository(private val context: Context, private val dao: ModelDao) {
    private data class Stamp(val path: String, val size: Long, val modified: Long)

    private fun File.stamp() = Stamp(path, length(), lastModified())

    // Headers and hashes, read once per file content: the flow below runs
    // twice a second while a pack is built.
    private val headers = ConcurrentHashMap<Stamp, GgufInfo>()
    private val predictors = ConcurrentHashMap<Pair<Stamp, Stamp>, PredictorCheck>()
    private val changed = MutableStateFlow(0)

    /** [model]'s header when it has routed experts, else null. */
    fun expertModel(model: File): GgufInfo? {
        if (!model.isFile) return null
        val stamp = model.stamp()
        val info = headers[stamp] ?: runCatching { GgufReader.parse(model) }.getOrNull()?.also { headers[stamp] = it }
        return info?.takeIf { it.hasRoutedExperts }
    }

    /** By model id; a dense model has no entry. */
    val states: Flow<Map<String, ExpertState>> = combine(
        dao.observeAll(),
        WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG),
        changed,
    ) { rows, works, _ -> rows to works }
        .conflate()
        .map { (rows, works) ->
            buildMap {
                for (row in rows) {
                    val info = expertModel(File(row.path)) ?: continue
                    put(row.id, state(row, info, works.filter { modelTag(row.path) in it.tags }))
                }
            }
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    private fun state(row: ModelEntity, info: GgufInfo, works: List<WorkInfo>): ExpertState {
        val model = File(row.path)
        val paths = ExpertPaths(model)
        val active = works.firstOrNull { !it.state.isFinished }
        val pack = when {
            packReady(paths.pack, info) -> PackState.Ready
            active != null -> PackState.Building(
                active.progress.getLong(ExpertPackWorker.DONE, 0),
                info.expertBytes ?: 0,
            )
            else -> PackState.Missing(
                works.firstNotNullOfOrNull { it.outputData.getString(ExpertPackWorker.ERROR) },
            )
        }
        val predictor = if (paths.predictor.isFile) {
            predictors.getOrPut(model.stamp() to paths.predictor.stamp()) { PredictorFile.check(paths.predictor, info) }
        } else {
            null
        }
        return ExpertState(pack, predictor, paths.bytes())
    }

    /** Call after a companion file changed outside this class's work. */
    fun refresh() = changed.update { it + 1 }

    /** Builds the pack of every expert model that has none, whenever the library's models change. */
    suspend fun watch() {
        dao.observeAll().map { rows -> rows.associate { it.path to it.name } }.distinctUntilChanged().flowOn(Dispatchers.IO)
            .collect { models -> models.forEach { (path, name) -> build(File(path), name) } }
    }

    /** Starts the pack's build unless it is there or running; also the retry after a failure. */
    fun build(model: File, name: String) {
        val info = expertModel(model) ?: return
        if (packReady(ExpertPaths(model).pack, info)) return
        val request = OneTimeWorkRequestBuilder<ExpertPackWorker>()
            .setInputData(
                workDataOf(
                    ExpertPackWorker.MODEL to model.path,
                    ExpertPackWorker.NAME to name,
                    ExpertPackWorker.TOTAL to (info.expertBytes ?: 0L),
                ),
            )
            .addTag(TAG)
            .addTag(modelTag(model.path))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(modelTag(model.path), ExistingWorkPolicy.KEEP, request)
    }

    /** Stops a build before its model is deleted. */
    fun cancel(model: File) {
        WorkManager.getInstance(context).cancelUniqueWork(modelTag(model.path))
    }

    private fun modelTag(path: String) = "$TAG:$path"

    private companion object {
        const val TAG = "aether-expert-pack"
    }
}
