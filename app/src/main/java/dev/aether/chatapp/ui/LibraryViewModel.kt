package dev.aether.chatapp.ui

import android.app.Application
import android.net.Uri
import android.os.StatFs
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.core.data.DownloadEntity
import dev.aether.chatapp.core.data.DownloadState
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.models.catalog.CatalogModel
import dev.aether.chatapp.core.models.gguf.GgufInfo
import dev.aether.chatapp.core.models.gguf.ModelSupport
import dev.aether.chatapp.core.models.gguf.previewGguf
import dev.aether.chatapp.core.models.hf.HfFile
import dev.aether.chatapp.core.models.hf.Checked
import dev.aether.chatapp.core.models.hf.GgufVariant
import dev.aether.chatapp.core.models.hf.HfModel
import dev.aether.chatapp.core.models.hf.HfRepo
import dev.aether.chatapp.core.models.hf.Quant
import dev.aether.chatapp.core.models.hf.Recommendation
import dev.aether.chatapp.core.models.hf.engineRuns
import dev.aether.chatapp.core.models.hf.recommend
import dev.aether.chatapp.core.models.hf.shownVariants
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface LibraryRoute {
    data object Home : LibraryRoute
    data object Catalog : LibraryRoute
    data object Search : LibraryRoute
    data class Repo(
        val repo: String,
        val revision: String?,
        val title: String,
        val catalog: CatalogModel? = null,
    ) : LibraryRoute
}

sealed interface PreviewState {
    data object Checking : PreviewState
    data class Ready(val info: GgufInfo) : PreviewState
    data class Failed(val message: String) : PreviewState
}

data class DiskInfo(val freeBytes: Long, val usedBytes: Long)

data class LibraryUiState(
    val route: LibraryRoute = LibraryRoute.Home,
    val models: List<ModelEntity> = emptyList(),
    val downloads: List<DownloadEntity> = emptyList(),
    val catalog: List<CatalogModel> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<HfModel> = emptyList(),
    /** Results left out because the engine does not run their architecture. */
    val searchHidden: Int = 0,
    val searchDone: Boolean = false,
    /** The open repository (its Hub metadata), or null for a catalog entry. */
    val repoInfo: HfRepo? = null,
    /** Every variant in the repository; the screen shows [shown]. */
    val variants: List<GgufVariant> = emptyList(),
    /** Header checks by the variant's first file path. */
    val previews: Map<String, PreviewState> = emptyMap(),
    /** The phone's RAM, which decides what fits. */
    val totalRamBytes: Long = 0,
    val token: String? = null,
    val busy: String? = null,
    val notice: String? = null,
    val importProgress: Pair<Long, Long?>? = null,
    val disk: DiskInfo? = null,
    val allowMobileData: Boolean = false,
) {
    /** What the header checks decided, for the recommendation. */
    val checked: Map<String, Checked>
        get() = previews.mapNotNull { (key, preview) ->
            (preview as? PreviewState.Ready)?.let { key to if (it.runs) Checked.RUNS else Checked.FAILS }
        }.toMap()

    val recommendation: Recommendation get() = recommend(variants, totalRamBytes, checked)

    /** The variants the engine may run; the others are counted, not listed. */
    val shown: List<GgufVariant> get() = shownVariants(variants, checked)
}

/** A checked file the engine can load and chat with. */
val PreviewState.Ready.runs: Boolean
    get() = info.backends.isNotEmpty() && info.support != ModelSupport.UNSUPPORTED && !info.isMultipart

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AetherChatApp
    private val container = app.container
    private val filesDir = application.filesDir

    private val _state = MutableStateFlow(LibraryUiState())
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    init {
        val ram = runCatching {
            val info = android.app.ActivityManager.MemoryInfo()
            application.getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(info)
            info.totalMem
        }.getOrDefault(0L)
        _state.update { it.copy(totalRamBytes = ram) }
        viewModelScope.launch {
            container.models.models.collect { rows ->
                _state.update { it.copy(models = rows, disk = disk(rows)) }
            }
        }
        viewModelScope.launch {
            container.downloads.downloads.collect { rows ->
                _state.update { it.copy(downloads = rows) }
            }
        }
        viewModelScope.launch {
            container.appSettings.allowMobileData.collect { allow ->
                _state.update { it.copy(allowMobileData = allow) }
            }
        }
        viewModelScope.launch {
            val token = withContext(Dispatchers.IO) { runCatching { container.tokenStore.load() }.getOrNull() }
            val catalog = withContext(Dispatchers.IO) { runCatching { container.catalog }.getOrDefault(emptyList()) }
            _state.update { it.copy(token = token, catalog = catalog) }
            refresh()
        }
    }

    fun refresh() {
        viewModelScope.launch {
            runCatching { container.models.refresh() }
            _state.update { it.copy(disk = disk(it.models)) }
        }
    }

    fun openCatalog() {
        _state.update { it.copy(route = LibraryRoute.Catalog, notice = null) }
    }

    fun openSearch() {
        _state.update { it.copy(route = LibraryRoute.Search, notice = null, searchDone = false) }
    }

    fun home() {
        _state.update { it.copy(route = LibraryRoute.Home, notice = null) }
    }

    fun search(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        _state.update { it.copy(searchQuery = clean, busy = "Searching Hugging Face…", searchDone = false) }
        viewModelScope.launch {
            // Only models the engine runs are listed; ask for more to make up for those left out.
            runCatching { container.hf.search(clean, limit = 60) }
                .onSuccess { results ->
                    val runs = results.filter { it.engineRuns }
                    _state.update {
                        it.copy(searchResults = runs, searchHidden = results.size - runs.size, searchDone = true, busy = null)
                    }
                }
                .onFailure { error ->
                    _state.update { it.copy(busy = null, searchDone = true, notice = message(error)) }
                }
        }
    }

    fun openRepo(repo: String, revision: String? = null, title: String = repo, catalog: CatalogModel? = null) {
        _state.update {
            it.copy(
                route = LibraryRoute.Repo(repo, revision, title, catalog),
                repoInfo = null,
                variants = emptyList(),
                previews = emptyMap(),
                notice = null,
                busy = if (catalog == null) "Loading the model's files…" else null,
            )
        }
        if (catalog != null) {
            // Catalog files were checked when they were pinned.
            val file = HfFile(catalog.file, catalog.size, catalog.sha256)
            _state.update { it.copy(variants = listOf(GgufVariant(Quant.parse(catalog.file), listOf(file)))) }
            return
        }
        viewModelScope.launch {
            runCatching {
                val info = container.hf.repoInfo(repo)
                val rev = revision ?: info.sha
                Triple(info, rev, container.hf.variants(repo, rev))
            }.onSuccess { (info, rev, variants) ->
                _state.update {
                    it.copy(route = LibraryRoute.Repo(repo, rev, title, null), repoInfo = info, variants = variants, busy = null)
                }
                checkRecommended()
            }.onFailure { error ->
                _state.update { it.copy(busy = null, notice = message(error)) }
            }
        }
    }

    /**
     * Reads the headers of the variants the recommendation rests on, so the
     * one recommended is known to run: when a check fails the choice moves on
     * to the next variant. At most a few checks, a few MB each.
     */
    private suspend fun checkRecommended() {
        repeat(4) {
            val next = _state.value.recommendation.toCheck.firstOrNull { it.key !in _state.value.previews } ?: return
            check(next)
        }
    }

    fun checkVariant(variant: GgufVariant) {
        viewModelScope.launch { check(variant) }
    }

    private suspend fun check(variant: GgufVariant): PreviewState? {
        val route = _state.value.route as? LibraryRoute.Repo ?: return null
        if (_state.value.previews[variant.key] is PreviewState.Checking) return null
        _state.update { it.copy(previews = it.previews + (variant.key to PreviewState.Checking)) }
        val result = runCatching {
            withContext(Dispatchers.IO) {
                val rev = route.revision ?: route.catalog?.revision ?: error("The repo revision is not known yet.")
                previewGguf(
                    client = container.http,
                    url = container.hf.downloadUrl(route.repo, rev, variant.file.path),
                    size = variant.file.sizeBytes,
                    token = container.tokenStore.current(),
                )
            }
        }
        val preview = result.fold(
            onSuccess = { info -> PreviewState.Ready(info) },
            onFailure = { error -> PreviewState.Failed(message(error)) },
        )
        _state.update { it.copy(previews = it.previews + (variant.key to preview)) }
        return preview
    }

    /**
     * Downloads a variant once its header shows the engine can run it
     * (catalog files are known to): an unchecked one is checked first.
     */
    fun download(variant: GgufVariant) {
        val current = _state.value
        val route = current.route as? LibraryRoute.Repo ?: return
        val rev = route.revision ?: route.catalog?.revision ?: return
        val file = variant.file
        if (variant.isSplit) {
            _state.update { it.copy(notice = "This variant is split into ${variant.files.size} files; the app loads single-file models only.") }
            return
        }
        if (current.models.any { File(it.path).name == file.fileName }) {
            _state.update { it.copy(notice = "${file.fileName} is already on this phone.") }
            return
        }
        viewModelScope.launch {
            if (route.catalog == null) {
                val preview = _state.value.previews[variant.key] as? PreviewState.Ready
                    ?: run {
                        _state.update { it.copy(busy = "Checking the file…") }
                        check(variant).also { _state.update { s -> s.copy(busy = null) } }
                    }
                when {
                    preview is PreviewState.Failed -> {
                        _state.update { it.copy(notice = "Could not check the file: ${preview.message}") }
                        return@launch
                    }
                    preview is PreviewState.Ready && !preview.runs -> {
                        _state.update { it.copy(notice = preview.info.note ?: "The engine cannot run this file.") }
                        return@launch
                    }
                    preview !is PreviewState.Ready -> return@launch
                }
            }
            val target = File(File(filesDir, "models"), file.fileName)
            val sha = route.catalog?.sha256 ?: file.sha256
            val size = route.catalog?.size ?: file.sizeBytes
            _state.update { it.copy(busy = "Starting download…") }
            runCatching {
                container.downloads.create(
                    repo = route.repo,
                    revision = rev,
                    file = file.path,
                    url = container.hf.downloadUrl(route.repo, rev, file.path).toString(),
                    sizeBytes = size,
                    sha256 = sha,
                    target = target,
                )
            }.onSuccess {
                _state.update { state -> state.copy(busy = null, notice = "Downloading ${file.fileName}. It appears in your models when done.") }
            }.onFailure { error ->
                _state.update { state -> state.copy(busy = null, notice = message(error)) }
            }
        }
    }

    /** The model a downloaded variant became, to chat with it. */
    fun modelFor(variant: GgufVariant): ModelEntity? =
        _state.value.models.firstOrNull { File(it.path).name == variant.file.fileName }

    fun pause(id: String) {
        viewModelScope.launch { runCatching { container.downloads.pause(id) } }
    }

    fun resume(id: String) {
        viewModelScope.launch { runCatching { container.downloads.resume(id) } }
    }

    fun cancel(id: String) {
        viewModelScope.launch { runCatching { container.downloads.cancel(id) } }
    }

    fun delete(model: ModelEntity) {
        viewModelScope.launch {
            runCatching { container.models.delete(model) }
                .onSuccess { _state.update { it.copy(notice = "${model.name} removed.") } }
                .onFailure { error -> _state.update { it.copy(notice = message(error)) } }
        }
    }

    fun import(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(importProgress = 0L to null, busy = "Importing…") }
            runCatching {
                container.models.import(uri) { done, total ->
                    _state.update { it.copy(importProgress = done to total) }
                }
            }.onSuccess { model ->
                _state.update {
                    it.copy(importProgress = null, busy = null, notice = "${model.name} imported.")
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(importProgress = null, busy = null, notice = message(error))
                }
            }
        }
    }

    fun saveToken(token: String?) {
        val clean = token?.trim()?.takeIf { it.isNotEmpty() }
        viewModelScope.launch {
            runCatching { container.tokenStore.save(clean) }
                .onSuccess {
                    _state.update {
                        it.copy(
                            token = clean,
                            notice = if (clean == null) "Token cleared." else "Token saved.",
                        )
                    }
                }
                .onFailure { error -> _state.update { it.copy(notice = message(error)) } }
        }
    }

    fun setAllowMobileData(value: Boolean) {
        viewModelScope.launch { runCatching { container.appSettings.setAllowMobileData(value) } }
    }

    fun freeMemory() {
        viewModelScope.launch {
            container.engine.unload()
            _state.update { it.copy(notice = "Model memory freed.") }
        }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    fun activeDownloads(): List<DownloadEntity> =
        _state.value.downloads.filter { DownloadState.active(it.state) }

    fun clearSearch() {
        _state.update { it.copy(searchQuery = "", searchResults = emptyList(), searchDone = false) }
    }

    private fun disk(rows: List<ModelEntity>): DiskInfo {
        val free = runCatching { StatFs(filesDir.absolutePath).availableBytes }.getOrDefault(0)
        return DiskInfo(free, rows.sumOf { it.sizeBytes })
    }

    private fun message(error: Throwable): String =
        error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
}
