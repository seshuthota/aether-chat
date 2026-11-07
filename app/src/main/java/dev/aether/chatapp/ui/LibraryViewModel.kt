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
import dev.aether.chatapp.core.models.hf.HfModel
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
    val searchDone: Boolean = false,
    val repoFiles: List<HfFile> = emptyList(),
    val previews: Map<String, PreviewState> = emptyMap(),
    val token: String? = null,
    val busy: String? = null,
    val notice: String? = null,
    val importProgress: Pair<Long, Long?>? = null,
    val disk: DiskInfo? = null,
    val allowMobileData: Boolean = false,
)

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AetherChatApp
    private val container = app.container
    private val filesDir = application.filesDir

    private val _state = MutableStateFlow(LibraryUiState())
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    init {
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
            runCatching { container.hf.search(clean) }
                .onSuccess { results ->
                    _state.update { it.copy(searchResults = results, searchDone = true, busy = null) }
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
                repoFiles = emptyList(),
                previews = emptyMap(),
                notice = null,
                busy = if (catalog == null) "Loading files…" else null,
            )
        }
        if (catalog != null) {
            _state.update {
                it.copy(repoFiles = listOf(HfFile(catalog.file, catalog.size, catalog.sha256)))
            }
            return
        }
        viewModelScope.launch {
            runCatching {
                val info = container.hf.repoInfo(repo)
                val rev = revision ?: info.sha
                rev to container.hf.ggufFiles(repo, rev)
            }.onSuccess { (rev, files) ->
                _state.update {
                    it.copy(route = LibraryRoute.Repo(repo, rev, title, null), repoFiles = files, busy = null)
                }
                files.firstOrNull()?.let(::checkFile)
            }.onFailure { error ->
                _state.update { it.copy(busy = null, notice = message(error)) }
            }
        }
    }

    fun checkFile(file: HfFile) {
        val route = _state.value.route as? LibraryRoute.Repo ?: return
        if (_state.value.previews[file.path] is PreviewState.Checking) return
        _state.update { it.copy(previews = it.previews + (file.path to PreviewState.Checking)) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val rev = route.revision ?: route.catalog?.revision
                        ?: error("The repo revision is not known yet.")
                    previewGguf(
                        client = container.http,
                        url = container.hf.downloadUrl(route.repo, rev, file.path),
                        size = file.sizeBytes,
                        token = container.tokenStore.current(),
                    )
                }
            }
            _state.update {
                it.copy(
                    previews = it.previews + (
                        file.path to result.fold(
                            onSuccess = { info -> PreviewState.Ready(info) },
                            onFailure = { error -> PreviewState.Failed(message(error)) },
                        )
                        ),
                )
            }
        }
    }

    fun download(file: HfFile) {
        val current = _state.value
        val route = current.route as? LibraryRoute.Repo ?: return
        val rev = route.revision ?: route.catalog?.revision ?: return
        val target = File(File(filesDir, "models"), file.fileName)
        if (current.models.any { File(it.path).name == file.fileName }) {
            _state.update { it.copy(notice = "${file.fileName} is already downloaded.") }
            return
        }
        val sha = route.catalog?.sha256 ?: file.sha256
        val size = route.catalog?.size ?: file.sizeBytes
        viewModelScope.launch {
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
                _state.update { state -> state.copy(busy = null, notice = "Download queued.") }
            }.onFailure { error ->
                _state.update { state -> state.copy(busy = null, notice = message(error)) }
            }
        }
    }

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

    fun isDownloaded(file: HfFile): Boolean =
        _state.value.models.any { File(it.path).name == file.fileName }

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
