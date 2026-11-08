package dev.aether.chatapp.ui

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.BuildConfig
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.MessageState
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.chat.formatStats
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.data.ModelSettingsEntity
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.EngineState
import java.util.Locale

@Composable
fun ChatScreen(
    conversationId: Long,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as AetherChatApp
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

    var showModels by remember { mutableStateOf(false) }
    var showBackends by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var actionMessage by remember { mutableStateOf<UiMessage?>(null) }
    var editTarget by remember { mutableStateOf<UiMessage?>(null) }
    var input by rememberSaveable { mutableStateOf("") }

    fun leave(block: () -> Unit) {
        if (state.streaming) vm.stop()
        block()
    }

    BackHandler { leave(onBack) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Header(
                state = state,
                engineState = engineState,
                onBack = { leave(onBack) },
                onModel = { showModels = true },
                onBackend = { showBackends = true },
                onLibrary = { leave(onOpenLibrary) },
                onSettings = { showSettings = true },
                onAbout = { showAbout = true },
            )
        },
        bottomBar = {
            InputBar(
                state = state,
                input = input,
                onInput = { input = it },
                onSend = {
                    if (input.isNotBlank()) {
                        vm.send(input)
                        input = ""
                    }
                },
                onStop = vm::stop,
                onDismissNotice = vm::dismissNotice,
            )
        },
    ) { padding ->
        MessageList(
            state = state,
            modifier = Modifier.padding(padding).fillMaxSize(),
            onLongPress = { actionMessage = it },
        )
    }

    if (showModels) {
        PickerDialog(
            title = "Model",
            options = state.models.map { it.id to it.name },
            selected = state.model?.name,
            empty = "No .gguf files found. Download one in the library.",
            onPick = vm::selectModel,
            onDismiss = { showModels = false },
        )
    }
    if (showBackends) {
        PickerDialog(
            title = "Backend",
            options = Backend.entries.map { it.name to it.label },
            selected = state.settings?.backend?.let { name ->
                Backend.entries.firstOrNull { it.name == name }?.label
            },
            empty = "",
            onPick = { name -> Backend.entries.firstOrNull { it.name == name }?.let(vm::setBackend) },
            onDismiss = { showBackends = false },
        )
    }
    if (showSettings) {
        val model = state.model
        val settings = state.settings
        if (model != null && settings != null) {
            ChatSettingsDialog(
                model = model,
                settings = settings,
                systemPrompt = state.systemPrompt,
                streaming = state.streaming,
                onSave = { updated, prompt ->
                    vm.saveSettings(updated, prompt)
                    showSettings = false
                },
                onBenchmark = {
                    vm.benchmark()
                    showSettings = false
                },
                onUnload = {
                    vm.unloadModel()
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
        MessageActionsDialog(
            message = message,
            streaming = state.streaming,
            onCopy = {
                val context = app
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("message", message.content))
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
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

@Composable
private fun Header(
    state: ChatUiState,
    engineState: EngineState,
    onBack: () -> Unit,
    onModel: () -> Unit,
    onBackend: () -> Unit,
    onLibrary: () -> Unit,
    onSettings: () -> Unit,
    onAbout: () -> Unit,
) {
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
                    state.title.ifBlank { "Chat" },
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onLibrary) { Text("Library") }
                TextButton(onClick = onSettings) { Text("Settings") }
                TextButton(onClick = onAbout) { Text("About") }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AssistChip(
                    onClick = onModel,
                    enabled = !state.streaming,
                    label = {
                        Text(
                            state.model?.name ?: "No model",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier.widthIn(max = 220.dp),
                )
                AssistChip(
                    onClick = onBackend,
                    enabled = !state.streaming,
                    label = {
                        Text(
                            state.settings?.backend?.let { name ->
                                Backend.entries.firstOrNull { it.name == name }?.label ?: name
                            } ?: "CPU",
                        )
                    },
                )
                Text(
                    engineLine(engineState),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (engineState is EngineState.Failed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private fun engineLine(state: EngineState): String = when (state) {
    EngineState.Idle -> "idle"
    is EngineState.Loading -> "loading ${state.modelName} on ${state.backend.label}…"
    is EngineState.Ready -> "${state.info.backend.label} · loaded ${state.info.loadMs} ms · ctx ${state.info.contextLength}"
    is EngineState.Generating -> "generating on ${state.info.backend.label}…"
    is EngineState.Failed -> state.message
}

@Composable
private fun MessageList(
    state: ChatUiState,
    modifier: Modifier = Modifier,
    onLongPress: (UiMessage) -> Unit,
) {
    val listState = rememberLazyListState()
    val last = state.messages.lastOrNull()
    val topItems = if (state.trimmed) 1 else 0
    LaunchedEffect(state.messages.size, last?.content?.length) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(state.messages.size + topItems)
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.trimmed) {
            item {
                Text(
                    "Older messages are out of the model's memory.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (state.messages.isEmpty()) {
            item {
                EmptyChat(noModel = state.model == null, modifier = Modifier.fillParentMaxSize())
            }
        }
        items(state.messages, key = { it.id }) { message ->
            MessageBubble(message, state.model?.name ?: "Assistant", onLongPress)
        }
        item(key = "bottom") { Spacer(Modifier.height(1.dp)) }
    }
}

@Composable
private fun EmptyChat(noModel: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            if (noModel) "No model attached" else "Start the conversation",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (noModel) {
                "Download a model in the library, then pick it with the model chip."
            } else {
                "The conversation stays on the phone."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MessageBubble(
    message: UiMessage,
    modelName: String,
    onLongPress: (UiMessage) -> Unit,
) {
    val isUser = message.role == ChatRole.USER
    val latest by rememberUpdatedState(message)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = if (isUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .widthIn(max = 600.dp)
                .pointerInput(message.id) {
                    detectTapGestures(onLongPress = { onLongPress(latest) })
                },
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    if (isUser) "You" else (message.modelName ?: modelName),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                if (message.content.isBlank() && message.state == MessageState.STREAMING) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else if (isUser) {
                    Text(message.content, style = MaterialTheme.typography.bodyLarge)
                } else {
                    MarkdownText(message.content)
                }
                if (message.state == MessageState.STOPPED) {
                    Text(
                        "stopped",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (message.state == MessageState.ERROR) {
                    Text(
                        "error",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                message.stats?.let { stats ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        formatStats(stats) + (message.backend?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun InputBar(
    state: ChatUiState,
    input: String,
    onInput: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onDismissNotice: () -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(12.dp),
        ) {
            state.notice?.let { notice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismissNotice) { Text("Dismiss") }
                }
            }
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = onInput,
                    modifier = Modifier.weight(1f),
                    enabled = !state.streaming,
                    placeholder = {
                        Text(if (state.model == null) "Download a model in the library" else "Message")
                    },
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                )
                Button(
                    onClick = if (state.streaming) onStop else onSend,
                    enabled = state.streaming ||
                        (input.isNotBlank() && state.model != null),
                    colors = if (state.streaming) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                ) {
                    Text(if (state.streaming) "Stop" else "Send")
                }
            }
        }
    }
}

@Composable
private fun PickerDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String?,
    empty: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            if (options.isEmpty()) {
                Text(empty.ifBlank { "Nothing to choose." })
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    options.forEach { (value, label) ->
                        TextButton(
                            onClick = {
                                onPick(value)
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (label == selected) "✓ $label" else label,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun MessageActionsDialog(
    message: UiMessage,
    streaming: Boolean,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onRegenerate: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (message.role == ChatRole.USER) "Your message" else "Reply") },
        text = {
            Column {
                Text(
                    message.content.replace('\n', ' ').take(240),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onCopy, modifier = Modifier.fillMaxWidth()) { Text("Copy") }
                if (message.role == ChatRole.USER) {
                    TextButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text("Edit") }
                }
                if (message.role == ChatRole.ASSISTANT && !streaming) {
                    TextButton(onClick = onRegenerate, modifier = Modifier.fillMaxWidth()) { Text("Regenerate") }
                }
                TextButton(
                    onClick = onDelete,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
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
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Save and reply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ChatSettingsDialog(
    model: ModelEntity,
    settings: ModelSettingsEntity,
    systemPrompt: String?,
    streaming: Boolean,
    onSave: (ModelSettingsEntity, String?) -> Unit,
    onBenchmark: () -> Unit,
    onUnload: () -> Unit,
    onDismiss: () -> Unit,
) {
    var backend by remember(settings) { mutableStateOf(settings.backend) }
    var cores by remember(settings) { mutableStateOf(settings.cores) }
    var context by remember(settings) { mutableStateOf(settings.contextLength.toString()) }
    var prompt by remember(systemPrompt) { mutableStateOf(systemPrompt.orEmpty()) }
    var temperature by remember(settings) { mutableStateOf(settings.temperature.toString()) }
    var topP by remember(settings) { mutableStateOf(settings.topP.toString()) }
    var maxTokens by remember(settings) { mutableStateOf(settings.maxTokens.toString()) }
    var thinking by remember(settings) { mutableStateOf(settings.thinking) }
    var lookup by remember(settings) { mutableStateOf(settings.lookup > 0) }
    var familyDefaults by remember(settings) { mutableStateOf(settings.useFamilyDefaults) }
    var seed by remember(settings) { mutableStateOf(settings.fixedSeed?.toString().orEmpty()) }

    val localContext = LocalContext.current
    val ramCap = remember(localContext) {
        val manager = localContext.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(info)
        if ((info.totalMem) >= 8L * 1024 * 1024 * 1024) 8192 else 4096
    }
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chat settings") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(model.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${model.family} · ${model.fileType} · max ${model.contextLength} tok",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Backend", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Backend.entries.forEach { entry ->
                        TextButton(onClick = { backend = entry.name }) {
                            Text(if (backend == entry.name) "✓ ${entry.label}" else entry.label)
                        }
                    }
                }
                OutlinedTextField(
                    value = cores,
                    onValueChange = { cores = it },
                    label = { Text("CPU cores (e.g. 2-7)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = context,
                    onValueChange = { context = it.filter(Char::isDigit) },
                    label = { Text("Context length (tokens, max $maxContext)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "The model (${bytesLabel(model.sizeBytes)}) and its KV cache must fit; " +
                        "this phone caps the setting at $maxContext tokens.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("System prompt (optional)") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = familyDefaults, onCheckedChange = { familyDefaults = it })
                    Spacer(Modifier.size(8.dp))
                    Text("Use the model family's sampling defaults", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = temperature,
                        onValueChange = { temperature = it },
                        label = { Text("Temperature") },
                        singleLine = true,
                        enabled = !familyDefaults,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = topP,
                        onValueChange = { topP = it },
                        label = { Text("Top-p") },
                        singleLine = true,
                        enabled = !familyDefaults,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = maxTokens,
                    onValueChange = { maxTokens = it.filter(Char::isDigit) },
                    label = { Text("Max reply tokens") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Thinking", style = MaterialTheme.typography.labelMedium)
                Row {
                    listOf(-1 to "Family", 0 to "Off", 1 to "On").forEach { (value, label) ->
                        TextButton(onClick = { thinking = value }) {
                            Text(if (thinking == value) "✓ $label" else label)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = lookup, onCheckedChange = { lookup = it })
                    Spacer(Modifier.size(8.dp))
                    Text("Prompt lookup (faster when quoting or editing)", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    value = seed,
                    onValueChange = { seed = it.filter(Char::isDigit) },
                    label = { Text("Fixed seed (developer, optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!valid) {
                    Text(
                        "Check the values: context 128-$maxContext, max tokens 1-$context, " +
                            "temperature 0-2, top-p 0-1.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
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
                enabled = valid,
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onBenchmark, enabled = !streaming) { Text("Measure") }
                TextButton(onClick = onUnload, enabled = !streaming) { Text("Unload") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun BenchmarkDialog(results: List<BackendBenchmark>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Backend measurements") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (results.isEmpty()) {
                    Text("No backend loaded this model.")
                } else {
                    results.forEach { result ->
                        val stats = result.stats
                        val decode = if (stats.decodeMs > 0) {
                            String.format(Locale.US, "%.1f tok/s", stats.decodeTokens * 1000.0 / stats.decodeMs)
                        } else {
                            "—"
                        }
                        Text(
                            "${result.backend.label}: load ${result.loadMs} ms · " +
                                "prefill ${stats.prefillTokens} tok · " +
                                "${stats.decodeTokens} decode tok · $decode",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "The next reply reloads the model on the backend in the chat settings.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun bytesLabel(value: Long): String = when {
    value >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", value / (1024.0 * 1024 * 1024))
    value >= 1024L * 1024 -> String.format(Locale.US, "%.0f MB", value / (1024.0 * 1024))
    else -> "$value B"
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("About") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Aether Chat ${BuildConfig.VERSION_NAME}")
                Text("Engine ${BuildConfig.ENGINE_VERSION}", style = MaterialTheme.typography.bodySmall)
                Text("Commit ${BuildConfig.ENGINE_COMMIT}", style = MaterialTheme.typography.bodySmall)
                Text("Features ${BuildConfig.ENGINE_FEATURES}", style = MaterialTheme.typography.bodySmall)
                Text("AAR sha256 ${BuildConfig.ENGINE_SHA256}", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Engine facts from engine/ENGINE.md; Aether.version (E5) is still open.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
