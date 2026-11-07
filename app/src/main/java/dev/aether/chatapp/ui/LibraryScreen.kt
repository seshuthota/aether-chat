package dev.aether.chatapp.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.aether.chatapp.core.data.DownloadEntity
import dev.aether.chatapp.core.data.DownloadState
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.models.catalog.CatalogModel
import dev.aether.chatapp.core.models.gguf.ModelSupport
import dev.aether.chatapp.core.models.hf.HfFile
import dev.aether.chatapp.core.models.hf.HfModel
import java.io.File
import java.util.Locale

@Composable
fun LibraryScreen(vm: LibraryViewModel = viewModel(), onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showToken by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ModelEntity?>(null) }
    var pendingPermission by remember { mutableStateOf<(() -> Unit)?>(null) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingPermission?.invoke()
        pendingPermission = null
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.import(uri)
    }

    fun startDownload(file: HfFile) {
        val action = { vm.download(file) }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingPermission = action
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }

    val home = state.route == LibraryRoute.Home
    BackHandler { if (home) onBack() else vm.home() }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            LibraryBar(
                state = state,
                onBack = { if (home) onBack() else vm.home() },
                onToken = { showToken = true },
                onRefresh = vm::refresh,
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            state.notice?.let { notice ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = vm::dismissNotice) { Text("Dismiss") }
                }
            }
            if (state.busy != null || state.importProgress != null) {
                val progress = state.importProgress
                val fraction = progress?.let { (done, total) ->
                    if (total != null && total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                }
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                state.busy?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }

            when (val route = state.route) {
                LibraryRoute.Home -> HomeContent(
                    state = state,
                    onCatalog = vm::openCatalog,
                    onSearch = vm::openSearch,
                    onImport = { importer.launch(arrayOf("*/*")) },
                    onPause = vm::pause,
                    onResume = vm::resume,
                    onCancel = vm::cancel,
                    onDelete = { deleteTarget = it },
                    onFreeMemory = vm::freeMemory,
                    onAllowMobileData = vm::setAllowMobileData,
                )

                LibraryRoute.Catalog -> CatalogContent(
                    state = state,
                    onOpen = { model ->
                        vm.openRepo(model.repo, model.revision, model.name, model)
                    },
                )

                LibraryRoute.Search -> SearchContent(
                    state = state,
                    onSearch = vm::search,
                    onOpen = { model -> vm.openRepo(model.id) },
                )

                is LibraryRoute.Repo -> RepoContent(
                    state = state,
                    route = route,
                    onCheck = vm::checkFile,
                    onDownload = ::startDownload,
                )
            }
        }
    }

    if (showToken) {
        TokenDialog(
            current = state.token,
            onSave = { token ->
                vm.saveToken(token)
                showToken = false
            },
            onClear = {
                vm.saveToken(null)
                showToken = false
            },
            onDismiss = { showToken = false },
        )
    }
    deleteTarget?.let { model ->
        DeleteDialog(
            model = model,
            onDelete = {
                vm.delete(model)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null },
        )
    }
}

@Composable
private fun LibraryBar(
    state: LibraryUiState,
    onBack: () -> Unit,
    onToken: () -> Unit,
    onRefresh: () -> Unit,
) {
    val title = when (val route = state.route) {
        LibraryRoute.Home -> "Library"
        LibraryRoute.Catalog -> "Catalog"
        LibraryRoute.Search -> "Hugging Face"
        is LibraryRoute.Repo -> route.title
    }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("Back") }
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (state.route == LibraryRoute.Home) {
                    TextButton(onClick = onRefresh) { Text("Refresh") }
                    TextButton(onClick = onToken) { Text(if (state.token == null) "Token" else "Token ✓") }
                }
            }
            if (state.route is LibraryRoute.Repo) {
                Text(
                    "Revision ${state.route.revision?.take(10) ?: "…"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun HomeContent(
    state: LibraryUiState,
    onCatalog: () -> Unit,
    onSearch: () -> Unit,
    onImport: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (ModelEntity) -> Unit,
    onFreeMemory: () -> Unit,
    onAllowMobileData: (Boolean) -> Unit,
) {
    val active = state.downloads.filter { DownloadState.active(it.state) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { DiskCard(state.disk, onFreeMemory) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Allow downloads on mobile data", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Switch(checked = state.allowMobileData, onCheckedChange = onAllowMobileData)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onCatalog, modifier = Modifier.weight(1f)) { Text("Catalog") }
                OutlinedButton(onClick = onSearch, modifier = Modifier.weight(1f)) { Text("Search") }
                OutlinedButton(onClick = onImport, modifier = Modifier.weight(1f)) { Text("Import") }
            }
        }
        if (active.isNotEmpty()) {
            item { SectionTitle("Downloads") }
            items(active, key = { it.id }) { download ->
                DownloadCard(
                    download = download,
                    onPause = { onPause(download.id) },
                    onResume = { onResume(download.id) },
                    onCancel = { onCancel(download.id) },
                )
            }
        }
        item { SectionTitle("Models") }
        if (state.models.isEmpty()) {
            item {
                Text(
                    "No models yet. Download one from the catalog or search, or import a .gguf file.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
        items(state.models, key = { it.id }) { model ->
            ModelCard(
                model = model,
                fileExists = File(model.path).exists(),
                onDelete = { onDelete(model) },
            )
        }
    }
}

@Composable
private fun DiskCard(disk: DiskInfo?, onFreeMemory: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text("Storage", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                if (disk == null) "…" else "${bytes(disk.freeBytes)} free · ${bytes(disk.usedBytes)} in models",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onFreeMemory) { Text("Free model memory") }
        }
    }
}

@Composable
private fun DownloadCard(
    download: DownloadEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(download.file, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val fraction = if (download.sizeBytes > 0) {
                (download.bytesDone.toFloat() / download.sizeBytes).coerceIn(0f, 1f)
            } else {
                null
            }
            if (fraction != null) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                Text(
                    "${bytes(download.bytesDone)} of ${bytes(download.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
            }
            Text(
                when (download.state) {
                    DownloadState.QUEUED -> "Queued"
                    DownloadState.DOWNLOADING -> "Downloading"
                    DownloadState.PAUSED -> "Paused"
                    DownloadState.COMPLETE -> "Complete"
                    DownloadState.FAILED -> download.error ?: "Failed"
                    else -> download.state
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (download.state == DownloadState.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                when (download.state) {
                    DownloadState.DOWNLOADING, DownloadState.QUEUED ->
                        TextButton(onClick = onPause) { Text("Pause") }

                    DownloadState.PAUSED, DownloadState.FAILED ->
                        TextButton(onClick = onResume) { Text("Resume") }
                }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun ModelCard(model: ModelEntity, fileExists: Boolean, onDelete: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(model.name, style = MaterialTheme.typography.titleSmall)
            Text(
                "${model.family} · ${model.fileType} · ${bytes(model.sizeBytes)}" +
                    if (model.contextLength > 0) " · ${model.contextLength} tok context" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BackendPills(model.backendSet)
                Spacer(Modifier.weight(1f))
                if (!fileExists) Text("(file missing)", style = MaterialTheme.typography.labelSmall)
                TextButton(onClick = onDelete) { Text("Remove") }
            }
        }
    }
}

@Composable
private fun CatalogContent(state: LibraryUiState, onOpen: (CatalogModel) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.catalog.isEmpty()) {
            item { Text("The catalog could not be loaded.", color = MaterialTheme.colorScheme.error) }
        }
        items(state.catalog, key = { it.id }) { model ->
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().clickable { onOpen(model) },
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(model.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${model.family} · ${model.quantization ?: model.file} · ${bytes(model.size)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    BackendPills(model.backendSet)
                    model.notes?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchContent(
    state: LibraryUiState,
    onSearch: (String) -> Unit,
    onOpen: (HfModel) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf(state.searchQuery) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Search GGUF models") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
            )
            Button(onClick = { onSearch(query) }, enabled = query.isNotBlank()) { Text("Search") }
        }
        if (state.searchDone && state.searchResults.isEmpty() && state.busy == null) {
            Text(
                "No GGUF models found.",
                modifier = Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.searchResults, key = { it.id }) { model ->
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(model) },
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(model.id, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${compact(model.downloads)} downloads" +
                                if (model.isGated) " · token required" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (model.isGated) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RepoContent(
    state: LibraryUiState,
    route: LibraryRoute.Repo,
    onCheck: (HfFile) -> Unit,
    onDownload: (HfFile) -> Unit,
) {
    val downloaded = state.models.map { File(it.path).name }.toSet()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(route.repo, style = MaterialTheme.typography.titleSmall)
            route.catalog?.let { catalog ->
                Text(
                    "${catalog.family} · ${catalog.quantization} · ${bytes(catalog.size)} · ${catalog.context} tok",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                BackendPills(catalog.backendSet)
            }
        }
        if (state.repoFiles.isEmpty() && state.busy == null) {
            item { Text("No main GGUF file in this repo.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(state.repoFiles, key = { it.path }) { file ->
            FileCard(
                file = file,
                catalog = route.catalog,
                preview = state.previews[file.path],
                downloaded = file.fileName in downloaded,
                onCheck = { onCheck(file) },
                onDownload = { onDownload(file) },
            )
        }
    }
}

@Composable
private fun FileCard(
    file: HfFile,
    catalog: CatalogModel?,
    preview: PreviewState?,
    downloaded: Boolean,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
) {
    val info = (preview as? PreviewState.Ready)?.info
    val unsupported = info != null && (info.support == ModelSupport.UNSUPPORTED || info.backends.isEmpty())
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(file.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${catalog?.quantization ?: file.quantization ?: "GGUF"} · ${bytes(catalog?.size ?: file.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            when {
                catalog != null -> {
                    Text(
                        "${catalog.family} · ${catalog.context} tok context",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    BackendPills(catalog.backendSet)
                }
                preview is PreviewState.Checking -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text("Checking the header…", style = MaterialTheme.typography.labelSmall)
                    }
                }
                preview is PreviewState.Failed -> {
                    Text(preview.message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onCheck) { Text("Retry check") }
                }
                preview is PreviewState.Ready -> {
                    Text(
                        "${preview.info.family} · ${preview.info.quantization} · ${preview.info.contextLength} tok",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    BackendPills(preview.info.backends)
                    if (preview.info.note != null) {
                        Text(preview.info.note, style = MaterialTheme.typography.labelSmall)
                    }
                }
                else -> {
                    TextButton(onClick = onCheck) { Text("Check header") }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (downloaded) {
                    OutlinedButton(onClick = {}, enabled = false) { Text("Downloaded") }
                } else {
                    Button(onClick = onDownload, enabled = !unsupported) { Text("Download") }
                }
                Spacer(Modifier.width(8.dp))
                if (unsupported) {
                    Text("Not supported", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun BackendPills(backends: Set<Backend>) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Backend.entries.filter { it in backends }.forEach { backend ->
            Text(
                backend.label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(text, style = MaterialTheme.typography.titleSmall)
        HorizontalDivider(Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun TokenDialog(
    current: String?,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(current) { mutableStateOf(current.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hugging Face token") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Only needed for gated models (Gemma and some others). It is stored encrypted " +
                        "on this phone and sent only to huggingface.co.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    placeholder = { Text("hf_…") },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = onClear) { Text("Clear") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun DeleteDialog(model: ModelEntity, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove ${model.name}?") },
        text = { Text("The model file is deleted. Conversations with it stay; pick another model to continue.") },
        confirmButton = {
            TextButton(
                onClick = onDelete,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun bytes(value: Long): String = when {
    value >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", value / (1024.0 * 1024 * 1024))
    value >= 1024L * 1024 -> String.format(Locale.US, "%.0f MB", value / (1024.0 * 1024))
    value >= 1024L -> String.format(Locale.US, "%.0f KB", value / 1024.0)
    else -> "$value B"
}

private fun compact(value: Long): String = when {
    value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.1fk", value / 1_000.0)
    else -> value.toString()
}
