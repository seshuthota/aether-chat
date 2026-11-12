package dev.aether.chatapp.ui

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Eject
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.BuildConfig
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.MessageState
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.chat.conversationAsMarkdown
import dev.aether.chatapp.core.chat.formatStats
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.data.ModelSettingsEntity
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.EngineState
import dev.aether.chatapp.core.engine.LiveReply
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.material3.rememberModalBottomSheetState
import java.io.File
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.LinearProgressIndicator
import dev.aether.chatapp.core.chat.ChatStats
import kotlin.math.roundToLong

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
                if (input.isNotBlank()) {
                    vm.send(input)
                    input = ""
                }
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
            onAbout = { showAbout = true },
            onShare = ::share,
            onCopy = ::copy,
            onRegenerate = vm::regenerate,
            onMessageMenu = { actionMessage = it },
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
    val onShare: () -> Unit = {},
    val onCopy: (UiMessage) -> Unit = {},
    val onRegenerate: (Long) -> Unit = {},
    val onMessageMenu: (UiMessage) -> Unit = {},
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
            MessageList(state, actions, Modifier.padding(padding).fillMaxSize())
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
                    MenuItem("Unload model", Icons.Outlined.Eject, idle && engineState !is EngineState.Idle) {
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
        is EngineState.Generating -> "${engineState.info.backend.label} · writing" to false
        is EngineState.Failed -> "Could not load" to true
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

// --- Messages -----------------------------------------------------------------

@Composable
private fun MessageList(state: ChatUiState, actions: ChatActions, modifier: Modifier) {
    val listState = rememberLazyListState()
    val last = state.messages.lastOrNull()
    val topItems = if (state.trimmed) 1 else 0
    LaunchedEffect(state.messages.size, last?.content?.length) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(state.messages.size + topItems)
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (state.trimmed) {
            item {
                Text(
                    "Earlier messages no longer fit in the model's memory.",
                    style = MetaText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        items(state.messages, key = { it.id }) { message ->
            if (message.role == ChatRole.USER) {
                UserMessage(message, actions)
            } else {
                val isLast = message.id == last?.id
                AssistantMessage(message, isLast, state.streaming, actions)
            }
        }
        item(key = "bottom") { Spacer(Modifier.height(1.dp)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserMessage(message: UiMessage, actions: ChatActions) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Box(
            Modifier
                .padding(start = 48.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .combinedClickable(onClick = {}, onLongClick = { actions.onMessageMenu(message) })
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(message.content, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssistantMessage(message: UiMessage, isLast: Boolean, streaming: Boolean, actions: ChatActions) {
    var showStats by rememberSaveable(message.id) { mutableStateOf(false) }
    val writing = message.state == MessageState.STREAMING
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = {}, onLongClick = { actions.onMessageMenu(message) }),
    ) {
        if (message.content.isBlank() && writing) {
            ThinkingIndicator()
        } else if (message.state == MessageState.ERROR) {
            // Usually the error itself: paths and tensor names, whose
            // underscores Markdown would read as emphasis.
            Text(message.content, style = MaterialTheme.typography.bodyLarge)
        } else {
            MarkdownText(message.content)
        }
        when (message.state) {
            MessageState.STOPPED -> StatusNote("Stopped")
            MessageState.ERROR -> StatusNote("Something went wrong", error = true)
            else -> Unit
        }
        if (!writing) {
            Row(
                Modifier.padding(top = 4.dp).alpha(0.9f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallAction(Icons.Outlined.ContentCopy, "Copy") { actions.onCopy(message) }
                if (isLast && !streaming) {
                    SmallAction(Icons.Outlined.Refresh, "Regenerate") { actions.onRegenerate(message.id) }
                }
                if (message.stats != null) {
                    SmallAction(Icons.Outlined.Info, "Details") { showStats = !showStats }
                }
            }
            val stats = message.stats
            if (showStats && stats != null) {
                Text(
                    listOfNotNull(message.modelName, message.backend, formatStats(stats)).joinToString(" · "),
                    style = MetaText,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SmallAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(icon, label, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StatusNote(text: String, error: Boolean = false) {
    Text(
        text,
        style = MetaText,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}

/** Three dots that breathe while the model reads the prompt or reasons. */
@Composable
private fun ThinkingIndicator() {
    val transition = rememberInfiniteTransition(label = "thinking")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Restart),
        label = "phase",
    )
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.height(24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(3) { i ->
            val lit = (phase.toInt() == i)
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = if (lit) 0.9f else 0.3f)),
            )
        }
    }
}

// --- Empty chat ---------------------------------------------------------------

private val Suggestions = listOf(
    "Explain" to "how a rainbow forms, simply",
    "Write" to "a short poem about the sea",
    "Plan" to "a 20-minute home workout",
    "Help me" to "write a polite reminder email",
)

@Composable
private fun EmptyChat(
    model: ModelEntity?,
    hasModels: Boolean,
    onSuggestion: (String) -> Unit,
    onGetModel: () -> Unit,
    onPickModel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.height(24.dp))
        AetherMark(52.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            when {
                model != null -> "What can I help with?"
                hasModels -> "Pick a model to start"
                else -> "Welcome to Aether Chat"
            },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (model != null) {
                "${model.name} runs on this phone. Your conversation never leaves it."
            } else {
                "Chat with a language model that runs entirely on your phone. " +
                    "Download one to begin: the smallest takes about 400 MB."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        when {
            model != null -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Suggestions.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { (head, tail) ->
                            SuggestionCard(head, tail, Modifier.weight(1f)) { onSuggestion("$head $tail.") }
                        }
                    }
                }
            }
            hasModels -> Button(onClick = onPickModel) { Text("Choose a model") }
            else -> Button(onClick = onGetModel) { Text("Get a model") }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SuggestionCard(head: String, tail: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(head, style = MaterialTheme.typography.labelLarge)
        Text(tail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The app's mark: a ring with a small body in orbit. */
@Composable
fun AetherMark(size: Dp, modifier: Modifier = Modifier) {
    val ring = MaterialTheme.colorScheme.primary
    val core = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2
        val stroke = r * 0.14f
        drawCircle(ring, radius = r - stroke, style = Stroke(stroke))
        drawCircle(core, radius = r * 0.26f)
        val angle = Math.toRadians(-40.0)
        drawCircle(
            ring,
            radius = r * 0.16f,
            center = center + Offset(((r - stroke) * cos(angle)).toFloat(), ((r - stroke) * sin(angle)).toFloat()),
        )
    }
}

// --- Composer -----------------------------------------------------------------

@Composable
private fun Composer(state: ChatUiState, engineState: EngineState, live: LiveReply?, input: String, actions: ChatActions) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
    ) {
        state.notice?.let { notice ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(notice, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                IconButton(onClick = actions.onDismissNotice) {
                    Icon(Icons.Rounded.Close, "Dismiss", Modifier.size(18.dp))
                }
            }
        }
        if (state.showStats && state.model != null) StatsPanel(state, engineState, live)
        val canSend = input.isNotBlank() && state.model != null
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(26.dp))
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                if (input.isEmpty()) {
                    Text(
                        if (state.model == null) "Get a model to start" else "Message ${state.model.name}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = actions.onInput,
                    enabled = !state.streaming && state.model != null,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(6.dp))
            val streaming = state.streaming
            val enabled = streaming || canSend
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            streaming -> MaterialTheme.colorScheme.onSurface
                            canSend -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                    )
                    .clickable(enabled = enabled, onClick = if (streaming) actions.onStop else actions.onSend),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (streaming) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                    if (streaming) "Stop" else "Send",
                    tint = when {
                        streaming -> MaterialTheme.colorScheme.surface
                        canSend -> MaterialTheme.colorScheme.onPrimary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}


// --- Stats panel --------------------------------------------------------------

/**
 * The last reply's speed and size, the app's memory and how full the
 * context is: what a phone user tunes context length and backends by.
 */
@Composable
private fun StatsPanel(state: ChatUiState, engineState: EngineState, live: LiveReply?) {
    val last = state.messages.lastOrNull { it.role == ChatRole.ASSISTANT && it.stats != null }?.stats
    val info = when (engineState) {
        is EngineState.Ready -> engineState.info
        is EngineState.Generating -> engineState.info
        else -> null
    }
    val capacity = info?.contextLength ?: state.settings?.contextLength ?: 0
    val numbers = if (live != null) liveNumbers(live, state.livePromptTokens ?: 0) else last?.let(::finalNumbers)
    val used = numbers?.let { it.promptTokens + it.outTokens } ?: 0
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            StatColumn(
                if (live != null) "Speed · live" else "Speed",
                numbers?.decodeTokPerS?.let { "${oneDecimal(it)} tok/s" } ?: "–",
                listOfNotNull(
                    numbers?.ttftMs?.let { "TTFT $it ms" },
                    numbers?.prefillTokPerS?.let { "Prefill ${oneDecimal(it)} tok/s" },
                ),
                Modifier.weight(1.2f),
            )
            StatColumn(
                "Tokens",
                if (numbers != null) "${numbers.promptTokens} in / ${numbers.outTokens} out" else "–",
                listOfNotNull(
                    numbers?.let { "$used total" },
                    numbers?.reusedTokens?.takeIf { it > 0 }?.let { "$it reused" },
                ),
                Modifier.weight(1.2f),
            )
            StatColumn(
                "RAM",
                state.ramBytes?.let(::bytesLabel) ?: "–",
                listOfNotNull(
                    state.ramBytes?.takeIf { state.totalRamBytes > 0 }?.let { "${(it * 100 / state.totalRamBytes)}% of ${bytesLabel(state.totalRamBytes)}" },
                ),
                Modifier.weight(1f),
            )
        }
        if (capacity > 0) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Context", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                Text("$used / $capacity (${used * 100 / capacity}%)", style = MetaText)
            }
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { (used.toFloat() / capacity).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                drawStopIndicator = {},
            )
        }
    }
}

/** What the panel shows, from a finished reply or one being written. */
internal data class PanelNumbers(
    val promptTokens: Int,
    val outTokens: Int,
    val reusedTokens: Int?,
    val decodeTokPerS: Double?,
    val ttftMs: Long?,
    val prefillTokPerS: Double?,
)

internal fun finalNumbers(stats: ChatStats) = PanelNumbers(
    promptTokens = stats.reusedTokens + stats.prefillTokens,
    outTokens = stats.decodeTokens,
    reusedTokens = stats.reusedTokens,
    decodeTokPerS = stats.takeIf { it.decodeTokens > 0 && it.decodeMs > 0 }?.let { it.decodeTokens * 1000.0 / it.decodeMs },
    ttftMs = ttftMs(stats),
    prefillTokPerS = stats.takeIf { it.prefillTokens > 0 && it.prefillMs > 0 }?.let { it.prefillTokens * 1000.0 / it.prefillMs },
)

/**
 * While writing: speed over the tokens after the first (the first waits
 * on the prompt), TTFT once it came. Prefill speed needs the engine's
 * split of reused and new prompt tokens, so it waits for the end.
 */
internal fun liveNumbers(live: LiveReply, promptTokens: Int): PanelNumbers {
    val first = live.firstTokenNs
    val lastNs = live.lastTokenNs
    val speed = if (first != null && lastNs != null && live.tokens > 1 && lastNs > first) {
        (live.tokens - 1) * 1e9 / (lastNs - first)
    } else {
        null
    }
    return PanelNumbers(
        promptTokens = promptTokens,
        outTokens = live.tokens,
        reusedTokens = null,
        decodeTokPerS = speed,
        ttftMs = first?.let { (it - live.startedNs) / 1_000_000 },
        prefillTokPerS = null,
    )
}

@Composable
private fun StatColumn(label: String, value: String, details: List<String>, modifier: Modifier) {
    Column(modifier.padding(end = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        details.forEach { Text(it, style = MetaText, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** Time to the first token: the prompt, then one decode step. */
private fun ttftMs(stats: ChatStats): Long {
    val step = if (stats.decodeTokens > 0) stats.decodeMs / stats.decodeTokens else 0.0
    return (stats.prefillMs + step).roundToLong()
}

private fun oneDecimal(value: Double): String = String.format(Locale.US, "%.1f", value)

// --- Sheets and dialogs -------------------------------------------------------

/** Above this many models the picker offers a filter. */
private const val MODEL_FILTER_FROM = 6

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(
    models: List<ModelEntity>,
    selected: ModelEntity?,
    backend: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
    onBackend: (Backend) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        ModelSheetContent(models, selected, backend, enabled, onPick, onBackend, onManage)
    }
}

@Composable
fun ModelSheetContent(
    models: List<ModelEntity>,
    selected: ModelEntity?,
    backend: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
    onBackend: (Backend) -> Unit,
    onManage: () -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf("") }
    val shown = remember(models, filter) {
        val words = filter.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        models.filter { model ->
            val haystack = "${model.name} ${model.family} ${model.fileType} ${File(model.path).name}".lowercase()
            words.all { it in haystack }
        }
    }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Model", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (models.isNotEmpty()) Text("${models.size} on this phone", style = MetaText)
        }
        Spacer(Modifier.height(8.dp))
        if (models.isEmpty()) {
            Text("No models yet.", style = MaterialTheme.typography.bodyMedium)
        }
        if (models.size > MODEL_FILTER_FROM) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                    if (filter.isEmpty()) Text("Filter models", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    BasicTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (filter.isNotEmpty()) {
                    IconButton(onClick = { filter = "" }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Close, "Clear", Modifier.size(18.dp)) }
                }
            }
        }
        // The list scrolls on its own so the backend choice and the button stay in reach.
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(shown, key = { it.id }) { model ->
                val isSelected = model.id == selected?.id
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow)
                        .clickable(enabled = enabled) { onPick(model.id) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${model.family} · ${model.fileType} · ${bytesLabel(model.sizeBytes)}", style = MetaText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (isSelected) Icon(Icons.Rounded.Check, "Selected", tint = MaterialTheme.colorScheme.primary)
                }
            }
            if (shown.isEmpty() && models.isNotEmpty()) {
                item { Text("No model matches \"${filter.trim()}\".", style = MetaText, modifier = Modifier.padding(vertical = 8.dp)) }
            }
        }
        if (selected != null) {
            Spacer(Modifier.height(20.dp))
            Text("Runs on", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            val available = selected.backendSet
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Backend.entries.forEachIndexed { i, entry ->
                    SegmentedButton(
                        selected = (backend ?: Backend.CPU.name) == entry.name,
                        onClick = { onBackend(entry) },
                        enabled = enabled && entry in available,
                        shape = SegmentedButtonDefaults.itemShape(i, Backend.entries.size),
                    ) { Text(entry.label) }
                }
            }
            Text(
                "CPU is the fastest for most models on this phone. Measure backends in the ⋮ menu to compare.",
                style = MetaText,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        OutlinedButton(onClick = onManage, modifier = Modifier.fillMaxWidth()) { Text("Manage models") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageActionsSheet(
    message: UiMessage,
    streaming: Boolean,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onRegenerate: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(
                message.content.replace('\n', ' ').take(240),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            SheetAction(Icons.Outlined.ContentCopy, "Copy", onClick = onCopy)
            if (message.role == ChatRole.USER && !streaming) SheetAction(Icons.Outlined.Edit, "Edit", onClick = onEdit)
            if (message.role == ChatRole.ASSISTANT && !streaming) {
                SheetAction(Icons.Outlined.Refresh, "Regenerate", onClick = onRegenerate)
            }
            if (!streaming) SheetAction(Icons.Outlined.Delete, "Delete", error = true, onClick = onDelete)
        }
    }
}

@Composable
fun SheetAction(icon: ImageVector, label: String, error: Boolean = false, onClick: () -> Unit) {
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = color)
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

@Composable
private fun EditMessageDialog(original: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember(original) { mutableStateOf(original) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit message") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                maxLines = 8,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Send") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Per-model settings, full screen: the model, how it runs, how it answers. */
@Composable
private fun ChatSettingsScreen(
    model: ModelEntity,
    settings: ModelSettingsEntity,
    systemPrompt: String?,
    onSave: (ModelSettingsEntity, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val localContext = LocalContext.current
    val ramCap = remember(localContext) {
        val manager = localContext.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(info)
        if (info.totalMem >= 8L * 1024 * 1024 * 1024) 8192 else 4096
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ChatSettingsContent(model, settings, systemPrompt, ramCap, onSave, onDismiss)
    }
}

@Composable
fun ChatSettingsContent(
    model: ModelEntity,
    settings: ModelSettingsEntity,
    systemPrompt: String?,
    ramCap: Int,
    onSave: (ModelSettingsEntity, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var backend by remember(settings) { mutableStateOf(settings.backend) }
    var cores by remember(settings) { mutableStateOf(settings.cores) }
    var context by remember(settings) { mutableStateOf(settings.contextLength.toString()) }
    var prompt by remember(systemPrompt) { mutableStateOf(systemPrompt.orEmpty()) }
    var temperature by remember(settings) { mutableStateOf(settings.temperature.toString()) }
    var topP by remember(settings) { mutableStateOf(settings.topP.toString()) }
    var maxTokens by remember(settings) { mutableStateOf(settings.maxTokens.toString()) }
    var thinking by remember(settings) { mutableIntStateOf(settings.thinking) }
    var lookup by remember(settings) { mutableStateOf(settings.lookup > 0) }
    var familyDefaults by remember(settings) { mutableStateOf(settings.useFamilyDefaults) }
    var seed by remember(settings) { mutableStateOf(settings.fixedSeed?.toString().orEmpty()) }

    val sizeCap = if (model.sizeBytes > 2L * 1024 * 1024 * 1024) 4096 else 8192
    val maxContext = minOf(model.contextLength.takeIf { it > 0 } ?: 4096, ramCap, sizeCap)
    val contextValue = context.toIntOrNull()
    val maxTokensValue = maxTokens.toIntOrNull()
    val temperatureValue = temperature.toFloatOrNull()
    val topPValue = topP.toFloatOrNull()
    val seedValue = seed.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()
    val seedOk = seed.isBlank() || seedValue != null
    val valid = contextValue != null && contextValue in 128..maxContext &&
        maxTokensValue != null && maxTokensValue in 1..contextValue &&
        temperatureValue != null && temperatureValue in 0f..2f &&
        topPValue != null && topPValue in 0f..1f &&
        seedOk && cores.isNotBlank()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars))) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Text("Chat settings", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(
                    enabled = valid,
                    onClick = {
                        onSave(
                            settings.copy(
                                backend = backend,
                                cores = cores.trim(),
                                contextLength = contextValue!!,
                                systemPrompt = prompt.trim().takeIf { it.isNotEmpty() },
                                temperature = temperatureValue ?: settings.temperature,
                                topP = topPValue ?: settings.topP,
                                maxTokens = maxTokensValue!!,
                                thinking = thinking,
                                lookup = if (lookup) 3 else 0,
                                useFamilyDefaults = familyDefaults,
                                fixedSeed = seedValue,
                            ),
                            prompt.trim().takeIf { it.isNotEmpty() },
                        )
                    },
                ) { Text("Save") }
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(16.dp),
                ) {
                    Text(model.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${model.family} · ${model.fileType} · ${bytesLabel(model.sizeBytes)} · up to ${model.contextLength} tokens",
                        style = MetaText,
                    )
                }

                SectionTitle("How it runs")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Backend.entries.forEachIndexed { i, entry ->
                        SegmentedButton(
                            selected = backend == entry.name,
                            onClick = { backend = entry.name },
                            shape = SegmentedButtonDefaults.itemShape(i, Backend.entries.size),
                        ) { Text(entry.label) }
                    }
                }
                OutlinedTextField(
                    value = cores,
                    onValueChange = { cores = it },
                    label = { Text("CPU cores") },
                    supportingText = { Text("2-7 uses the six fast cores of a Snapdragon 8 Elite.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = context,
                    onValueChange = { context = it.filter(Char::isDigit) },
                    label = { Text("Context length (tokens)") },
                    supportingText = { Text("Up to $maxContext on this phone, so the model and its memory fit.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                SectionTitle("How it answers")
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("System prompt") },
                    placeholder = { Text("The model's own default") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Thinking", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val options = listOf(-1 to "Model default", 0 to "Off", 1 to "On")
                    options.forEachIndexed { i, (value, label) ->
                        SegmentedButton(
                            selected = thinking == value,
                            onClick = { thinking = value },
                            shape = SegmentedButtonDefaults.itemShape(i, options.size),
                        ) { Text(label) }
                    }
                }
                OutlinedTextField(
                    value = maxTokens,
                    onValueChange = { maxTokens = it.filter(Char::isDigit) },
                    label = { Text("Longest reply (tokens)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRow(
                    "Recommended sampling",
                    "Use the temperature and top-p the model family recommends.",
                    familyDefaults,
                ) { familyDefaults = it }
                if (!familyDefaults) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = temperature,
                            onValueChange = { temperature = it },
                            label = { Text("Temperature") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = topP,
                            onValueChange = { topP = it },
                            label = { Text("Top-p") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                SectionTitle("Advanced")
                SwitchRow(
                    "Prompt lookup",
                    "Faster when the reply quotes or edits text from the conversation.",
                    lookup,
                ) { lookup = it }
                OutlinedTextField(
                    value = seed,
                    onValueChange = { seed = it.filter(Char::isDigit) },
                    label = { Text("Fixed seed") },
                    supportingText = { Text("For repeatable replies while testing. Empty for random.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!valid) {
                    Text(
                        "Check the values: context 128–$maxContext, longest reply 1–$context, " +
                            "temperature 0–2, top-p 0–1.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun BenchmarkDialog(results: List<BackendBenchmark>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Backend speeds") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (results.isEmpty()) {
                    Text("No backend could load this model.")
                } else {
                    val fastest = results.maxOfOrNull { decodeRate(it) } ?: 0.0
                    results.forEach { result ->
                        val rate = decodeRate(result)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(result.backend.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text("loads in ${result.loadMs} ms", style = MetaText)
                            }
                            Text(
                                if (rate > 0) String.format(Locale.US, "%.0f tok/s", rate) else "—",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (rate == fastest && rate > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Text(
                        "Reply speed with a short prompt. Pick the backend in the model menu.",
                        style = MetaText,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

private fun decodeRate(result: BackendBenchmark): Double =
    if (result.stats.decodeMs > 0) result.stats.decodeTokens * 1000.0 / result.stats.decodeMs else 0.0

/** Decimal units, as Hugging Face and the phone's storage settings show sizes. */
fun bytesLabel(value: Long): String = when {
    value >= 1_000_000_000L -> String.format(Locale.US, "%.1f GB", value / 1e9)
    value >= 1_000_000L -> String.format(Locale.US, "%.0f MB", value / 1e6)
    else -> "$value B"
}

@Composable
fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { AetherMark(36.dp) },
        title = { Text("Aether Chat ${BuildConfig.VERSION_NAME}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Language models that run on your phone. Nothing you type leaves it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text("Engine ${BuildConfig.ENGINE_VERSION} (${BuildConfig.ENGINE_FEATURES})", style = MetaText)
                val commit = BuildConfig.ENGINE_COMMIT
                val changes = commit.endsWith("+changes")
                Text("Commit ${commit.removeSuffix("+changes").take(12)}${if (changes) " with uncommitted changes" else ""}", style = MetaText)
                val what = if (BuildConfig.ENGINE_VERSION == "local") "libaether.so" else "AAR"
                Text("$what SHA-256 ${BuildConfig.ENGINE_SHA256.take(16)}…", style = MetaText)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
