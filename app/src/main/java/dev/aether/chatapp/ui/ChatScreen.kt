package dev.aether.chatapp.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Eject
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.chat.conversationAsMarkdown
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.EngineState
import dev.aether.chatapp.core.engine.LiveReply
import androidx.compose.material.icons.outlined.Insights

/** The chat: the view model wired to [ChatContent] and its sheets and dialogs. */
@Composable
fun ChatScreen(
    conversationId: Long,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenLibrary: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as AetherChatApp
    val factory = remember(conversationId) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ChatViewModel(app, conversationId) as T
        }
    }
    val vm: ChatViewModel = viewModel(key = "chat-$conversationId", factory = factory)
    val state by vm.state.collectAsStateWithLifecycle()
    val engineState by vm.engineState.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()

    // With the screen off the phone slows the CPU to a crawl (X0: 0.55 tok/s
    // in place of 16): a mixture-of-experts reply keeps it on.
    val view = LocalView.current
    val keepOn = state.streaming && state.hasExperts
    DisposableEffect(keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }

    var showModels by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var actionMessage by remember { mutableStateOf<UiMessage?>(null) }
    var editTarget by remember { mutableStateOf<UiMessage?>(null) }
    var input by rememberSaveable(conversationId) { mutableStateOf("") }

    fun leave(block: () -> Unit) {
        if (state.streaming) vm.stop()
        block()
    }

    fun copy(message: UiMessage) {
        app.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("message", message.content))
        Toast.makeText(app, "Copied", Toast.LENGTH_SHORT).show()
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.attach(uri)
    }

    fun share() {
        val text = conversationAsMarkdown(state.title, state.systemPrompt, state.messages)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, state.title.ifBlank { "Chat" })
            .putExtra(Intent.EXTRA_TEXT, text)
        // A very long chat can be over the size an intent may carry.
        runCatching { context.startActivity(Intent.createChooser(send, "Share chat")) }
            .onFailure { Toast.makeText(app, "This chat is too long to share as text", Toast.LENGTH_LONG).show() }
    }

    ChatContent(
        state = state,
        engineState = engineState,
        live = live,
        input = input,
        actions = ChatActions(
            onInput = { input = it },
            onSend = {
                vm.send(input)
                if (vm.state.value.streaming) input = ""
            },
            onSuggestion = vm::send,
            onStop = vm::stop,
            onDismissNotice = vm::dismissNotice,
            onOpenDrawer = { leave(onOpenDrawer) },
            onNewChat = { leave(onNewChat) },
            onOpenModels = { showModels = true },
            onGetModel = { leave(onOpenLibrary) },
            onSettings = { showSettings = true },
            onMeasure = vm::benchmark,
            onUnload = vm::unloadModel,
            onShowStats = vm::setShowStats,
            onMinimizeStats = vm::setStatsMinimized,
            onAbout = { showAbout = true },
            onShare = ::share,
            onCopy = ::copy,
            onRegenerate = vm::regenerate,
            onMessageMenu = { actionMessage = it },
            onToggleWebSearch = vm::setWebSearch,
            onToggleAgent = vm::setAgent,
            onAcceptChange = vm::acceptChange,
            onRejectChange = vm::rejectChange,
            onAllowSearch = vm::allowSearch,
            onDenySearch = vm::denySearch,
            onAttach = { pickFile.launch(arrayOf("*/*")) },
            onRemovePending = vm::removePending,
        ),
    )

    if (showModels) {
        ModelSheet(
            models = state.models,
            selected = state.model,
            backend = state.settings?.backend,
            enabled = !state.streaming,
            onPick = vm::selectModel,
            onBackend = vm::setBackend,
            onManage = {
                showModels = false
                leave(onOpenLibrary)
            },
            onDismiss = { showModels = false },
        )
    }
    if (showSettings) {
        val model = state.model
        val settings = state.settings
        if (model != null && settings != null) {
            ChatSettingsScreen(
                model = model,
                settings = settings,
                systemPrompt = state.systemPrompt,
                hasExperts = state.hasExperts,
                onSave = { updated, prompt ->
                    vm.saveSettings(updated, prompt)
                    showSettings = false
                },
                onDismiss = { showSettings = false },
            )
        } else {
            showSettings = false
        }
    }
    if (showAbout) AboutDialog { showAbout = false }
    actionMessage?.let { message ->
        MessageActionsSheet(
            message = message,
            streaming = state.streaming,
            onCopy = {
                copy(message)
                actionMessage = null
            },
            onEdit = {
                actionMessage = null
                editTarget = message
            },
            onRegenerate = {
                actionMessage = null
                vm.regenerate(message.id)
            },
            onDelete = {
                actionMessage = null
                vm.deleteMessage(message.id)
            },
            onDismiss = { actionMessage = null },
        )
    }
    editTarget?.let { message ->
        EditMessageDialog(
            original = message.content,
            onSave = { text ->
                vm.editMessage(message.id, text)
                editTarget = null
            },
            onDismiss = { editTarget = null },
        )
    }
    state.benchmark?.let { results ->
        BenchmarkDialog(results = results, onDismiss = vm::dismissBenchmark)
    }
}

/** Everything the chat can ask of its owner; the screen itself holds no logic. */
data class ChatActions(
    val onInput: (String) -> Unit = {},
    val onSend: () -> Unit = {},
    val onSuggestion: (String) -> Unit = {},
    val onStop: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
    val onOpenDrawer: () -> Unit = {},
    val onNewChat: () -> Unit = {},
    val onOpenModels: () -> Unit = {},
    val onGetModel: () -> Unit = {},
    val onSettings: () -> Unit = {},
    val onMeasure: () -> Unit = {},
    val onUnload: () -> Unit = {},
    val onAbout: () -> Unit = {},
    val onShowStats: (Boolean) -> Unit = {},
    val onMinimizeStats: (Boolean) -> Unit = {},
    val onShare: () -> Unit = {},
    val onCopy: (UiMessage) -> Unit = {},
    val onRegenerate: (Long) -> Unit = {},
    val onMessageMenu: (UiMessage) -> Unit = {},
    val onToggleWebSearch: (Boolean) -> Unit = {},
    val onToggleAgent: (Boolean) -> Unit = {},
    val onAcceptChange: () -> Unit = {},
    val onRejectChange: () -> Unit = {},
    val onAllowSearch: () -> Unit = {},
    val onDenySearch: () -> Unit = {},
    val onAttach: () -> Unit = {},
    val onRemovePending: (String) -> Unit = {},
)

@Composable
fun ChatContent(state: ChatUiState, engineState: EngineState, input: String, actions: ChatActions, live: LiveReply? = null) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { ChatTopBar(state, engineState, actions) },
        bottomBar = { Composer(state, engineState, live, input, actions) },
    ) { padding ->
        if (state.messages.isEmpty()) {
            EmptyChat(
                model = state.model,
                hasModels = state.models.isNotEmpty(),
                onSuggestion = actions.onSuggestion,
                onGetModel = actions.onGetModel,
                onPickModel = actions.onOpenModels,
                modifier = Modifier.padding(padding).fillMaxSize(),
            )
        } else {
            MessageList(state, actions, Modifier.padding(padding).fillMaxSize(), engineState, live)
        }
    }
}

// --- Top bar ------------------------------------------------------------------

@Composable
private fun ChatTopBar(state: ChatUiState, engineState: EngineState, actions: ChatActions) {
    var menu by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.background) {
        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = actions.onOpenDrawer) { Icon(Icons.Rounded.Menu, "Chats") }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                ModelTitle(state, engineState, actions.onOpenModels)
            }
            IconButton(onClick = actions.onNewChat) { Icon(Icons.Outlined.EditNote, "New chat") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    val idle = !state.streaming && !state.benchmarkRunning
                    MenuItem("Chat settings", Icons.Outlined.Tune, state.model != null) {
                        menu = false
                        actions.onSettings()
                    }
                    MenuItem("Measure backends", Icons.Outlined.Speed, state.model != null && idle) {
                        menu = false
                        actions.onMeasure()
                    }
                    MenuItem("Unload model", Icons.Outlined.Eject, idle && engineState !is EngineState.Idle && engineState !is EngineState.Reserved) {
                        menu = false
                        actions.onUnload()
                    }
                    MenuItem("Share chat", Icons.Outlined.Share, idle && state.messages.isNotEmpty()) {
                        menu = false
                        actions.onShare()
                    }
                    MenuItem(if (state.showStats) "Hide stats" else "Show stats", Icons.Outlined.Insights, true) {
                        menu = false
                        actions.onShowStats(!state.showStats)
                    }
                    HorizontalDivider()
                    MenuItem("About", Icons.Outlined.Info, true) {
                        menu = false
                        actions.onAbout()
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuItem(label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(icon, null) },
        enabled = enabled,
        onClick = onClick,
    )
}

/** The model's name with the backend and engine state under it; a tap opens the model sheet. */
@Composable
private fun ModelTitle(state: ChatUiState, engineState: EngineState, onClick: () -> Unit) {
    val backend = state.settings?.backend?.let { name -> Backend.entries.firstOrNull { it.name == name }?.label } ?: "CPU"
    val (status, failed) = when (engineState) {
        is EngineState.Loading -> "Loading on ${engineState.backend.label}…" to false
        is EngineState.Ready -> "${engineState.info.backend.label} · ready" to false
        is EngineState.Generating -> {
            val last = state.messages.lastOrNull()
            val doing = when {
                last == null || last.content.isNotBlank() -> "writing"
                last.thinking.isNotBlank() -> "thinking"
                else -> "reading"
            }
            "${engineState.info.backend.label} · $doing" to false
        }
        is EngineState.Failed -> "Could not load" to true
        is EngineState.Reserved -> "${engineState.owner} is using the engine" to false
        EngineState.Idle -> backend to false
    }
    Column(
        Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = !state.streaming, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                state.model?.name ?: "Choose a model",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp),
            )
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.model != null) {
            Text(
                status,
                style = MetaText,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
