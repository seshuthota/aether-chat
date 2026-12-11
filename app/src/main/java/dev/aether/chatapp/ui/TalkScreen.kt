package dev.aether.chatapp.ui

import dev.aether.chatapp.BuildConfig
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.aether.chatapp.core.data.TalkSummary
import dev.aether.chatapp.core.duplex.DuplexRole
import dev.aether.chatapp.core.duplex.FileState
import dev.aether.chatapp.core.duplex.RouteState
import dev.aether.chatapp.core.duplex.TalkDevice
import dev.aether.chatapp.core.duplex.TalkEnd
import dev.aether.chatapp.core.duplex.TalkState
import dev.aether.chatapp.core.duplex.TalkTurn
import androidx.compose.ui.text.font.FontStyle
import dev.aether.chatapp.core.duplex.TalkStats
import dev.aether.chatapp.core.duplex.HeardLine
import dev.aether.chatapp.core.duplex.HeadsetKind
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

/** What [TalkContent] can do; it holds no logic of its own. */
data class TalkActions(
    val onBack: () -> Unit = {},
    val onTab: (TalkTab) -> Unit = {},
    val onAcceptLicense: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onDeleteFiles: () -> Unit = {},
    val onStart: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onContext: (Int) -> Unit = {},
    val onBackchannels: (Boolean) -> Unit = {},
    val onRecord: (Boolean) -> Unit = {},
    val onAdbFolder: (Boolean) -> Unit = {},
    val onBluetooth: (Boolean) -> Unit = {},
    val onTranscribe: (Boolean) -> Unit = {},
    val onDevice: (TalkDevice) -> Unit = {},
    val onOpenTalk: (TalkSummary) -> Unit = {},
    val onCloseTalk: () -> Unit = {},
    val onDeleteTalk: (Long) -> Unit = {},
    val onShareAudio: (Long) -> Unit = {},
)

/**
 * The Talk screen (aether-chat-duplex.md 6.6): the setup until the license
 * is accepted and the four files are there, then Start / Stop, the
 * model's captions, the level ring and the time left; the history on its
 * own tab. Permissions, the picker and the screen-on flag live here.
 */
@Composable
fun TalkScreen(vm: TalkViewModel = viewModel(), onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.start()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        vm.import(uris)
    }

    // 4.3: screen-off lowers the clock caps on this phone; keep it on while talking.
    val view = LocalView.current
    val keepOn = state.active
    DisposableEffect(keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }

    BackHandler {
        when {
            state.opened != null -> vm.closeTalk()
            else -> onBack()
        }
    }

    TalkContent(
        state = state,
        actions = TalkActions(
            onBack = onBack,
            onTab = vm::setTab,
            onAcceptLicense = vm::acceptLicense,
            onImport = { picker.launch(arrayOf("*/*")) },
            onDeleteFiles = vm::deleteFiles,
            onStart = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    vm.start()
                } else {
                    mic.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onStop = vm::stop,
            onDismiss = vm::dismiss,
            onContext = { vm.setContext(it) },
            onBackchannels = { vm.setBackchannels(it) },
            onRecord = { vm.setRecord(it) },
            onAdbFolder = { vm.setAdbFolder(it) },
            onBluetooth = { vm.setBluetooth(it) },
            onTranscribe = { vm.setTranscribe(it) },
            onDevice = { vm.setDevice(it) },
            onOpenTalk = vm::openTalk,
            onCloseTalk = vm::closeTalk,
            onDeleteTalk = vm::deleteTalk,
            onShareAudio = { id ->
                scope.launch {
                    val path = vm.audioOf(id) ?: return@launch
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", File(path))
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("audio/wav")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, "Share the talk's audio"))
                }
            },
        ),
    )
}

@Composable
fun TalkContent(state: TalkUiState, actions: TalkActions) {
    var settings by remember { mutableStateOf(false) }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { TalkBar(state, actions, onSettings = { settings = true }) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)) {
            when {
                state.tab == TalkTab.HISTORY -> {
                    val opened = state.opened
                    if (opened != null) TalkDetail(opened, actions) else TalkHistoryList(state.history, actions)
                }
                state.needsSetup -> TalkSetup(state, actions)
                else -> TalkMain(state, actions)
            }
        }
    }
    if (settings) TalkSettingsDialog(state, actions) { settings = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TalkBar(state: TalkUiState, actions: TalkActions, onSettings: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.windowInsetsPadding(WindowInsets.statusBars)) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Column(Modifier.weight(1f)) {
                    Text("Talk", style = MaterialTheme.typography.titleLarge)
                    Text("LFM3 Duplex · research model, non-commercial", style = MetaText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onSettings, enabled = !state.active) { Icon(Icons.Outlined.Tune, "Talk settings") }
            }
            PrimaryTabRow(selectedTabIndex = state.tab.ordinal, containerColor = MaterialTheme.colorScheme.background) {
                Tab(selected = state.tab == TalkTab.TALK, onClick = { actions.onTab(TalkTab.TALK) }, text = { Text("Talk") })
                Tab(selected = state.tab == TalkTab.HISTORY, onClick = { actions.onTab(TalkTab.HISTORY) }, text = { Text("History") })
            }
        }
    }
}

// ------------------------------------------------------------------ setup

/** The license, the four files and their state, import and delete (T2's setup). */
@Composable
private fun TalkSetup(state: TalkUiState, actions: TalkActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (state.licenseAcceptedAt == null) {
            LicenseCard(actions.onAcceptLicense)
            return@Column
        }
        Text(
            "Talk needs four files you convert from MAdel121/LFM3-Audio-2B-Full-Duplex yourself. " +
                "Pick them all at once; each is recognised by its content.",
            style = MaterialTheme.typography.bodyMedium,
        )
        SectionTitle("Files")
        val files = state.files
        for (role in DuplexRole.entries) {
            val s = files?.states?.get(role) ?: if (files == null) null else continue
            FileRow(role, s, state.checkingFiles)
        }
        state.importing?.let { p ->
            Spacer(Modifier.height(12.dp))
            val fraction = p.total?.takeIf { it > 0 }?.let { (p.done.toFloat() / it).coerceIn(0f, 1f) }
            if (fraction != null) LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Importing ${p.name} (${p.index + 1} of ${p.count})…", style = MetaText, modifier = Modifier.padding(top = 4.dp))
        }
        if (state.importNotes.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            for (note in state.importNotes) Text(note, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = actions.onImport, enabled = state.importing == null && !state.settings.adbFolder) { Text("Import files") }
            if (files != null && files.states.values.any { it !is FileState.Missing } && !files.fromAdbFolder) {
                OutlinedButton(onClick = actions.onDeleteFiles, enabled = state.importing == null) { Text("Delete files") }
            }
        }
        if (state.settings.adbFolder) {
            Text(
                "Reading the adb folder (Android/data/…/files/duplex). Turn it off in Talk settings to import.",
                style = MetaText,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun LicenseCard(onAccept: () -> Unit) {
    var understood by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
    ) {
        Text("A non-commercial research model", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "Talk runs MAdel121/LFM3-Audio-2B-Full-Duplex: LiquidAI's LFM3-Audio-2B with a LoRA adapter, " +
                "an ear head and backchannel clips added. The base model is under the LFM Open License, but " +
                "the adapter, the ear head and the clips are released for non-commercial research only, so " +
                "treat the merged model as non-commercial. Read both license texts in the release before you " +
                "use it.\n\nAether Chat does not download or share these files: you convert and import your own. " +
                "Everything runs on this phone. Headphones sound best; on the phone's speaker the phone's echo cancellation keeps the model from hearing itself.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(
            Modifier.fillMaxWidth().clickable { understood = !understood }.padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = understood, onCheckedChange = { understood = it })
            Text("I understand and will use it for non-commercial research only.", style = MaterialTheme.typography.bodyMedium)
        }
        Button(onClick = onAccept, enabled = understood, modifier = Modifier.padding(top = 8.dp)) { Text("Continue") }
    }
}

@Composable
private fun FileRow(role: DuplexRole, state: FileState?, checking: Boolean) {
    val (icon, tint, detail) = when (state) {
        null -> Triple(Icons.Outlined.RadioButtonUnchecked, MaterialTheme.colorScheme.outline, if (checking) "Checking…" else "")
        FileState.Missing -> Triple(Icons.Outlined.RadioButtonUnchecked, MaterialTheme.colorScheme.outline, "Missing")
        is FileState.Tested -> Triple(Icons.Outlined.CheckCircle, MaterialTheme.colorScheme.primary, "The tested build")
        is FileState.Other -> Triple(Icons.Outlined.WarningAmber, MaterialTheme.colorScheme.tertiary, state.warning)
        is FileState.Bad -> Triple(Icons.Outlined.ErrorOutline, MaterialTheme.colorScheme.error, state.reason)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(role.label, style = MaterialTheme.typography.bodyLarge)
            if (detail.isNotEmpty()) Text(detail, style = MetaText)
        }
    }
}

// ------------------------------------------------------------------ the talk

@Composable
private fun TalkMain(state: TalkUiState, actions: TalkActions) {
    val talk = state.talk
    Column(Modifier.fillMaxSize()) {
        StatusHeader(state)
        if (state.hot && talk is TalkState.Talking) {
            Notice(Icons.Outlined.Thermostat, "The phone is warm; replies may stutter.")
        }
        state.files?.takeIf { !it.tested && it.complete && !state.active && talk !is TalkState.Ended }?.let {
            Notice(Icons.Outlined.WarningAmber, "These files are not the tested build: timing and drift were never measured.")
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val turns = state.live.turns
            if (talk is TalkState.Ended) {
                EndCard(talk, state, actions)
            } else if (talk is TalkState.Failed) {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                    Text(talk.message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                }
            } else if (turns.isEmpty() && state.heard.isEmpty()) {
                Text(
                    when (talk) {
                        is TalkState.Talking -> "Talk whenever you like. The model answers when you finish, and murmurs while you speak."
                        TalkState.Opening -> "Loading the model (about 1.3 GB)…"
                        else -> "No push-to-talk: the phone listens all the time, and the model decides when to answer."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                )
            } else {
                Captions(turns, state.heard)
            }
        }
        if (talk is TalkState.Talking) {
            state.heardProblem?.let { Notice(Icons.Outlined.WarningAmber, it) }
            val live = state.live
            TalkMetrics(
                talkMetrics(live.stats, live.textTokens, live.turns, live.positions, live.contextLength, state.now - talk.startedAtMs, live.stepMs, live.recentStepMs, live.device),
            )
        }
        BottomBar(state, actions)
    }
}

@Composable
private fun StatusHeader(state: TalkUiState) {
    val talk = state.talk
    val live = state.live
    val speaking = live.turns.any { it.open && !it.backchannel }
    val murmur = live.turns.any { it.open && it.backchannel }
    val (words, level) = when (talk) {
        TalkState.Opening -> "Loading…" to 0f
        is TalkState.Talking -> when {
            speaking -> "Speaking" to live.outLevel
            murmur -> "Mm-hm" to live.outLevel
            else -> "Listening" to live.micLevel
        }
        TalkState.Stopping -> "Stopping…" to 0f
        is TalkState.Ended -> "Ended" to 0f
        else -> "Ready" to 0f
    }
    Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        LevelRing(level, active = talk is TalkState.Talking, speaking = speaking || murmur)
        Spacer(Modifier.height(8.dp))
        Text(words, style = MaterialTheme.typography.titleMedium)
        if (talk is TalkState.Talking) {
            val elapsed = (state.now - talk.startedAtMs).coerceAtLeast(0)
            val left = talkSecondsLeft(live.positions, live.contextLength, elapsed)
            Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 8.dp)) {
                LinearProgressIndicator(progress = { talkRoomUsed(live.positions, live.contextLength) }, Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(clock(elapsed / 1000), style = MetaText, modifier = Modifier.weight(1f))
                    Text("about ${clock(left.toLong())} left", style = MetaText)
                }
            }
        }
    }
}

/** A ring that follows the microphone while listening and the speech while speaking (DE2). */
@Composable
private fun LevelRing(level: Float, active: Boolean, speaking: Boolean) {
    val shown by animateFloatAsState(if (active) (level * 6f).coerceIn(0f, 1f) else 0f, label = "level")
    val color = if (speaking) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val base = size.minDimension * 0.30f
            drawCircle(track, radius = base + size.minDimension * 0.18f)
            drawCircle(color.copy(alpha = 0.25f), radius = base + size.minDimension * 0.18f * shown)
            drawCircle(color, radius = base, style = if (active) Stroke(width = 6f) else Stroke(width = 3f))
        }
        Icon(Icons.Outlined.Mic, null, tint = color, modifier = Modifier.size(36.dp))
    }
}

/** The model's turns and what the user said ([heard]), in the order they happened. */
@Composable
private fun Captions(turns: List<TalkTurn>, heard: List<HeardLine> = emptyList()) {
    val rows: List<Any> = remember(turns, heard) {
        (turns.map { (it.startSeconds * 1000).toLong() to it } + heard.map { it.atMs to it }).sortedBy { it.first }.map { it.second }
    }
    val list = rememberLazyListState()
    LaunchedEffect(rows.size, turns.lastOrNull()?.text, heard.lastOrNull()?.text) {
        if (rows.isNotEmpty()) list.animateScrollToItem(rows.size - 1)
    }
    LazyColumn(state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), modifier = Modifier.fillMaxSize()) {
        items(rows, key = { r -> if (r is HeardLine) "you-${r.id}" else "model-${(r as TalkTurn).index}" }) { r ->
            when (r) {
                is HeardLine -> HeardRow(r)
                is TalkTurn -> TurnRow(r.startSeconds, r.backchannel, r.text, r.open)
            }
        }
    }
}

/** A line the user said, on the right, as the recognizer heard it. */
@Composable
private fun HeardRow(line: HeardLine) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.End) {
        Text("You · %.1f s".format(line.atMs / 1000.0), style = MetaText)
        Text(
            line.text,
            style = MaterialTheme.typography.bodyLarge,
            fontStyle = if (line.final) FontStyle.Normal else FontStyle.Italic,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = if (line.final) 1f else 0.7f),
            modifier = Modifier.padding(top = 2.dp, start = 48.dp).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

/** The numbers under a talk: whether the engine keeps up, and how fast it writes. */
data class TalkMetricsLine(
    val stepsPerSecond: Double,
    val latePercent: Double,
    val slowestMs: Double,
    val textTokensPerSecond: Double?,
    val positions: Int,
    val contextLength: Int,
    val underruns: Int,
    val micDropped: Long,
    /** The engine's average step time (the app's measure), and over the last 2 s; 0 when not measured. */
    val stepMs: Double = 0.0,
    val recentStepMs: Double = 0.0,
    /** Where the LM runs ("CPU", "GPU", "DSP"); empty when unknown. */
    val device: String = "",
)

/** [elapsedMs] of wall time; the text rate is over the seconds the model spoke its answers. */
fun talkMetrics(
    stats: TalkStats,
    textTokens: Int,
    turns: List<TalkTurn>,
    positions: Int,
    contextLength: Int,
    elapsedMs: Long,
    stepMs: Double = 0.0,
    recentStepMs: Double = 0.0,
    device: String = "",
): TalkMetricsLine {
    val speaking = turns.filter { !it.backchannel }.sumOf { it.audioSamples } / 24_000.0
    return TalkMetricsLine(
        stepsPerSecond = if (elapsedMs > 0) stats.steps * 1000.0 / elapsedMs else 0.0,
        latePercent = if (stats.steps > 0) stats.lateSteps * 100.0 / stats.steps else 0.0,
        slowestMs = stats.maxStepMs,
        textTokensPerSecond = if (speaking >= 1.0) textTokens / speaking else null,
        positions = positions,
        contextLength = contextLength,
        underruns = stats.underruns,
        micDropped = stats.micDropped,
        stepMs = stepMs,
        recentStepMs = recentStepMs,
        device = device,
    )
}

@Composable
private fun TalkMetrics(m: TalkMetricsLine) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        if (m.stepMs > 0) {
            Text(
                (if (m.device.isNotEmpty()) "${m.device} · " else "") + "step %.0f ms avg".format(m.stepMs) + (if (m.recentStepMs > 0) " · %.0f now".format(m.recentStepMs) else "") +
                    " · of 80 ms · slowest %.0f".format(m.slowestMs),
                style = MetaText,
            )
        }
        Text(
            "%.1f/12.5 steps/s · %.1f%% late".format(m.stepsPerSecond, m.latePercent) +
                (m.textTokensPerSecond?.let { " · speaking %.1f tok/s".format(it) } ?: ""),
            style = MetaText,
        )
        Text(
            (if (m.stepMs > 0) "" else "slowest step %.0f ms · ".format(m.slowestMs)) +
                "${m.positions}/${m.contextLength} pos · ${m.underruns} underruns · ${m.micDropped} drops",
            style = MetaText,
        )
    }
}

@Composable
private fun TurnRow(startSeconds: Double, backchannel: Boolean, text: String, open: Boolean) {
    val at = "%.1f s".format(startSeconds)
    if (backchannel) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "mm-hm",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(at, style = MetaText)
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(at, style = MetaText)
        Text(
            text.trim().ifEmpty { "…" },
            style = MaterialTheme.typography.bodyLarge,
            color = if (open) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            modifier = Modifier.padding(top = 2.dp).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun EndCard(ended: TalkState.Ended, state: TalkUiState, actions: TalkActions) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        ) {
            Text(endReasonText(ended.reason, ended.error), style = MaterialTheme.typography.titleMedium)
            val seconds = (ended.result.endedAtMs - ended.result.startedAtMs) / 1000
            val answers = ended.result.turns.count { !it.backchannel }
            val murmurs = ended.result.turns.count { it.backchannel }
            Text(
                "${clock(seconds)} · $answers ${if (answers == 1) "answer" else "answers"} · $murmurs ${if (murmurs == 1) "murmur" else "murmurs"}" +
                    if (ended.result.stats.steps > 0) " · ${ended.result.stats.lateSteps} of ${ended.result.stats.steps} steps late" else "",
                style = MetaText,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (ended.reason == TalkEnd.CONTEXT && state.settings.context < 8192) {
                Text("A longer talk needs a larger context (Talk settings).", style = MetaText, modifier = Modifier.padding(top = 4.dp))
            }
        }
        val r = ended.result
        if (r.stats.steps > 0) {
            TalkMetrics(talkMetrics(r.stats, r.textTokens, r.turns, r.positions, r.contextLength, r.endedAtMs - r.startedAtMs, r.stepMs, device = r.device))
        }
        state.heardProblem?.let { Notice(Icons.Outlined.WarningAmber, it) }
        if (r.turns.isNotEmpty() || state.heard.isNotEmpty()) Box(Modifier.weight(1f)) { Captions(r.turns, state.heard) }
    }
}

@Composable
private fun Notice(icon: ImageVector, text: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun BottomBar(state: TalkUiState, actions: TalkActions) {
    val talk = state.talk
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when (talk) {
            is TalkState.Talking, TalkState.Stopping -> {
                Button(onClick = actions.onStop, enabled = talk is TalkState.Talking, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Rounded.Stop, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Stop")
                }
            }
            TalkState.Opening -> Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Loading…") }
            else -> {
                val route = state.route
                val (line, ok) = when (route) {
                    is RouteState.Ready -> if (route.headset.kind == HeadsetKind.SPEAKER) "Phone speaker and microphone · headphones sound best" to true else "${route.headset.kind.label}${route.headset.name.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}" to true
                    is RouteState.Unsupported -> "Bluetooth headsets are not supported yet (latency and call-quality audio). Use wired or USB headphones." to false
                    RouteState.NoHeadphones -> "Plug in headphones: with the speaker the model hears itself." to false
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                    Icon(Icons.Outlined.Headphones, null, Modifier.size(18.dp), tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text(line, style = MetaText)
                }
                Button(onClick = actions.onStart, enabled = ok, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text(if (talk is TalkState.Ended || talk is TalkState.Failed) "Start again" else "Start")
                }
                if (talk is TalkState.Idle || talk is TalkState.Ready) {
                    Text("The phone asks for the microphone the first time: it listens only during a talk.", style = MetaText, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ settings

@Composable
private fun TalkSettingsDialog(state: TalkUiState, actions: TalkActions, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Talk settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Length", style = MaterialTheme.typography.titleSmall)
                for ((value, label) in listOf(4096 to "About 2.5 minutes (4096)", 8192 to "About 5 minutes (8192): may stutter when the phone is warm")) {
                    Row(
                        Modifier.fillMaxWidth().clickable { actions.onContext(value) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = state.settings.context == value, onClick = { actions.onContext(value) })
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Run the model on", style = MaterialTheme.typography.titleSmall)
                Text("Takes effect at the next talk. The panel under a talk shows where it ran.", style = MetaText)
                for ((value, label) in listOf(
                    TalkDevice.AUTO to "Automatic: the GPU if it opens, else the CPU",
                    TalkDevice.GPU to "GPU",
                    TalkDevice.CPU to "CPU",
                    TalkDevice.DSP to "DSP (Hexagon NPU)",
                )) {
                    Row(
                        Modifier.fillMaxWidth().clickable { actions.onDevice(value) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = state.settings.device == value, onClick = { actions.onDevice(value) })
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SwitchRow("Murmurs", "The model says “mm-hm” while you talk.", state.settings.backchannels, actions.onBackchannels)
                SwitchRow(
                    "Show what you said",
                    if (state.canTranscribe) {
                        "Android's on-device speech recognition writes down your words. The model never sees them; it may slow a warm phone."
                    } else {
                        "This phone has no on-device speech recognition."
                    },
                    state.settings.transcribe && state.canTranscribe,
                    actions.onTranscribe,
                )
                SwitchRow(
                    "Keep the audio",
                    "Saves each talk's audio with its history, your voice included. Off by default.",
                    state.settings.record,
                    actions.onRecord,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SwitchRow(
                    "Developer: adb folder",
                    "Read the files from Android/data/dev.aether.chatapp/files/duplex (adb push) instead of the imported ones.",
                    state.settings.adbFolder,
                    actions.onAdbFolder,
                )
                if (BuildConfig.DEBUG) {
                    SwitchRow(
                        "Developer: allow Bluetooth",
                        "Lets Bluetooth headphones start a talk, with the phone's microphone, to measure the delay. Debug builds only.",
                        state.settings.bluetooth,
                        actions.onBluetooth,
                    )
                }
            }
        },
    )
}

// ------------------------------------------------------------------ history

@Composable
private fun TalkHistoryList(history: List<TalkSummary>, actions: TalkActions) {
    if (history.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Your talks will appear here.", style = MetaText)
        }
        return
    }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(history, key = { it.id }) { talk ->
            Column(Modifier.fillMaxWidth().clickable { actions.onOpenTalk(talk) }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(format.format(Date(talk.startedAt)), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (talk.audioPath != null) Icon(Icons.Outlined.Mic, "Audio kept", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    talk.firstAnswer ?: if (talk.murmurs > 0) "Murmurs only" else "No answer",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${clock((talk.endedAt - talk.startedAt) / 1000)} · ${talk.answers} ${if (talk.answers == 1) "answer" else "answers"} · " +
                        endReasonShort(talk.endReason),
                    style = MetaText,
                )
            }
        }
    }
}

@Composable
private fun TalkDetail(opened: OpenedTalk, actions: TalkActions) {
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = actions.onCloseTalk) { Text("All talks") }
            Spacer(Modifier.weight(1f))
            if (opened.summary.audioPath != null) {
                IconButton(onClick = { actions.onShareAudio(opened.summary.id) }) { Icon(Icons.Outlined.Share, "Share the audio") }
            }
            IconButton(onClick = { confirm = true }) { Icon(Icons.Outlined.DeleteOutline, "Delete the talk") }
        }
        Text(
            "${endReasonShort(opened.summary.endReason)} · ${clock((opened.summary.endedAt - opened.summary.startedAt) / 1000)}",
            style = MetaText,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), modifier = Modifier.weight(1f)) {
            items(opened.turns, key = { it.id }) { t -> TurnRow(t.startFrame * TalkTurn.FRAME_SECONDS, t.backchannel, t.text, false) }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    actions.onDeleteTalk(opened.summary.id)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
            title = { Text("Delete this talk?") },
            text = { Text(if (opened.summary.audioPath != null) "Its captions and its audio are deleted." else "Its captions are deleted.") },
        )
    }
}

private fun endReasonShort(name: String): String = when (runCatching { TalkEnd.valueOf(name) }.getOrNull()) {
    TalkEnd.STOPPED -> "you stopped"
    TalkEnd.CLOSED -> "the model ended it"
    TalkEnd.CONTEXT -> "reached its length"
    TalkEnd.HEADPHONES_REMOVED -> "headphones removed"
    TalkEnd.INTERRUPTED -> "interrupted"
    TalkEnd.MIC_LOST -> "microphone lost"
    TalkEnd.FAILED -> "failed"
    TalkEnd.AUDIO_ENDED -> "clip ended"
    null -> name.lowercase()
}
