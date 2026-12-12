package dev.aether.chatapp.ui

import android.app.ActivityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.aether.chatapp.core.chat.UNLIMITED_MAX_TOKENS
import dev.aether.chatapp.core.data.ConversationRepository
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.data.ModelSettingsEntity
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.models.moe.ExpertCache

/** Per-model settings, full screen: the model, how it runs, how it answers. */
@Composable
internal fun ChatSettingsScreen(
    model: ModelEntity,
    settings: ModelSettingsEntity,
    systemPrompt: String?,
    hasExperts: Boolean,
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
        ChatSettingsContent(model, settings, systemPrompt, ramCap, onSave, onDismiss, hasExperts)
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
    hasExperts: Boolean = false,
) {
    var backend by remember(settings) { mutableStateOf(settings.backend) }
    var expertCache by remember(settings) { mutableStateOf(settings.expertCacheMb) }
    var cores by remember(settings) { mutableStateOf(settings.cores) }
    var context by remember(settings) { mutableStateOf(settings.contextLength.toString()) }
    var prompt by remember(systemPrompt) { mutableStateOf(systemPrompt.orEmpty()) }
    var temperature by remember(settings) { mutableStateOf(settings.temperature.toString()) }
    var topP by remember(settings) { mutableStateOf(settings.topP.toString()) }
    var maxTokens by remember(settings) {
        mutableStateOf(
            settings.maxTokens.takeIf { it != UNLIMITED_MAX_TOKENS }?.toString()
                ?: ConversationRepository.DEFAULT_MAX_TOKENS.toString(),
        )
    }
    var unlimitedReply by remember(settings) {
        mutableStateOf(settings.maxTokens == UNLIMITED_MAX_TOKENS)
    }
    var thinking by remember(settings) { mutableIntStateOf(settings.thinking) }
    var lookup by remember(settings) { mutableStateOf(settings.lookup > 0) }
    var familyDefaults by remember(settings) { mutableStateOf(settings.useFamilyDefaults) }
    var seed by remember(settings) { mutableStateOf(settings.fixedSeed?.toString().orEmpty()) }

    // A mixture of experts holds a fixed cache, not its whole file.
    val sizeCap = if (!hasExperts && model.sizeBytes > 2L * 1024 * 1024 * 1024) 4096 else 8192
    val maxContext = minOf(model.contextLength.takeIf { it > 0 } ?: 4096, ramCap, sizeCap)
    val contextValue = context.toIntOrNull()
    val maxTokensValue = maxTokens.toIntOrNull()
    val temperatureValue = temperature.toFloatOrNull()
    val topPValue = topP.toFloatOrNull()
    val seedValue = seed.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()
    val seedOk = seed.isBlank() || seedValue != null
    val valid = contextValue != null && contextValue in 128..maxContext &&
        (unlimitedReply || (maxTokensValue != null && maxTokensValue in 1..contextValue)) &&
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
                                maxTokens = if (unlimitedReply) UNLIMITED_MAX_TOKENS else maxTokensValue!!,
                                thinking = thinking,
                                lookup = if (lookup) 3 else 0,
                                useFamilyDefaults = familyDefaults,
                                fixedSeed = seedValue,
                                expertCacheMb = expertCache,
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
                if (hasExperts) {
                    Text("Runs on the CPU, reading its experts from storage.", style = MetaText)
                    Text("Expert cache", style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        val options = listOf<Int?>(null) + ExpertCache.SIZES_MB.reversed()
                        options.forEachIndexed { i, size ->
                            SegmentedButton(
                                selected = expertCache == size,
                                onClick = { expertCache = size },
                                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                            ) { Text(size?.let { "${it / 1000.0} GB" } ?: "Auto") }
                        }
                    }
                    Text(
                        "More is faster but takes memory from other apps. Auto picks the largest the phone has room for when the model loads.",
                        style = MetaText,
                    )
                } else {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        Backend.entries.forEachIndexed { i, entry ->
                            SegmentedButton(
                                selected = backend == entry.name,
                                onClick = { backend = entry.name },
                                shape = SegmentedButtonDefaults.itemShape(i, Backend.entries.size),
                            ) { Text(entry.label) }
                        }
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
                    enabled = !unlimitedReply,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRow(
                    "Unlimited reply",
                    "Write until the model finishes or the context fills.",
                    unlimitedReply,
                ) { unlimitedReply = it }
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
                        "Check the values: context 128–$maxContext, longest reply 1–$context or unlimited, " +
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
