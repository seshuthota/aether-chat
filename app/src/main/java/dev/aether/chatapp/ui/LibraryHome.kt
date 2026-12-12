package dev.aether.chatapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.aether.chatapp.core.data.DownloadEntity
import dev.aether.chatapp.core.data.DownloadState
import dev.aether.chatapp.core.data.ExpertState
import dev.aether.chatapp.core.data.PackState
import dev.aether.chatapp.core.models.moe.PredictorCheck
import dev.aether.chatapp.core.data.NetworkKind
import dev.aether.chatapp.core.data.ModelEntity
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.automirrored.outlined.Chat

@Composable
internal fun HomeContent(state: LibraryUiState, actions: LibraryActions, fileExists: (String) -> Boolean) {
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
            ModelRow(
                model,
                fileExists(model.path),
                experts = state.experts[model.id],
                onBuildPack = { actions.onBuildPack(model) },
                onAddPredictor = { actions.onGetPredictor(model) },
                onChat = { actions.onChatWithModel(model) },
                onDelete = { actions.onDelete(model) },
            )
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
internal fun LibraryCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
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
    LibraryCard {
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
private fun ModelRow(
    model: ModelEntity,
    fileExists: Boolean,
    experts: ExpertState?,
    onBuildPack: () -> Unit,
    onAddPredictor: () -> Unit,
    onChat: () -> Unit,
    onDelete: () -> Unit,
) {
    LibraryCard(onClick = if (fileExists) onChat else null) {
        Column {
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
            if (experts != null && fileExists) ExpertRows(experts, onBuildPack, onAddPredictor)
        }
    }
}

/** A mixture-of-experts model's two companion files, and what to do about a missing one. */
@Composable
private fun ExpertRows(state: ExpertState, onBuildPack: () -> Unit, onAddPredictor: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        when (val pack = state.pack) {
            PackState.Ready -> ExpertRow("Expert pack ready")
            is PackState.Building -> {
                val fraction = if (pack.total > 0) (pack.done.toFloat() / pack.total).coerceIn(0f, 1f) else 0f
                ExpertRow("Building the expert pack · ${bytesLabel(pack.done)} of ${bytesLabel(pack.total)}")
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(2.dp)),
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    drawStopIndicator = {},
                )
            }
            is PackState.Missing -> ExpertRow(pack.error ?: "No expert pack yet", "Build", onBuildPack, failed = pack.error != null)
        }
        when (val predictor = state.predictor) {
            PredictorCheck.Tested -> ExpertRow("Predictor ready")
            PredictorCheck.Other -> ExpertRow("Predictor ready · not the tested file")
            null -> ExpertRow("Predictor needed", "Get", onAddPredictor, failed = true)
            else -> ExpertRow(
                "Wrong predictor. ${(predictor as? PredictorCheck.WrongModel)?.reason ?: "The file is damaged."}",
                "Replace",
                onAddPredictor,
                failed = true,
            )
        }
    }
}

@Composable
private fun ExpertRow(text: String, action: String? = null, onAction: () -> Unit = {}, failed: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MetaText,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}
