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
import androidx.compose.ui.graphics.Color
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
import dev.aether.chatapp.core.data.NetworkKind
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.models.catalog.CatalogModel
import dev.aether.chatapp.core.models.gguf.ModelSupport
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.hf.Checked
import dev.aether.chatapp.core.models.hf.Fit
import dev.aether.chatapp.core.models.hf.GgufVariant
import dev.aether.chatapp.core.models.hf.Prediction
import dev.aether.chatapp.core.models.hf.Recommendation
import dev.aether.chatapp.core.models.hf.fitFor
import dev.aether.chatapp.core.models.hf.paramsLabel
import dev.aether.chatapp.core.models.hf.repoSupport
import dev.aether.chatapp.core.models.hf.runs
import dev.aether.chatapp.core.models.hf.speedFor
import dev.aether.chatapp.core.models.hf.HfModel
import java.io.File
import java.util.Locale
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import dev.aether.chatapp.core.models.hf.HfSort
import java.time.Duration
import java.time.Instant
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.automirrored.outlined.Chat

/** The model library: the view model wired to [LibraryContent] and its dialogs. */
@Composable
fun LibraryScreen(
    vm: LibraryViewModel = viewModel(),
    onBack: () -> Unit,
    onChatWith: (ModelEntity) -> Unit = {},
) {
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

    fun startDownload(variant: GgufVariant) {
        val action = { vm.download(variant) }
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
            onSearchSubmit = vm::submitSearch,
            onSearchSort = vm::setSearchSort,
            onSearchMore = vm::loadMoreSearch,
            onOpenSearchResult = { model -> vm.openRepo(model.id) },
            onCheck = vm::checkVariant,
            onDownload = ::startDownload,
            onChatWith = { variant -> vm.modelFor(variant)?.let(onChatWith) },
            onChatWithModel = onChatWith,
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
    /** The query as typed; the search waits for typing to pause. */
    val onSearch: (String) -> Unit = {},
    val onSearchSubmit: (String) -> Unit = {},
    val onSearchSort: (HfSort) -> Unit = {},
    val onSearchMore: () -> Unit = {},
    val onOpenSearchResult: (HfModel) -> Unit = {},
    val onCheck: (GgufVariant) -> Unit = {},
    val onDownload: (GgufVariant) -> Unit = {},
    val onChatWith: (GgufVariant) -> Unit = {},
    /** Starts a new chat with a model on the phone. */
    val onChatWithModel: (ModelEntity) -> Unit = {},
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
                    LibraryRoute.Search -> SearchContent(state, actions)
                    is LibraryRoute.Repo -> RepoContent(state, route, actions)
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
                    waiting = waitingLabel(state.allowMobileData, state.network),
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
            ModelRow(model, fileExists(model.path), onChat = { actions.onChatWithModel(model) }, onDelete = { actions.onDelete(model) })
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

/** What a download that has not started yet is waiting for. */
internal fun waitingLabel(allowMobileData: Boolean, network: NetworkKind): String = when {
    !allowMobileData && network != NetworkKind.UNMETERED -> "Waiting for Wi-Fi · or allow mobile data below"
    network == NetworkKind.NONE -> "Waiting for a connection"
    else -> "Starting…"
}

@Composable
private fun DownloadRow(download: DownloadEntity, waiting: String, onPause: () -> Unit, onResume: () -> Unit, onCancel: () -> Unit) {
    Card {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(download.file, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val failed = download.state == DownloadState.FAILED
                    Text(
                        when (download.state) {
                            DownloadState.QUEUED -> waiting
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
private fun ModelRow(model: ModelEntity, fileExists: Boolean, onChat: () -> Unit, onDelete: () -> Unit) {
    Card(onClick = if (fileExists) onChat else null) {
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
            if (fileExists) {
                FilledTonalButton(onClick = onChat, contentPadding = PaddingValues(horizontal = 14.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.Chat, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Chat")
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
private fun SearchContent(state: LibraryUiState, actions: LibraryActions) {
    var query by rememberSaveable { mutableStateOf(state.searchQuery) }
    val listState = rememberLazyListState()
    // Ask for the next page when the last few rows come into view.
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 4
        }
    }
    LaunchedEffect(nearEnd, state.searchNext) {
        if (nearEnd && state.searchNext != null) actions.onSearchMore()
    }
    // A new query or order starts at the top.
    LaunchedEffect(state.searchQuery, state.searchSort) { listState.scrollToItem(0) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                if (query.isEmpty()) {
                    Text("Search GGUF models", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                BasicTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        actions.onSearch(it)
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { actions.onSearchSubmit(query) }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = {
                    query = ""
                    actions.onSearchSubmit("")
                }) { Icon(Icons.Rounded.Close, "Clear", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HfSort.entries.forEach { sort ->
                FilterChip(
                    selected = state.searchSort == sort,
                    onClick = { actions.onSearchSort(sort) },
                    label = { Text(sort.label) },
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(4.dp).padding(horizontal = 16.dp)) {
            if (state.searchLoading && state.searchResults.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "caption") {
                val caption = when {
                    state.searchResults.isEmpty() && state.searchLoading -> "Searching Hugging Face…"
                    state.searchResults.isEmpty() && state.searchDone ->
                        if (state.searchHidden > 0) "No models the app can run yet. $ENGINE_RUNS" else "No GGUF chat models found."
                    state.searchQuery.isEmpty() && state.searchSort == HfSort.RELEVANCE -> "Trending chat models the app can run"
                    else -> null
                }
                caption?.let { Text(it, style = MetaText, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) }
            }
            items(state.searchResults, key = { it.id }) { model ->
                SearchRow(model, onClick = { actions.onOpenSearchResult(model) })
            }
            if (state.searchResults.isNotEmpty()) {
                item(key = "footer") {
                    val footer = when {
                        state.searchLoading -> "Loading more…"
                        state.searchNext != null -> null
                        state.searchHidden > 0 ->
                            "${state.searchHidden} more ${if (state.searchHidden == 1) "result was" else "results were"} left out: models the app cannot run yet. $ENGINE_RUNS"
                        else -> "End of results."
                    }
                    footer?.let { Text(it, style = MetaText, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) }
                }
            }
        }
    }
}

@Composable
private fun SearchRow(model: HfModel, onClick: () -> Unit) {
    val support = repoSupport(model.gguf, model.id)
    Card(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (model.author.isNotEmpty()) {
                    Text(model.author, style = MetaText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(model.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val facts = listOfNotNull(
                    model.gguf?.architecture?.let(GgufReader::familyLabel),
                    paramsLabel(model.gguf?.total),
                    "↓ ${compact(model.downloads)}",
                    "♥ ${compact(model.likes)}",
                    timeAgo(model.lastModified),
                )
                Text(facts.joinToString(" · "), style = MetaText)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SupportChip(support.support)
                    if (model.isGated) {
                        Spacer(Modifier.width(6.dp))
                        Chip("Needs a token", MaterialTheme.colorScheme.error)
                    }
                }
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "3d ago" for an ISO-8601 instant; null when it does not parse. */
internal fun timeAgo(iso: String?, now: Instant = Instant.now()): String? {
    val then = iso?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
    val minutes = Duration.between(then, now).toMinutes().coerceAtLeast(0)
    return when {
        minutes < 60 -> "${minutes}m ago"
        minutes < 60 * 24 -> "${minutes / 60}h ago"
        minutes < 60 * 24 * 30 -> "${minutes / (60 * 24)}d ago"
        minutes < 60 * 24 * 365 -> "${minutes / (60 * 24 * 30)}mo ago"
        else -> "${minutes / (60 * 24 * 365)}y ago"
    }
}

/** A small tinted label. */
@Composable
private fun Chip(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun SupportChip(support: ModelSupport) {
    val scheme = MaterialTheme.colorScheme
    when {
        support == ModelSupport.SUPPORTED -> Chip("Supported", scheme.primary)
        support == ModelSupport.EXPERIMENTAL -> Chip("Experimental", scheme.tertiary)
        else -> Chip("Not supported", scheme.error)
    }
}

@Composable
private fun RepoContent(state: LibraryUiState, route: LibraryRoute.Repo, actions: LibraryActions) {
    val downloaded = state.models.map { File(it.path).name }.toSet()
    val downloading = state.downloads.filter { DownloadState.inProgress(it.state) }.map { File(it.file).name }.toSet()
    val recommendation = state.recommendation
    val checked = state.checked
    fun row(variant: GgufVariant): VariantStatus = VariantStatus(
        variant = variant,
        preview = state.previews[variant.key],
        checked = checked[variant.key],
        catalog = route.catalog,
        downloaded = variant.file.fileName in downloaded,
        downloading = variant.file.fileName in downloading,
        totalRam = state.totalRamBytes,
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { RepoHeader(state, route) }
        val shown = state.shown
        val hidden = state.variants - shown.toSet()
        if (shown.isEmpty() && state.busy == null) {
            item {
                Text(
                    if (state.variants.isEmpty()) "No GGUF files in this repository." else "None of this repository's files can run in the app yet.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (route.catalog == null && shown.isNotEmpty()) {
            item {
                RecommendedCard(
                    recommendation = recommendation,
                    status = recommendation.recommended?.let(::row),
                    checking = recommendation.toCheck.any { state.previews[it.key] is PreviewState.Checking },
                    actions = actions,
                )
            }
            item {
                Column(Modifier.padding(top = 8.dp)) {
                    SectionTitle("Variants (${shown.size})")
                    Text(
                        "Larger files keep more of the original quality but need more memory and reply slower. " +
                            "\"Likely runs\" is read from the file name; a check reads the file's header (a few MB) to be sure.",
                        style = MetaText,
                    )
                }
            }
        }
        items(shown, key = { it.key }) { variant ->
            val tag = when (variant) {
                recommendation.recommended -> "Recommended"
                recommendation.bestQuality -> "Best quality that fits"
                recommendation.smallest -> "Smallest"
                else -> null
            }
            VariantCard(row(variant), tag, actions)
        }
        if (hidden.isNotEmpty()) {
            item { HiddenVariants(hidden) }
        }
    }
}

/** What was left out of the list, so a missing Q5_K_M or IQ4_XS is not a mystery. */
@Composable
private fun HiddenVariants(hidden: List<GgufVariant>) {
    val split = hidden.filter { it.isSplit }
    val formats = (hidden - split.toSet()).map { it.label ?: it.file.fileName }
    val text = buildList {
        if (formats.isNotEmpty()) add("${formats.joinToString(", ")}: formats the app cannot run yet.")
        if (split.isNotEmpty()) {
            add("${split.joinToString(", ") { it.label ?: it.file.fileName }}: split into several files; the app loads single files.")
        }
    }.joinToString(" ")
    Text(
        "Not shown (${hidden.size}). $text",
        style = MetaText,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
    )
}

private const val ENGINE_RUNS = "It runs Qwen2.5, SmolLM2, LFM3, Gemma 4 and Qwen3.5 models."


@Composable
private fun RepoHeader(state: LibraryUiState, route: LibraryRoute.Repo) {
    val catalog = route.catalog
    Column(Modifier.padding(bottom = 4.dp)) {
        if (catalog != null) {
            catalog.notes?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text("${catalog.family} · up to ${catalog.context} tokens of context", style = MetaText)
            return@Column
        }
        val info = state.repoInfo ?: return@Column
        val gguf = info.gguf
        val facts = listOfNotNull(
            gguf?.architecture?.let(GgufReader::familyLabel),
            paramsLabel(gguf?.total)?.let { "$it parameters" },
            gguf?.contextLength?.let { "$it tokens of context" },
        )
        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        Text(
            listOfNotNull(
                "${compact(info.downloads)} downloads",
                "${compact(info.likes)} likes",
                info.cardData?.base?.let { "from $it" },
            ).joinToString(" · "),
            style = MetaText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val support = repoSupport(gguf, info.id)
        Spacer(Modifier.height(6.dp))
        if (gguf?.architecture != null) SupportChip(support.support)
        support.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        if (info.isGated && state.token == null) {
            Text(
                "This model is gated: accept its terms on huggingface.co and add a token (⋮ menu) to download it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (state.totalRamBytes > 0) {
            Text("This phone has ${bytesLabel(state.totalRamBytes)} of memory.", style = MetaText, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Everything a variant's card shows, worked out once. */
private class VariantStatus(
    val variant: GgufVariant,
    val preview: PreviewState?,
    checked: Checked?,
    val catalog: CatalogModel?,
    val downloaded: Boolean,
    val downloading: Boolean,
    totalRam: Long,
) {
    val info = variant.info
    val size = catalog?.size ?: variant.sizeBytes
    val fit = fitFor(size, totalRam)
    val speed = speedFor(size)
    val prediction = if (catalog != null) Prediction.LIKELY else variant.runs(checked)
    val verified = catalog != null || checked == Checked.RUNS
    val reason: String? = when {
        variant.isSplit -> "Split into ${variant.files.size} files; the app loads single-file models only."
        preview is PreviewState.Ready && !preview.runs -> preview.info.note ?: "The engine cannot run this file."
        else -> info?.reason?.takeIf { prediction == Prediction.WONT_RUN }
    }
}

@Composable
private fun RecommendedCard(recommendation: Recommendation, status: VariantStatus?, checking: Boolean, actions: LibraryActions) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(scheme.primaryContainer.copy(alpha = 0.55f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Verified, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Recommended for this phone", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
        }
        Spacer(Modifier.height(8.dp))
        if (status == null) {
            Text(
                if (checking) "Checking which variants run…" else "None of the variants here fits this phone and runs on the engine.",
                style = MaterialTheme.typography.bodyMedium,
            )
            return@Column
        }
        Text(status.variant.label ?: status.variant.file.fileName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(variantFacts(status), style = MetaText)
        recommendation.why?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(6.dp))
        StatusLine(status)
        Spacer(Modifier.height(10.dp))
        VariantButton(status, actions, primary = true)
    }
}

@Composable
private fun VariantCard(status: VariantStatus, tag: String?, actions: LibraryActions) {
    val variant = status.variant
    val dim = status.prediction == Prediction.WONT_RUN
    Card {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    variant.label ?: variant.file.fileName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                tag?.let {
                    Spacer(Modifier.width(8.dp))
                    Chip(it, MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.weight(1f))
                status.info?.let { QualityDots(it.quality) }
            }
            status.info?.let { Text(it.qualityText, style = MaterialTheme.typography.bodySmall) }
            Text(variantFacts(status), style = MetaText)
            if (variant.label == null || variant.isSplit) {
                Text(variant.file.path, style = MetaText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            StatusLine(status)
            if (!dim || status.downloaded) {
                Spacer(Modifier.height(8.dp))
                VariantButton(status, actions, primary = false)
            }
        }
    }
}

private fun variantFacts(status: VariantStatus): String {
    val fit = when (status.fit) {
        Fit.COMFORTABLE -> "fits well"
        Fit.TIGHT -> "tight fit"
        Fit.TOO_LARGE -> "too large for this phone"
    }
    val bits = status.info?.bits?.let { if (it >= 16) null else "≈${String.format(Locale.US, "%.1f", it)} bits" }
    return listOfNotNull(bytesLabel(status.size), bits, fit, "${status.speed.label.lowercase()} replies").joinToString(" · ")
}

/** Quality, 1 to 5 filled dots. */
@Composable
private fun QualityDots(quality: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(5) { i ->
            Box(
                Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (i < quality) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant,
                    ),
            )
        }
    }
}

@Composable
private fun StatusLine(status: VariantStatus) {
    val scheme = MaterialTheme.colorScheme
    val preview = status.preview
    when {
        preview is PreviewState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("Checking the file…", style = MetaText)
        }
        status.reason != null -> Row(verticalAlignment = Alignment.Top) {
            Chip(if (status.verified || preview is PreviewState.Ready) "Doesn't run" else "Won't run", scheme.error)
            Spacer(Modifier.width(6.dp))
            Text(status.reason, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        preview is PreviewState.Ready -> Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip("Checked: runs", scheme.primary)
                Spacer(Modifier.width(6.dp))
                BackendPills(preview.info.backends)
            }
            preview.info.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        }
        status.catalog != null -> Row(verticalAlignment = Alignment.CenterVertically) {
            Chip("Checked: runs", scheme.primary)
            Spacer(Modifier.width(6.dp))
            BackendPills(status.catalog.backendSet)
        }
        preview is PreviewState.Failed -> Text("Could not check: ${preview.message}", style = MetaText, color = scheme.error)
        status.prediction == Prediction.LIKELY -> Chip("Likely runs", scheme.secondary)
        else -> Chip("Unknown until checked", scheme.onSurfaceVariant)
    }
}

@Composable
private fun VariantButton(status: VariantStatus, actions: LibraryActions, primary: Boolean) {
    val variant = status.variant
    val unchecked = status.catalog == null && status.preview !is PreviewState.Ready && status.preview !is PreviewState.Checking
    when {
        status.downloaded -> Button(onClick = { actions.onChatWith(variant) }, modifier = Modifier.fillMaxWidth()) {
            Text("Chat with it")
        }
        status.downloading -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("Downloading…") }
        status.prediction == Prediction.WONT_RUN -> {}
        else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (unchecked && !primary) {
                OutlinedButton(onClick = { actions.onCheck(variant) }, modifier = Modifier.weight(1f)) { Text("Check") }
            }
            val download: @Composable () -> Unit = {
                Icon(Icons.Outlined.CloudDownload, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (primary) "Download ${bytesLabel(status.size)}" else "Download")
            }
            if (primary) {
                Button(onClick = { actions.onDownload(variant) }, modifier = Modifier.weight(1f)) { download() }
            } else {
                OutlinedButton(onClick = { actions.onDownload(variant) }, modifier = Modifier.weight(1f)) { download() }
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
