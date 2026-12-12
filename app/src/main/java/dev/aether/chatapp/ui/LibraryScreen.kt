package dev.aether.chatapp.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.models.catalog.CatalogModel
import dev.aether.chatapp.core.models.hf.GgufVariant
import dev.aether.chatapp.core.models.hf.HfModel
import java.io.File
import dev.aether.chatapp.core.models.hf.HfSort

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
            onBuildPack = vm::buildPack,
            onGetPredictor = { model ->
                if (vm.predictorEntry(model) != null) vm.getPredictor(model) else importer.launch(arrayOf("*/*"))
            },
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
            companionBytes = state.experts[model.id]?.bytes ?: 0,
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
    /** Tries a failed expert pack again. */
    val onBuildPack: (ModelEntity) -> Unit = {},
    /** Downloads a missing predictor, or asks for the file when the catalog has none for the model. */
    val onGetPredictor: (ModelEntity) -> Unit = {},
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
private fun DeleteDialog(model: ModelEntity, companionBytes: Long, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove ${model.name}?") },
        text = {
            val files = if (companionBytes > 0) {
                "The model, its expert pack and its predictor (${bytesLabel(model.sizeBytes + companionBytes)}) are deleted."
            } else {
                "The model file (${bytesLabel(model.sizeBytes)}) is deleted."
            }
            Text("$files Chats with it stay; pick another model to continue them.")
        },
        confirmButton = {
            TextButton(
                onClick = onDelete,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Remove") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
