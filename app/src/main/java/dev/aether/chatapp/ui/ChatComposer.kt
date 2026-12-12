package dev.aether.chatapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.engine.EngineState
import dev.aether.chatapp.core.engine.LiveReply
import java.util.Locale
import androidx.compose.material3.LinearProgressIndicator
import dev.aether.chatapp.core.chat.ChatStats
import dev.aether.chatapp.core.chat.ExpertStats
import kotlin.math.roundToLong

// --- Composer -----------------------------------------------------------------

@Composable
internal fun Composer(state: ChatUiState, engineState: EngineState, live: LiveReply?, input: String, actions: ChatActions) {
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
        if (state.showStats && state.model != null) {
            StatsPanel(state, engineState, live, onMinimize = actions.onMinimizeStats)
        }
        state.pendingChange?.let { change ->
            ChangeCard(change, onAccept = actions.onAcceptChange, onReject = actions.onRejectChange)
        }
        state.pendingSearch?.let { query ->
            SearchCard(query, onAllow = actions.onAllowSearch, onDeny = actions.onDenySearch)
        }
        if (state.model != null) {
            ToolRow(state, actions)
        }
        val canSend = (input.isNotBlank() || state.pendingFiles.isNotEmpty()) && state.model != null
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


@Composable
private fun ToolRow(state: ChatUiState, actions: ChatActions) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        ToolChip(
            label = "Agent",
            selected = state.agent,
            icon = Icons.Outlined.SmartToy,
            enabled = !state.streaming,
            onClick = { actions.onToggleAgent(!state.agent) },
        )
        Spacer(Modifier.width(8.dp))
        ToolChip(
            label = "Web search",
            selected = state.webSearch,
            icon = Icons.Outlined.Language,
            enabled = !state.streaming,
            onClick = { actions.onToggleWebSearch(!state.webSearch) },
        )
        Spacer(Modifier.width(8.dp))
        ToolChip(
            label = "Attach",
            selected = false,
            icon = Icons.Outlined.AttachFile,
            enabled = !state.streaming && state.pendingFiles.size < 4,
            onClick = actions.onAttach,
        )
        state.pendingFiles.forEach { file ->
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(start = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(file.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                IconButton(onClick = { actions.onRemovePending(file.path) }, enabled = !state.streaming, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, "Remove ${file.name}", Modifier.size(16.dp))
                }
            }
        }
        }
        if (state.agent || state.webSearch) {
            Text(
                if (state.tavily) "Search uses Tavily. The query leaves the phone."
                else "Search uses public instances. The query leaves the phone.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ChangeCard(change: dev.aether.chatapp.core.agent.ChangePreview, onAccept: () -> Unit, onReject: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            if (change.creating) "Create ${change.name}" else "Change ${change.name}",
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            change.diff,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .padding(top = 6.dp)
                .height(160.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onReject) { Text("Reject") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onAccept) { Text("Accept") }
        }
    }
}

@Composable
private fun SearchCard(query: String, onAllow: () -> Unit, onDeny: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text("Allow this web search?", style = MaterialTheme.typography.labelLarge)
        Text(
            query,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            "A file was read or code ran in this turn. The query would leave the phone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onDeny) { Text("Deny") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onAllow) { Text("Allow") }
        }
    }
}

@Composable
private fun ToolChip(
    label: String,
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val background = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest
    val foreground = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = foreground.copy(alpha = if (enabled) 1f else 0.4f))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = foreground.copy(alpha = if (enabled) 1f else 0.4f))
    }
}

// --- Stats panel --------------------------------------------------------------

/**
 * The last reply's speed and size, the app's memory and how full the
 * context is: what a phone user tunes context length and backends by.
 * Tap the header (or the chevron) to show only one summary line.
 */
@Composable
private fun StatsPanel(
    state: ChatUiState,
    engineState: EngineState,
    live: LiveReply?,
    onMinimize: (Boolean) -> Unit,
) {
    val last = state.messages.lastOrNull { it.role == ChatRole.ASSISTANT && it.stats != null }?.stats
    val info = when (engineState) {
        is EngineState.Ready -> engineState.info
        is EngineState.Generating -> engineState.info
        else -> null
    }
    val capacity = info?.contextLength ?: state.settings?.contextLength ?: 0
    val numbers = if (live != null) liveNumbers(live, state.livePromptTokens ?: 0) else last?.let(::finalNumbers)
    val used = numbers?.let { it.promptTokens + it.outTokens } ?: 0
    val minimized = state.statsMinimized
    val summary = numbers?.let {
        listOfNotNull(
            it.decodeTokPerS?.let { speed -> "${oneDecimal(speed)} tok/s" },
            "${it.promptTokens} in / ${it.outTokens} out",
            capacity.takeIf { c -> c > 0 }?.let { c -> "$used/$c ctx" },
        ).joinToString(" · ")
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 14.dp, vertical = if (minimized) 4.dp else 8.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = if (minimized) "Expand stats" else "Minimize stats") {
                    onMinimize(!minimized)
                }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (minimized && live != null) "Stats · live" else "Stats",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (minimized) {
                Spacer(Modifier.width(8.dp))
                Text(
                    summary ?: "–",
                    style = MetaText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Icon(
                if (minimized) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        if (minimized) return@Column
        Spacer(Modifier.height(6.dp))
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
        val experts = last?.experts ?: info?.experts?.let { ExpertStats(it.cacheMb, 0, 0, 0, 0.0) }
        if (experts != null && info?.experts != null) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                StatColumn("Expert cache", "${info.experts.cacheMb / 1000.0} GB", listOf(if (info.experts.fromPack) "expert pack" else "model file"), Modifier.weight(1.2f))
                StatColumn("From memory", experts.hitPercent?.let { "${oneDecimal(it)}%" } ?: "–", listOf("of experts used"), Modifier.weight(1.2f))
                StatColumn(
                    "Read",
                    last?.let { experts.mbPerToken(it.prefillTokens + it.decodeTokens) }?.let { "${it.roundToLong()} MB/tok" } ?: "–",
                    listOf("waited ${oneDecimal(experts.waitMs / 1000)} s"),
                    Modifier.weight(1f),
                )
            }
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
