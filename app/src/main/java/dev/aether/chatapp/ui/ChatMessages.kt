package dev.aether.chatapp.ui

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.aether.chatapp.core.agent.isToolResult
import dev.aether.chatapp.core.agent.looksLikeToolDraft
import dev.aether.chatapp.core.agent.parseToolCall
import dev.aether.chatapp.core.agent.toolStatus
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.MessageState
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.chat.formatStats
import dev.aether.chatapp.core.data.ModelEntity
import kotlin.math.cos
import kotlin.math.sin

// --- Messages -----------------------------------------------------------------

@Composable
internal fun MessageList(
    state: ChatUiState,
    actions: ChatActions,
    modifier: Modifier,
    /** How much of a long prompt the engine has read, while it reads it. */
    readingPrompt: Float? = null,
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
            if (message.role == ChatRole.USER && isToolResult(message.content)) {
                ToolResultMessage(message)
            } else if (message.role == ChatRole.USER) {
                UserMessage(message, state.attachments.filter { it.messageId == message.id }.map { it.name }, actions)
            } else {
                val isLast = message.id == last?.id
                AssistantMessage(message, isLast, state.streaming, actions, readingPrompt.takeIf { isLast })
            }
        }
        item(key = "bottom") { Spacer(Modifier.height(1.dp)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserMessage(message: UiMessage, files: List<String>, actions: ChatActions) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        if (files.isNotEmpty()) {
            Text(
                files.joinToString(", "),
                style = MetaText,
                modifier = Modifier.padding(bottom = 4.dp, end = 4.dp),
            )
        }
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
}

@Composable
private fun ToolResultMessage(message: UiMessage) {
    val body = message.content.substringAfter('\n')
    // A file or a page of search hits can run to thousands of characters:
    // show the start, and the rest on a tap.
    val long = body.length > TOOL_RESULT_PREVIEW_CHARS || body.lines().size > TOOL_RESULT_PREVIEW_LINES
    var expanded by rememberSaveable(message.id) { mutableStateOf(false) }
    val shown = if (!long || expanded) {
        body
    } else {
        body.lines().take(TOOL_RESULT_PREVIEW_LINES).joinToString("\n").take(TOOL_RESULT_PREVIEW_CHARS).trimEnd() + "…"
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(if (long) Modifier.clickable { expanded = !expanded } else Modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(shown, style = MetaText)
        if (long) {
            Text(
                if (expanded) "Show less" else "Show all",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

private const val TOOL_RESULT_PREVIEW_LINES = 6
private const val TOOL_RESULT_PREVIEW_CHARS = 400

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssistantMessage(
    message: UiMessage,
    isLast: Boolean,
    streaming: Boolean,
    actions: ChatActions,
    readingPrompt: Float? = null,
) {
    var showStats by rememberSaveable(message.id) { mutableStateOf(false) }
    val writing = message.state == MessageState.STREAMING
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = {}, onLongClick = { actions.onMessageMenu(message) }),
    ) {
        val call = remember(message.id, message.content) { parseToolCall(message.content) }
        val draft = remember(message.content) { looksLikeToolDraft(message.content) }
        if (message.content.isBlank() && writing && readingPrompt != null) {
            Text(
                "Reading the prompt · ${(readingPrompt * 100).toInt()}%",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (message.content.isBlank() && writing) {
            ThinkingIndicator()
        } else if (call != null || (writing && draft)) {
            Text(call?.let(::toolStatus) ?: "Using a tool…", style = MaterialTheme.typography.bodyLarge)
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
internal fun EmptyChat(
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
