package dev.aether.chatapp.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
import dev.aether.chatapp.core.models.catalog.CatalogModel
import dev.aether.chatapp.core.models.gguf.ModelSupport
import dev.aether.chatapp.core.models.hf.HfFile
import dev.aether.chatapp.core.models.hf.HfModel
import java.io.File
import java.util.Locale

/** The model library: the view model wired to [LibraryContent] and its dialogs. */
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
    LibraryContent(
        state = state,
        actions = LibraryActions(
            onBack = { if (home) onBack() else vm.home() },
            onToken = { showToken = true },
            onRefresh = vm::refresh,
            onFreeMemory = vm::freeMemory,
            onDismissNotice = vm::dismissNotice,
            onCatalog = vm::openCatalog,
            onSearchOpen = vm::openSearch,
            onImport = { importer.launch(arrayOf("*/*")) },
            onPause = vm::pause,
            onResume = vm::resume,
            onCancel = vm::cancel,
            onDelete = { deleteTarget = it },
            onAllowMobileData = vm::setAllowMobileData,
            onOpenCatalogModel = { model -> vm.openRepo(model.repo, model.revision, model.name, model) },
            onSearch = vm::search,
            onOpenSearchResult = { model -> vm.openRepo(model.id) },
            onCheck = vm::checkFile,
            onDownload = ::startDownload,
        ),
    )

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

data class LibraryActions(
    val onBack: () -> Unit = {},
    val onToken: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onFreeMemory: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
    val onCatalog: () -> Unit = {},
    val onSearchOpen: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onPause: (String) -> Unit = {},
    val onResume: (String) -> Unit = {},
    val onCancel: (String) -> Unit = {},
    val onDelete: (ModelEntity) -> Unit = {},
    val onAllowMobileData: (Boolean) -> Unit = {},
    val onOpenCatalogModel: (CatalogModel) -> Unit = {},
    val onSearch: (String) -> Unit = {},
    val onOpenSearchResult: (HfModel) -> Unit = {},
    val onCheck: (HfFile) -> Unit = {},
    val onDownload: (HfFile) -> Unit = {},
)

@Composable
fun LibraryContent(state: LibraryUiState, actions: LibraryActions, fileExists: (String) -> Boolean = { File(it).exists() }) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { LibraryBar(state, actions) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            state.notice?.let { notice ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(notice, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = actions.onDismissNotice) { Icon(Icons.Rounded.Close, "Dismiss", Modifier.size(18.dp)) }
                }
            }
            if (state.busy != null || state.importProgress != null) {
                val fraction = state.importProgress?.let { (done, total) ->
                    if (total != null && total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    state.busy?.let { Text(it, style = MetaText, modifier = Modifier.padding(top = 4.dp)) }
                }
            }
            Box(Modifier.weight(1f).windowInsetsPadding(WindowInsets.navigationBars)) {
                when (val route = state.route) {
                    LibraryRoute.Home -> HomeContent(state, actions, fileExists)
                    LibraryRoute.Catalog -> CatalogContent(state, actions.onOpenCatalogModel)
                    LibraryRoute.Search -> SearchContent(state, actions.onSearch, actions.onOpenSearchResult)
                    is LibraryRoute.Repo -> RepoContent(state, route, actions.onCheck, actions.onDownload)
                }
            }
        }
    }
}

@Composable
private fun LibraryBar(state: LibraryUiState, actions: LibraryActions) {
    var menu by remember { mutableStateOf(false) }
    val title = when (val route = state.route) {
        LibraryRoute.Home -> "Models"
        LibraryRoute.Catalog -> "Catalog"
        LibraryRoute.Search -> "Search Hugging Face"
        is LibraryRoute.Repo -> route.title
    }
    Surface(color = MaterialTheme.colorScheme.background) {
        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val route = state.route
                if (route is LibraryRoute.Repo) {
                    Text("${route.repo} @ ${route.revision?.take(8) ?: "main"}", style = MetaText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (state.route == LibraryRoute.Home) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(if (state.token == null) "Hugging Face token" else "Hugging Face token (set)") },
                            leadingIcon = { Icon(Icons.Outlined.Key, null) },
                            onClick = {
                                menu = false
                                actions.onToken()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Rescan files") },
                            leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                            onClick = {
                                menu = false
                                actions.onRefresh()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Free model memory") },
                            leadingIcon = { Icon(Icons.Outlined.Memory, null) },
                            onClick = {
                                menu = false
                                actions.onFreeMemory()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeContent(state: LibraryUiState, actions: LibraryActions, fileExists: (String) -> Boolean) {
    val active = state.downloads.filter { DownloadState.active(it.state) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SourceTile(Icons.Outlined.Verified, "Catalog", "Recommended", Modifier.weight(1f), actions.onCatalog)
                SourceTile(Icons.Outlined.Search, "Search", "Hugging Face", Modifier.weight(1f), actions.onSearchOpen)
                SourceTile(Icons.Outlined.FileOpen, "Import", "From files", Modifier.weight(1f), actions.onImport)
            }
        }
        if (active.isNotEmpty()) {
            item { SectionTitle("Downloading") }
            items(active, key = { it.id }) { download ->
                DownloadRow(
                    download = download,
                    onPause = { actions.onPause(download.id) },
                    onResume = { actions.onResume(download.id) },
                    onCancel = { actions.onCancel(download.id) },
                )
            }
        }
        item { SectionTitle("On this phone") }
        if (state.models.isEmpty()) {
            item {
                Text(
                    "No models yet. Start with the catalog: Qwen2.5 0.5B is small and quick.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
        items(state.models, key = { it.id }) { model ->
            ModelRow(model, fileExists(model.path)) { actions.onDelete(model) }
        }
        item { StorageSummary(state.disk) }
        item {
            SwitchRow(
                "Download on mobile data",
                "Off: downloads wait for Wi-Fi.",
                state.allowMobileData,
                actions.onAllowMobileData,
            )
        }
    }
}

@Composable
private fun SourceTile(icon: ImageVector, title: String, detail: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.labelLarge)
        Text(detail, style = MetaText, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(14.dp),
    ) { content() }
}

@Composable
private fun StorageSummary(disk: DiskInfo?) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text("Storage", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        if (disk == null) {
            Text("…", style = MetaText)
        } else {
            val total = (disk.freeBytes + disk.usedBytes).coerceAtLeast(1)
            LinearProgressIndicator(
                progress = { disk.usedBytes.toFloat() / total },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                drawStopIndicator = {},
            )
            Spacer(Modifier.height(6.dp))
            Text("${bytesLabel(disk.usedBytes)} in models · ${bytesLabel(disk.freeBytes)} free", style = MetaText)
        }
    }
}

@Composable
private fun DownloadRow(download: DownloadEntity, onPause: () -> Unit, onResume: () -> Unit, onCancel: () -> Unit) {
    Card {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(download.file, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val failed = download.state == DownloadState.FAILED
                    Text(
                        when (download.state) {
                            DownloadState.QUEUED -> "Waiting to start"
                            DownloadState.DOWNLOADING -> "${bytesLabel(download.bytesDone)} of ${bytesLabel(download.sizeBytes)}"
                            DownloadState.PAUSED -> "Paused at ${bytesLabel(download.bytesDone)} of ${bytesLabel(download.sizeBytes)}"
                            DownloadState.FAILED -> download.error ?: "Failed"
                            else -> download.state
                        },
                        style = MetaText,
                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
                when (download.state) {
                    DownloadState.DOWNLOADING, DownloadState.QUEUED ->
                        IconButton(onClick = onPause) { Icon(Icons.Rounded.Pause, "Pause") }
                    DownloadState.PAUSED, DownloadState.FAILED ->
                        IconButton(onClick = onResume) { Icon(Icons.Rounded.PlayArrow, "Resume") }
                }
                IconButton(onClick = onCancel) { Icon(Icons.Rounded.Close, "Cancel") }
            }
            val fraction = if (download.sizeBytes > 0) (download.bytesDone.toFloat() / download.sizeBytes).coerceIn(0f, 1f) else null
            Spacer(Modifier.height(8.dp))
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)),
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    drawStopIndicator = {},
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ModelRow(model: ModelEntity, fileExists: Boolean, onDelete: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(model.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "${model.family} · ${model.fileType} · ${bytesLabel(model.sizeBytes)}",
                    style = MetaText,
                )
                Spacer(Modifier.height(6.dp))
                BackendPills(model.backendSet)
                if (!fileExists) {
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.WarningAmber, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(4.dp))
                        Text("The file is missing", style = MetaText, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, "Remove", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CatalogContent(state: LibraryUiState, onOpen: (CatalogModel) -> Unit) {
    val downloaded = state.models.map { File(it.path).name }.toSet()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                "Each model here is pinned to a file the app has checked: it downloads with a verified hash and chats in its own template.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (state.catalog.isEmpty()) {
            item { Text("The catalog could not be loaded.", color = MaterialTheme.colorScheme.error) }
        }
        items(state.catalog, key = { it.id }) { model ->
            Card(onClick = { onOpen(model) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text("${model.quantization ?: model.file} · ${bytesLabel(model.size)}", style = MetaText)
                        model.notes?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                        }
                        Spacer(Modifier.height(6.dp))
                        BackendPills(model.backendSet)
                    }
                    if (model.file in downloaded) {
                        Text("On phone", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    } else {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchContent(state: LibraryUiState, onSearch: (String) -> Unit, onOpen: (HfModel) -> Unit) {
    var query by rememberSaveable { mutableStateOf(state.searchQuery) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text("Search GGUF models", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) onSearch(query) }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (state.searchDone && state.searchResults.isEmpty() && state.busy == null) {
            Text(
                "No GGUF models found.",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.searchResults, key = { it.id }) { model ->
                Card(onClick = { onOpen(model) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(model.id, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${compact(model.downloads)} downloads" + if (model.isGated) " · needs a token" else "",
                                style = MetaText,
                                color = if (model.isGated) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        route.catalog?.let { catalog ->
            item {
                Column(Modifier.padding(bottom = 4.dp)) {
                    catalog.notes?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    Text("${catalog.family} · up to ${catalog.context} tokens of context", style = MetaText)
                }
            }
        }
        if (state.repoFiles.isEmpty() && state.busy == null) {
            item { Text("No single-file GGUF model in this repository.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
    Card {
        Column {
            Text(file.fileName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${catalog?.quantization ?: file.quantization ?: "GGUF"} · ${bytesLabel(catalog?.size ?: file.sizeBytes)}", style = MetaText)
            Spacer(Modifier.height(8.dp))
            when {
                catalog != null -> BackendPills(catalog.backendSet)
                preview is PreviewState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Checking the file…", style = MetaText)
                }
                preview is PreviewState.Failed -> Column {
                    Text(preview.message, style = MetaText, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onCheck, contentPadding = PaddingValues(0.dp)) { Text("Try again") }
                }
                preview is PreviewState.Ready -> Column {
                    Text(
                        "${preview.info.family} · ${preview.info.quantization} · ${preview.info.contextLength} tokens · " +
                            when (preview.info.support) {
                                ModelSupport.SUPPORTED -> "supported"
                                ModelSupport.EXPERIMENTAL -> "experimental"
                                ModelSupport.UNSUPPORTED -> "not supported"
                            },
                        style = MetaText,
                    )
                    Spacer(Modifier.height(4.dp))
                    BackendPills(preview.info.backends)
                    preview.info.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
                }
                else -> TextButton(onClick = onCheck, contentPadding = PaddingValues(0.dp)) { Text("Check if it runs here") }
            }
            Spacer(Modifier.height(10.dp))
            when {
                downloaded -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("On this phone") }
                unsupported -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("Not supported") }
                else -> Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.CloudDownload, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Download")
                }
            }
        }
    }
}

@Composable
private fun TokenDialog(current: String?, onSave: (String) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit) {
    var text by remember(current) { mutableStateOf(current.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hugging Face token") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Only needed for gated models (Gemma and some others). It is stored encrypted " +
                        "on this phone and sent only to huggingface.co.",
                    style = MaterialTheme.typography.bodyMedium,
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
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Save") } },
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
        text = { Text("The model file (${bytesLabel(model.sizeBytes)}) is deleted. Chats with it stay; pick another model to continue them.") },
        confirmButton = {
            TextButton(
                onClick = onDelete,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Remove") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun compact(value: Long): String = when {
    value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.1fk", value / 1_000.0)
    else -> value.toString()
}
