package dev.aether.chatapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.aether.chatapp.BuildConfig
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.models.gguf.GgufReader
import java.util.Locale
import androidx.compose.material3.rememberModalBottomSheetState
import java.io.File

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
            if (available.isEmpty()) {
                Text(
                    "The engine cannot run this file's weight formats.",
                    style = MetaText,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else if (selected.architecture in GgufReader.CPU_ONLY_ARCHITECTURES) {
                Text("${selected.family} runs on the CPU only.", style = MetaText, modifier = Modifier.padding(top = 8.dp))
            } else if (Backend.GPU !in available) {
                Text(
                    "GPU and DSP are off for this file: they need matrices in " +
                        "Q4_0, Q5_0, Q8_0, Q4_K or Q6_K, and this one has others.",
                    style = MetaText,
                    modifier = Modifier.padding(top = 8.dp),
                )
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
internal fun MessageActionsSheet(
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
internal fun EditMessageDialog(original: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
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


@Composable
internal fun BenchmarkDialog(results: List<BackendBenchmark>, onDismiss: () -> Unit) {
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
