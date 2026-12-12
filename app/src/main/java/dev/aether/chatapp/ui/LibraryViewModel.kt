package dev.aether.chatapp.ui

import android.app.Application
import android.net.Uri
import android.os.StatFs
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.core.data.DownloadEntity
import dev.aether.chatapp.core.data.DownloadState
import dev.aether.chatapp.core.data.ExpertState
import dev.aether.chatapp.core.data.Imported
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.data.NetworkKind
import dev.aether.chatapp.core.data.networkKind
import dev.aether.chatapp.core.models.catalog.CatalogModel
import dev.aether.chatapp.core.models.gguf.GgufInfo
import dev.aether.chatapp.core.models.gguf.ModelSupport
import dev.aether.chatapp.core.models.gguf.previewGguf
import dev.aether.chatapp.core.models.hf.HfFile
import dev.aether.chatapp.core.models.moe.ExpertPaths
import dev.aether.chatapp.core.models.moe.PredictorFile
import dev.aether.chatapp.core.models.hf.Checked
import dev.aether.chatapp.core.models.hf.GgufVariant
import dev.aether.chatapp.core.models.hf.HfModel
import dev.aether.chatapp.core.models.hf.HfRepo
import dev.aether.chatapp.core.models.hf.HfSearchPage
import dev.aether.chatapp.core.models.hf.HfSort
import dev.aether.chatapp.core.models.hf.Quant
import dev.aether.chatapp.core.models.hf.Recommendation
import dev.aether.chatapp.core.models.hf.engineRuns
import dev.aether.chatapp.core.models.hf.recommend
import dev.aether.chatapp.core.models.hf.shownVariants
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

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
    /** The companion files of mixture-of-experts models, by model id. */
    val experts: Map<String, ExpertState> = emptyMap(),
    val downloads: List<DownloadEntity> = emptyList(),
    val catalog: List<CatalogModel> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<HfModel> = emptyList(),
    /** Results left out because the engine does not run their architecture. */
    val searchHidden: Int = 0,
    val searchDone: Boolean = false,
    val searchSort: HfSort = HfSort.RELEVANCE,
    /** The page after the results shown, or null when there are no more. */
    val searchNext: String? = null,
    /** A page is on its way; the list stays usable meanwhile. */
    val searchLoading: Boolean = false,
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
    val network: NetworkKind = NetworkKind.UNMETERED,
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

    /** The "Downloading …" notice and its file, cleared once that file is a model. */
    private var downloadNotice: Pair<String, String>? = null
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
                val done = downloadNotice?.takeIf { (file, _) -> rows.any { File(it.path).name == file } }
                if (done != null) downloadNotice = null
                _state.update {
                    it.copy(models = rows, disk = disk(rows, it.experts), notice = if (done != null && it.notice == done.second) null else it.notice)
                }
            }
        }
        viewModelScope.launch {
            container.experts.states.collect { experts ->
                _state.update { it.copy(experts = experts, disk = disk(it.models, experts)) }
            }
        }
        viewModelScope.launch {
            container.downloads.downloads.collect { rows ->
                _state.update { it.copy(downloads = rows) }
            }
        }
        viewModelScope.launch {
            networkKind(application).collect { kind -> _state.update { it.copy(network = kind) } }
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
            container.experts.refresh()
            _state.update { it.copy(disk = disk(it.models, it.experts)) }
        }
    }

    fun openCatalog() {
        _state.update { it.copy(route = LibraryRoute.Catalog, notice = null) }
    }

    fun openSearch() {
        _state.update { it.copy(route = LibraryRoute.Search, notice = null) }
        // Opening search shows what is trending before anything is typed.
        if (!_state.value.searchDone && !_state.value.searchLoading) runSearch(_state.value.searchQuery, debounce = false)
    }

    fun home() {
        _state.update { it.copy(route = LibraryRoute.Home, notice = null) }
    }

    private var searchJob: Job? = null

    /** Called as the query is typed: searches once typing pauses. */
    fun search(query: String) {
        if (query.trim() == _state.value.searchQuery && _state.value.searchDone) return
        runSearch(query, debounce = true)
    }

    /** Called from the keyboard's search key: searches now. */
    fun submitSearch(query: String) = runSearch(query, debounce = false)

    fun setSearchSort(sort: HfSort) {
        if (sort == _state.value.searchSort) return
        _state.update { it.copy(searchSort = sort) }
        runSearch(_state.value.searchQuery, debounce = false)
    }

    /** Called when the list nears its end. */
    fun loadMoreSearch() {
        val next = _state.value.searchNext?.toHttpUrlOrNull() ?: return
        if (_state.value.searchLoading || searchJob?.isActive == true) return
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searchLoading = true) }
            fill(fetch = { container.hf.searchPage(next) }, append = true)
        }
    }

    private fun runSearch(query: String, debounce: Boolean) {
        val clean = query.trim()
        searchJob?.cancel()
        _state.update { it.copy(searchQuery = clean) }
        searchJob = viewModelScope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            _state.update { it.copy(searchLoading = true, notice = null) }
            val sort = _state.value.searchSort
            fill(fetch = { container.hf.search(clean, sort, limit = SEARCH_PAGE) }, append = false)
        }
    }

    /**
     * Fetches a page and the pages after it until there are enough models the
     * engine runs to show: whole pages can be ones it does not run yet.
     */
    private suspend fun fill(fetch: suspend () -> HfSearchPage, append: Boolean) {
        var page = runCatching { fetch() }.getOrElse { error ->
            if (error is CancellationException) throw error
            _state.update { it.copy(searchLoading = false, searchDone = true, notice = message(error)) }
            return
        }
        var shown = if (append) _state.value.searchResults else emptyList()
        var hidden = if (append) _state.value.searchHidden else 0
        val wanted = shown.size + SEARCH_MIN_NEW
        var pages = 0
        while (true) {
            val runs = page.models.filter { it.engineRuns }
            // Pages can overlap when the ranking shifts between requests.
            val seen = shown.mapTo(HashSet()) { it.id }
            shown = shown + runs.filter { it.id !in seen }
            hidden += page.models.size - runs.size
            val next = page.next
            _state.update {
                it.copy(searchResults = shown, searchHidden = hidden, searchNext = next?.toString(), searchDone = true)
            }
            if (next == null || shown.size >= wanted || ++pages >= SEARCH_MAX_PAGES) break
            page = runCatching { container.hf.searchPage(next) }.getOrElse { error ->
                if (error is CancellationException) throw error
                _state.update { it.copy(notice = message(error)) }
                break
            }
        }
        _state.update { it.copy(searchLoading = false) }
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
            val entry = route.catalog
            if (entry != null && entry.expertPackBytes > 0) {
                // The pack is built after the download: say now that it would not fit.
                val need = entry.totalBytes + entry.totalBytes / 10
                val free = StatFs(filesDir.absolutePath).availableBytes
                if (free < need) {
                    _state.update {
                        it.copy(notice = "Not enough free space: ${entry.name} and its expert pack need ${bytesLabel(need)}, ${bytesLabel(free)} available.")
                    }
                    return@launch
                }
            }
            _state.update { it.copy(busy = "Starting download…") }
            runCatching {
                entry?.let { downloadPredictor(it, target) }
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
                val notice = "Downloading ${file.fileName}. It appears in your models when done."
                downloadNotice = file.fileName to notice
                _state.update { state -> state.copy(busy = null, notice = notice) }
            }.onFailure { error ->
                _state.update { state -> state.copy(busy = null, notice = message(error)) }
            }
        }
    }

    /** Queues [entry]'s predictor, stored next to [model], unless it is there or on its way. */
    private suspend fun downloadPredictor(entry: CatalogModel, model: File) {
        val predictor = entry.predictor ?: return
        val target = ExpertPaths(model).predictor
        // Another model's predictor does not count as there: this replaces it.
        if (target.length() == predictor.size && PredictorFile.shapes(target) != null) return
        if (_state.value.downloads.any { it.targetPath == target.path && DownloadState.inProgress(it.state) }) return
        container.downloads.create(
            repo = predictor.repo,
            revision = predictor.revision,
            file = predictor.file,
            url = container.hf.downloadUrl(predictor.repo, predictor.revision, predictor.file).toString(),
            sizeBytes = predictor.size,
            sha256 = predictor.sha256,
            target = target,
        )
    }

    /** The catalog's predictor for a model of its family, for one that came without. */
    fun getPredictor(model: ModelEntity) {
        val entry = predictorEntry(model) ?: return
        viewModelScope.launch {
            runCatching { downloadPredictor(entry, File(model.path)) }
                .onFailure { error -> _state.update { it.copy(notice = message(error)) } }
        }
    }

    fun predictorEntry(model: ModelEntity): CatalogModel? =
        _state.value.catalog.firstOrNull { it.predictor != null && it.family == model.family }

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

    fun buildPack(model: ModelEntity) {
        viewModelScope.launch(Dispatchers.IO) { container.experts.build(File(model.path), model.name) }
    }

    fun import(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(importProgress = 0L to null, busy = "Importing…") }
            runCatching {
                container.models.import(uri) { done, total ->
                    _state.update { it.copy(importProgress = done to total) }
                }
            }.onSuccess { imported ->
                val notice = when (imported) {
                    is Imported.Model -> "${imported.model.name} imported."
                    is Imported.Predictor -> "Expert predictor added to ${imported.models.joinToString()}." +
                        if (imported.tested) "" else " It is not the tested file: its speed on the phone was never measured."
                }
                _state.update { it.copy(importProgress = null, busy = null, notice = notice) }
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
        viewModelScope.launch { runCatching { container.downloads.setAllowMobileData(value) } }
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
        searchJob?.cancel()
        _state.update {
            it.copy(searchQuery = "", searchResults = emptyList(), searchHidden = 0, searchNext = null, searchDone = false, searchLoading = false)
        }
    }

    private fun disk(rows: List<ModelEntity>, experts: Map<String, ExpertState>): DiskInfo {
        val free = runCatching { StatFs(filesDir.absolutePath).availableBytes }.getOrDefault(0)
        return DiskInfo(free, rows.sumOf { it.sizeBytes + (experts[it.id]?.bytes ?: 0) })
    }

    private fun message(error: Throwable): String =
        error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 400L
        const val SEARCH_PAGE = 30
        /** Keep paging until this many more runnable models show up… */
        const val SEARCH_MIN_NEW = 10
        /** …or this many pages were read for one request. */
        const val SEARCH_MAX_PAGES = 5
    }
}
