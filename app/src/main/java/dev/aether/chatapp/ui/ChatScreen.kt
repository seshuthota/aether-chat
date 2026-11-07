package dev.aether.chatapp.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.aether.chatapp.BuildConfig
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.MessageState
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.chat.formatStats
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.EngineState

@Composable
fun ChatScreen(vm: ChatViewModel = viewModel(), onOpenLibrary: () -> Unit = {}) {
    val state by vm.state.collectAsStateWithLifecycle()
    val engineState by vm.engineState.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshModels() }

    var showModels by remember { mutableStateOf(false) }
    var showBackends by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Header(
                state = state,
                engineState = engineState,
                onModel = { showModels = true },
                onBackend = { showBackends = true },
                onNew = vm::newChat,
                onLibrary = onOpenLibrary,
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
        MessageList(state, Modifier.padding(padding).fillMaxSize())
    }

    if (showModels) {
        PickerDialog(
            title = "Model",
            options = state.models.map { it.file.path to it.name },
            selected = state.selectedModel?.name,
            empty = "No .gguf files found. Push one to Android/data/dev.aether.chatapp/files/.",
            onPick = vm::selectModel,
            onDismiss = { showModels = false },
        )
    }
    if (showBackends) {
        PickerDialog(
            title = "Backend",
            options = Backend.entries.map { it.name to it.label },
            selected = state.backend.label,
            empty = "",
            onPick = { vm.selectBackend(Backend.valueOf(it)) },
            onDismiss = { showBackends = false },
        )
    }
    if (showAbout) AboutDialog { showAbout = false }
}

@Composable
private fun Header(
    state: ChatUiState,
    engineState: EngineState,
    onModel: () -> Unit,
    onBackend: () -> Unit,
    onNew: () -> Unit,
    onLibrary: () -> Unit,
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
                Text("Aether Chat", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onLibrary) { Text("Library") }
                TextButton(onClick = onNew, enabled = !state.streaming) { Text("New") }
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
                            state.selectedModel?.name ?: "No model",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier.widthIn(max = 220.dp),
                )
                AssistChip(
                    onClick = onBackend,
                    enabled = !state.streaming,
                    label = { Text(state.backend.label) },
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
private fun MessageList(state: ChatUiState, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    val last = state.messages.lastOrNull()
    LaunchedEffect(state.messages.size, last?.content?.length) {
        if (state.messages.isNotEmpty()) {
            // messages.size is the trailing spacer below the last reply, so
            // scroll to it rather than the top of a tall message.
            listState.scrollToItem(state.messages.size)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.messages.isEmpty()) {
            item { EmptyState(noModels = state.models.isEmpty(), modifier = Modifier.fillParentMaxSize()) }
        }
        items(state.messages, key = { it.id }) { message ->
            MessageBubble(message, state.selectedModel?.name ?: "Assistant")
        }
        item(key = "bottom") { Spacer(Modifier.height(1.dp)) }
    }
}

@Composable
private fun EmptyState(noModels: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            if (noModels) "No models yet" else "Start a conversation",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (noModels) {
                "Push a .gguf file to Android/data/dev.aether.chatapp/files/, then reopen the app."
            } else {
                "The model runs on the phone; nothing is sent anywhere."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MessageBubble(message: UiMessage, modelName: String) {
    val context = LocalContext.current
    val isUser = message.role == ChatRole.USER
    val content by rememberUpdatedState(message.content)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .widthIn(max = 600.dp)
                .pointerInput(message.id) {
                    detectTapGestures(
                        onLongPress = {
                            if (content.isNotBlank()) {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(ClipData.newPlainText("reply", content))
                                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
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
                } else {
                    Text(message.content, style = MaterialTheme.typography.bodyLarge)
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
                        formatStats(stats),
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
                        color = MaterialTheme.colorScheme.error,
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
                    placeholder = { Text("Message") },
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                )
                Button(
                    onClick = if (state.streaming) onStop else onSend,
                    enabled = state.streaming || (input.isNotBlank() && state.models.isNotEmpty()),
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
