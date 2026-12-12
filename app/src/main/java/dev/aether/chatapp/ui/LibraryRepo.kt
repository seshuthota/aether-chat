package dev.aether.chatapp.ui

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.aether.chatapp.core.data.DownloadState
import dev.aether.chatapp.core.models.catalog.CatalogModel
import dev.aether.chatapp.core.models.gguf.ModelSupport
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.hf.Checked
import dev.aether.chatapp.core.models.hf.Fit
import dev.aether.chatapp.core.models.hf.GgufVariant
import dev.aether.chatapp.core.models.hf.Prediction
import dev.aether.chatapp.core.models.hf.Recommendation
import dev.aether.chatapp.core.models.hf.fitFor
import dev.aether.chatapp.core.models.hf.paramsLabel
import dev.aether.chatapp.core.models.hf.repoSupport
import dev.aether.chatapp.core.models.hf.runs
import dev.aether.chatapp.core.models.hf.speedFor
import java.io.File
import java.util.Locale
import androidx.compose.material.icons.automirrored.outlined.Chat

/** A small tinted label. */
@Composable
internal fun Chip(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
internal fun SupportChip(support: ModelSupport) {
    val scheme = MaterialTheme.colorScheme
    when {
        support == ModelSupport.SUPPORTED -> Chip("Supported", scheme.primary)
        support == ModelSupport.EXPERIMENTAL -> Chip("Experimental", scheme.tertiary)
        else -> Chip("Not supported", scheme.error)
    }
}

@Composable
internal fun RepoContent(state: LibraryUiState, route: LibraryRoute.Repo, actions: LibraryActions) {
    val downloaded = state.models.map { File(it.path).name }.toSet()
    val downloading = state.downloads.filter { DownloadState.inProgress(it.state) }.map { File(it.file).name }.toSet()
    val recommendation = state.recommendation
    val checked = state.checked
    fun row(variant: GgufVariant): VariantStatus = VariantStatus(
        variant = variant,
        preview = state.previews[variant.key],
        checked = checked[variant.key],
        catalog = route.catalog,
        downloaded = variant.file.fileName in downloaded,
        downloading = variant.file.fileName in downloading,
        totalRam = state.totalRamBytes,
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { RepoHeader(state, route) }
        val shown = state.shown
        val hidden = state.variants - shown.toSet()
        if (shown.isEmpty() && state.busy == null) {
            item {
                Text(
                    if (state.variants.isEmpty()) "No GGUF files in this repository." else "None of this repository's files can run in the app yet.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (route.catalog == null && shown.isNotEmpty()) {
            item {
                RecommendedCard(
                    recommendation = recommendation,
                    status = recommendation.recommended?.let(::row),
                    checking = recommendation.toCheck.any { state.previews[it.key] is PreviewState.Checking },
                    actions = actions,
                )
            }
            item {
                Column(Modifier.padding(top = 8.dp)) {
                    SectionTitle("Variants (${shown.size})")
                    Text(
                        "Larger files keep more of the original quality but need more memory and reply slower. " +
                            "\"Likely runs\" is read from the file name; a check reads the file's header (a few MB) to be sure.",
                        style = MetaText,
                    )
                }
            }
        }
        items(shown, key = { it.key }) { variant ->
            val tag = when (variant) {
                recommendation.recommended -> "Recommended"
                recommendation.bestQuality -> "Best quality that fits"
                recommendation.smallest -> "Smallest"
                else -> null
            }
            VariantCard(row(variant), tag, actions)
        }
        if (hidden.isNotEmpty()) {
            item { HiddenVariants(hidden) }
        }
    }
}

/** What was left out of the list, so a missing Q5_K_M or IQ4_XS is not a mystery. */
@Composable
private fun HiddenVariants(hidden: List<GgufVariant>) {
    val split = hidden.filter { it.isSplit }
    val formats = (hidden - split.toSet()).map { it.label ?: it.file.fileName }
    val text = buildList {
        if (formats.isNotEmpty()) add("${formats.joinToString(", ")}: formats the app cannot run yet.")
        if (split.isNotEmpty()) {
            add("${split.joinToString(", ") { it.label ?: it.file.fileName }}: split into several files; the app loads single files.")
        }
    }.joinToString(" ")
    Text(
        "Not shown (${hidden.size}). $text",
        style = MetaText,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
    )
}

internal const val ENGINE_RUNS = "It runs Qwen2.5, Qwen3, Qwen3.5, SmolLM2, Llama 3.2, LFM3, Gemma 3, Gemma 4 and MiniCPM5 models."


@Composable
private fun RepoHeader(state: LibraryUiState, route: LibraryRoute.Repo) {
    val catalog = route.catalog
    Column(Modifier.padding(bottom = 4.dp)) {
        if (catalog != null) {
            catalog.notes?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text("${catalog.family} · up to ${catalog.context} tokens of context", style = MetaText)
            if (catalog.expertPackBytes > 0) {
                Text(
                    "A mixture of experts: the app also downloads its predictor and then builds an expert pack " +
                        "(${bytesLabel(catalog.expertPackBytes)}), once. ${bytesLabel(catalog.totalBytes)} on the phone in all.",
                    style = MetaText,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            return@Column
        }
        val info = state.repoInfo ?: return@Column
        val gguf = info.gguf
        val facts = listOfNotNull(
            gguf?.architecture?.let(GgufReader::familyLabel),
            paramsLabel(gguf?.total)?.let { "$it parameters" },
            gguf?.contextLength?.let { "$it tokens of context" },
        )
        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        Text(
            listOfNotNull(
                "${compact(info.downloads)} downloads",
                "${compact(info.likes)} likes",
                info.cardData?.base?.let { "from $it" },
            ).joinToString(" · "),
            style = MetaText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val support = repoSupport(gguf, info.id)
        Spacer(Modifier.height(6.dp))
        if (gguf?.architecture != null) SupportChip(support.support)
        support.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        if (info.isGated && state.token == null) {
            Text(
                "This model is gated: accept its terms on huggingface.co and add a token (⋮ menu) to download it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (state.totalRamBytes > 0) {
            Text("This phone has ${bytesLabel(state.totalRamBytes)} of memory.", style = MetaText, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Everything a variant's card shows, worked out once. */
private class VariantStatus(
    val variant: GgufVariant,
    val preview: PreviewState?,
    checked: Checked?,
    val catalog: CatalogModel?,
    val downloaded: Boolean,
    val downloading: Boolean,
    totalRam: Long,
) {
    val info = variant.info
    val size = catalog?.size ?: variant.sizeBytes
    private val inMemory = catalog?.memoryBytes ?: size
    val fit = fitFor(inMemory, totalRam)
    val speed = speedFor(inMemory)
    val prediction = if (catalog != null) Prediction.LIKELY else variant.runs(checked)
    val verified = catalog != null || checked == Checked.RUNS
    val reason: String? = when {
        variant.isSplit -> "Split into ${variant.files.size} files; the app loads single-file models only."
        preview is PreviewState.Ready && !preview.runs -> preview.info.note ?: "The engine cannot run this file."
        else -> info?.reason?.takeIf { prediction == Prediction.WONT_RUN }
    }
}

@Composable
private fun RecommendedCard(recommendation: Recommendation, status: VariantStatus?, checking: Boolean, actions: LibraryActions) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(scheme.primaryContainer.copy(alpha = 0.55f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Verified, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Recommended for this phone", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
        }
        Spacer(Modifier.height(8.dp))
        if (status == null) {
            Text(
                if (checking) "Checking which variants run…" else "None of the variants here fits this phone and runs on the engine.",
                style = MaterialTheme.typography.bodyMedium,
            )
            return@Column
        }
        Text(status.variant.label ?: status.variant.file.fileName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(variantFacts(status), style = MetaText)
        recommendation.why?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(6.dp))
        StatusLine(status)
        Spacer(Modifier.height(10.dp))
        VariantButton(status, actions, primary = true)
    }
}

@Composable
private fun VariantCard(status: VariantStatus, tag: String?, actions: LibraryActions) {
    val variant = status.variant
    val dim = status.prediction == Prediction.WONT_RUN
    LibraryCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    variant.label ?: variant.file.fileName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                tag?.let {
                    Spacer(Modifier.width(8.dp))
                    Chip(it, MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.weight(1f))
                status.info?.let { QualityDots(it.quality) }
            }
            status.info?.let { Text(it.qualityText, style = MaterialTheme.typography.bodySmall) }
            Text(variantFacts(status), style = MetaText)
            if (variant.label == null || variant.isSplit) {
                Text(variant.file.path, style = MetaText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            StatusLine(status)
            if (!dim || status.downloaded) {
                Spacer(Modifier.height(8.dp))
                VariantButton(status, actions, primary = false)
            }
        }
    }
}

private fun variantFacts(status: VariantStatus): String {
    val fit = when (status.fit) {
        Fit.COMFORTABLE -> "fits well"
        Fit.TIGHT -> "tight fit"
        Fit.TOO_LARGE -> "too large for this phone"
    }
    val bits = status.info?.bits?.let { if (it >= 16) null else "≈${String.format(Locale.US, "%.1f", it)} bits" }
    return listOfNotNull(bytesLabel(status.size), bits, fit, "${status.speed.label.lowercase()} replies").joinToString(" · ")
}

/** Quality, 1 to 5 filled dots. */
@Composable
private fun QualityDots(quality: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(5) { i ->
            Box(
                Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (i < quality) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant,
                    ),
            )
        }
    }
}

@Composable
private fun StatusLine(status: VariantStatus) {
    val scheme = MaterialTheme.colorScheme
    val preview = status.preview
    when {
        preview is PreviewState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("Checking the file…", style = MetaText)
        }
        status.reason != null -> Row(verticalAlignment = Alignment.Top) {
            Chip(if (status.verified || preview is PreviewState.Ready) "Doesn't run" else "Won't run", scheme.error)
            Spacer(Modifier.width(6.dp))
            Text(status.reason, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        preview is PreviewState.Ready -> Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip("Checked: runs", scheme.primary)
                Spacer(Modifier.width(6.dp))
                BackendPills(preview.info.backends)
            }
            preview.info.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        }
        status.catalog != null -> Row(verticalAlignment = Alignment.CenterVertically) {
            Chip("Checked: runs", scheme.primary)
            Spacer(Modifier.width(6.dp))
            BackendPills(status.catalog.backendSet)
        }
        preview is PreviewState.Failed -> Text("Could not check: ${preview.message}", style = MetaText, color = scheme.error)
        status.prediction == Prediction.LIKELY -> Chip("Likely runs", scheme.secondary)
        else -> Chip("Unknown until checked", scheme.onSurfaceVariant)
    }
}

@Composable
private fun VariantButton(status: VariantStatus, actions: LibraryActions, primary: Boolean) {
    val variant = status.variant
    val unchecked = status.catalog == null && status.preview !is PreviewState.Ready && status.preview !is PreviewState.Checking
    when {
        status.downloaded -> Button(onClick = { actions.onChatWith(variant) }, modifier = Modifier.fillMaxWidth()) {
            Text("Chat with it")
        }
        status.downloading -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("Downloading…") }
        status.prediction == Prediction.WONT_RUN -> {}
        else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (unchecked && !primary) {
                OutlinedButton(onClick = { actions.onCheck(variant) }, modifier = Modifier.weight(1f)) { Text("Check") }
            }
            val download: @Composable () -> Unit = {
                Icon(Icons.Outlined.CloudDownload, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (primary) "Download ${bytesLabel(status.size)}" else "Download")
            }
            if (primary) {
                Button(onClick = { actions.onDownload(variant) }, modifier = Modifier.weight(1f)) { download() }
            } else {
                OutlinedButton(onClick = { actions.onDownload(variant) }, modifier = Modifier.weight(1f)) { download() }
            }
        }
    }
}

internal fun compact(value: Long): String = when {
    value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.1fk", value / 1_000.0)
    else -> value.toString()
}
