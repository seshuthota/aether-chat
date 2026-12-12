package dev.aether.chatapp.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.aether.chatapp.core.chat.MessageState
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.engine.EngineState
import dev.aether.chatapp.core.engine.LiveReply

/** What the phone is doing before a reply's first words, in words. */
internal fun waitingLabel(engineState: EngineState, live: LiveReply?): String = when {
    engineState is EngineState.Loading -> "Loading ${engineState.modelName}…"
    live == null -> "Starting…"
    live.firstTokenNs != null -> "Writing…"
    else -> live.readingPrompt?.let { "Reading the prompt · ${(it * 100).toInt()}%" } ?: "Reading your message…"
}

/** "8 s", "1 min 5 s". */
internal fun spokenTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s < 60) "$s s" else "${s / 60} min ${s % 60} s"
}

internal fun thinkingLabel(active: Boolean, ms: Long?): String = when {
    active -> "Thinking" + (ms?.takeIf { it >= 1000 }?.let { " · ${spokenTime(it)}" } ?: "…")
    ms == null -> "Thoughts"
    ms < 1000 -> "Thought for a moment"
    else -> "Thought for ${spokenTime(ms)}"
}

/**
 * The end of [text] for the small live window. The start moves in steps, not
 * with every token: a moving start would wrap all the lines anew each time.
 */
internal fun recentThinking(text: String): String {
    val from = (text.length / WINDOW_STEP - 1).coerceAtLeast(0) * WINDOW_STEP
    if (from == 0) return text
    val word = text.indexOfAny(charArrayOf(' ', '\n'), from)
    return if (word in from until from + 40) text.substring(word + 1) else text.substring(from)
}

private const val WINDOW_STEP = 600
private const val WINDOW_LINES = 7

/** One line: the breathing dots and what is going on. */
@Composable
internal fun WaitingLine(label: String, modifier: Modifier = Modifier) {
    Row(
        modifier.heightIn(min = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BreathingDots()
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The model's reasoning above its answer. While it reasons, a small window
 * follows the last lines; with the answer it folds to one line. A tap opens
 * all of it, at any time. Reasoning that never got to an answer stays in
 * the window, so it is clear what the time went into.
 */
@Composable
internal fun ThinkingBlock(message: UiMessage, liveMs: Long?, modifier: Modifier = Modifier) {
    // Null until the user taps: then the block follows the reply.
    var open by rememberSaveable(message.id) { mutableStateOf<Boolean?>(null) }
    val active = message.state == MessageState.STREAMING && message.content.isBlank()
    val window = open == null && message.content.isBlank()
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClickLabel = if (open == true) "Hide the thinking" else "Show all the thinking") { open = open != true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (active) BreathingDots()
            Text(
                thinkingLabel(active, message.thinkingMs ?: liveMs),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (open == true) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        if (open == true) {
            Text(message.thinking.trim(), style = MetaText)
        } else if (window) {
            // Whole lines, so the top one is not cut through.
            val height = with(LocalDensity.current) { (MetaText.lineHeight * WINDOW_LINES).toDp() }
            Box(Modifier.fillMaxWidth().heightIn(max = height).clipToBounds()) {
                Text(
                    recentThinking(message.thinking).trimEnd(),
                    style = MetaText,
                    // Taller than the window: its last lines show, the first are cut.
                    modifier = Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true),
                )
            }
        }
    }
}

/** Three dots that breathe while the phone works. */
@Composable
private fun BreathingDots() {
    val transition = rememberInfiniteTransition(label = "working")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Restart),
        label = "phase",
    )
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(3) { i ->
            Box(Modifier.size(7.dp).clip(CircleShape).background(color.copy(alpha = if (phase.toInt() == i) 0.9f else 0.3f)))
        }
    }
}
