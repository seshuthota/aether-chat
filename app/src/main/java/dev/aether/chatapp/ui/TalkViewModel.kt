package dev.aether.chatapp.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.core.data.TalkSummary
import dev.aether.chatapp.core.data.TalkTurnEntity
import dev.aether.chatapp.core.duplex.DuplexSet
import dev.aether.chatapp.core.duplex.ImportResult
import dev.aether.chatapp.core.duplex.LiveTalk
import dev.aether.chatapp.core.duplex.RouteState
import dev.aether.chatapp.core.duplex.TalkEnd
import dev.aether.chatapp.core.duplex.TalkDevice
import dev.aether.chatapp.core.duplex.TalkOptions
import dev.aether.chatapp.core.duplex.HeardLine
import dev.aether.chatapp.core.duplex.HeadsetKind
import dev.aether.chatapp.core.duplex.TalkRecorder
import dev.aether.chatapp.core.duplex.UserTranscriber
import dev.aether.chatapp.core.duplex.TalkState
import dev.aether.chatapp.core.duplex.TalkStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TalkTab { TALK, HISTORY }

/** One file of an import in progress ([index] of [count]). */
data class ImportProgress(val name: String, val done: Long, val total: Long?, val index: Int, val count: Int)

data class TalkSettings(
    val context: Int = 4096,
    val backchannels: Boolean = true,
    val record: Boolean = false,
    val adbFolder: Boolean = false,
    val bluetooth: Boolean = false,
    /** Android's on-device recognizer writes down what the user says. */
    val transcribe: Boolean = true,
    val device: TalkDevice = TalkDevice.AUTO,
)

/** A past talk opened from the history. */
data class OpenedTalk(val summary: TalkSummary, val turns: List<TalkTurnEntity>)

data class TalkUiState(
    val tab: TalkTab = TalkTab.TALK,
    val talk: TalkState = TalkState.Idle,
    val live: LiveTalk = LiveTalk(),
    val files: DuplexSet? = null,
    val checkingFiles: Boolean = false,
    val licenseAcceptedAt: Long? = null,
    val importing: ImportProgress? = null,
    /** What the last import found, one line per file. */
    val importNotes: List<String> = emptyList(),
    val route: RouteState = RouteState.NoHeadphones,
    val settings: TalkSettings = TalkSettings(),
    /** More than 5% of the last 10 s of steps ran late (6.6). */
    val hot: Boolean = false,
    val history: List<TalkSummary> = emptyList(),
    val opened: OpenedTalk? = null,
    val now: Long = 0,
    /** What the user said in the current or last talk (not kept in the history). */
    val heard: List<HeardLine> = emptyList(),
    /** Why the transcript is missing, when it is. */
    val heardProblem: String? = null,
    /** Whether this phone has the on-device recognizer. */
    val canTranscribe: Boolean = true,
) {
    /** A talk in progress (or loading) owns the screen whatever the files say. */
    val active: Boolean
        get() = talk is TalkState.Opening || talk is TalkState.Talking || talk is TalkState.Stopping

    /** The license or a file is missing: the setup shows instead of Start. */
    val needsSetup: Boolean get() = !active && (licenseAcceptedAt == null || files?.complete != true)
}

/**
 * The Talk screen (aether-chat-duplex.md 6.6) over the app's DuplexHost.
 * A talk outlives this view model: it belongs to the host and TalkService,
 * and the open and start run in the container's scope, not this one.
 */
class TalkViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as AetherChatApp).container
    private val host = container.duplexHost
    private val files = container.duplexFiles
    private val settingsStore = container.appSettings

    /** Opening a talk takes seconds and cannot be cancelled: it must not die with the screen. */
    private val talkScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(TalkUiState(now = System.currentTimeMillis()))
    val state: StateFlow<TalkUiState> = _state.asStateFlow()

    private val hotWindow = HotWindow()

    /** The user's side of the talk in progress; stopped when the talk ends. */
    private val transcriber = UserTranscriber(app)

    init {
        _state.update { it.copy(canTranscribe = UserTranscriber.available(app)) }
        viewModelScope.launch {
            host.state.collect { s ->
                _state.update { it.copy(talk = s) }
                if (s !is TalkState.Talking && s !is TalkState.Opening) stopTranscript()
            }
        }
        viewModelScope.launch { transcriber.lines.collect { l -> _state.update { it.copy(heard = l) } } }
        viewModelScope.launch { transcriber.problem.collect { p -> _state.update { it.copy(heardProblem = p) } } }
        viewModelScope.launch {
            settingsStore.talkDevice.collect { v ->
                val d = TalkDevice.entries.firstOrNull { it.name == v } ?: TalkDevice.AUTO
                _state.update { it.copy(settings = it.settings.copy(device = d)) }
            }
        }
        viewModelScope.launch { settingsStore.talkTranscribe.collect { v -> _state.update { it.copy(settings = it.settings.copy(transcribe = v)) } } }
        viewModelScope.launch {
            host.live.collect { live ->
                val hot = hotWindow.add(System.currentTimeMillis(), live.stats)
                _state.update { it.copy(live = live, hot = hot) }
            }
        }
        viewModelScope.launch { files.set.collect { set -> _state.update { it.copy(files = set) } } }
        viewModelScope.launch { container.audioRoute.state.collect { r -> _state.update { it.copy(route = r) } } }
        viewModelScope.launch { container.talkHistory.summaries.collect { h -> _state.update { it.copy(history = h) } } }
        viewModelScope.launch {
            settingsStore.duplexLicenseAcceptedAt.collect { at -> _state.update { it.copy(licenseAcceptedAt = at) } }
        }
        viewModelScope.launch { settingsStore.talkContext.collect { v -> _state.update { it.copy(settings = it.settings.copy(context = v)) } } }
        viewModelScope.launch { settingsStore.talkBackchannels.collect { v -> _state.update { it.copy(settings = it.settings.copy(backchannels = v)) } } }
        viewModelScope.launch { settingsStore.talkRecord.collect { v -> _state.update { it.copy(settings = it.settings.copy(record = v)) } } }
        viewModelScope.launch { settingsStore.talkAdbFolder.collect { v -> _state.update { it.copy(settings = it.settings.copy(adbFolder = v)) } } }
        viewModelScope.launch { settingsStore.talkBluetooth.collect { v -> _state.update { it.copy(settings = it.settings.copy(bluetooth = v)) } } }
        // The clock for the elapsed time and the time left.
        viewModelScope.launch {
            while (true) {
                _state.update { it.copy(now = System.currentTimeMillis()) }
                delay(if (_state.value.talk is TalkState.Talking) 500 else 5_000)
            }
        }
        checkFiles()
    }

    fun checkFiles() {
        viewModelScope.launch {
            _state.update { it.copy(checkingFiles = true) }
            runCatching { files.check() }
            _state.update { it.copy(checkingFiles = false) }
        }
    }

    fun setTab(tab: TalkTab) = _state.update { it.copy(tab = tab, opened = null) }

    fun acceptLicense() {
        viewModelScope.launch { settingsStore.acceptDuplexLicense(System.currentTimeMillis()) }
    }

    /** Imports the picked files one by one; each is identified by its content. */
    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val notes = mutableListOf<String>()
            for ((i, uri) in uris.withIndex()) {
                val name = query(uri, OpenableColumns.DISPLAY_NAME) { getString(0) } ?: "file ${i + 1}"
                val size = query(uri, OpenableColumns.SIZE) { if (isNull(0)) null else getLong(0) }
                _state.update { it.copy(importing = ImportProgress(name, 0, size, i, uris.size)) }
                val note = runCatching {
                    files.import(name, size, { resolver.openInputStream(uri) }) { done, total ->
                        _state.update { it.copy(importing = ImportProgress(name, done, total, i, uris.size)) }
                    }
                }.fold(
                    onSuccess = { r ->
                        when (r) {
                            is ImportResult.Imported ->
                                "$name: ${r.role.label.lowercase()}" + if (r.tested) ", the tested build." else ". ${r.warning}"
                            is ImportResult.Refused -> "$name: not imported. ${r.reason}"
                        }
                    },
                    onFailure = { e -> "$name: not imported. ${e.message}" },
                )
                notes += note
            }
            _state.update { it.copy(importing = null, importNotes = notes) }
        }
    }

    private fun <T> query(uri: Uri, column: String, read: android.database.Cursor.() -> T?): T? = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(column), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.read() else null }
    }.getOrNull()

    fun deleteFiles() {
        viewModelScope.launch {
            files.delete()
            _state.update { it.copy(importNotes = emptyList()) }
        }
    }

    fun setContext(value: Int) = viewModelScope.launch { settingsStore.setTalkContext(value) }
    fun setBackchannels(value: Boolean) = viewModelScope.launch { settingsStore.setTalkBackchannels(value) }
    fun setRecord(value: Boolean) = viewModelScope.launch { settingsStore.setTalkRecord(value) }

    fun setDevice(value: TalkDevice) = viewModelScope.launch { settingsStore.setTalkDevice(value.name) }

    fun setTranscribe(value: Boolean) = viewModelScope.launch { settingsStore.setTalkTranscribe(value) }

    fun setBluetooth(value: Boolean) = viewModelScope.launch { settingsStore.setTalkBluetooth(value) }

    fun setAdbFolder(value: Boolean) = viewModelScope.launch {
        settingsStore.setTalkAdbFolder(value)
        files.check()
    }

    /**
     * Opens and starts a talk on the headphones present, else on the phone's
     * speaker (communication mode, for the echo canceller). The screen asks for
     * RECORD_AUDIO first.
     */
    fun start() {
        val headset = (_state.value.route as? RouteState.Ready)?.headset ?: return
        talkScope.launch {
            host.dismiss()
            val s = _state.value.settings
            val options = TalkOptions(context = s.context, backchannels = s.backchannels, device = s.device)
            if (host.open(options).isFailure) return@launch
            val route = withContext(Dispatchers.Default) { container.audioRoute.routeFor(headset) }
            hotWindow.clear()
            _state.update { it.copy(heard = emptyList(), heardProblem = null) }
            // Before the microphone opens: the echo canceller comes with communication mode.
            if (headset.kind == HeadsetKind.SPEAKER) container.audioRoute.beginSpeaker()
            val started = host.start(route, recorder = if (s.record) TalkRecorder(s.context) else null)
            val talking = host.state.value as? TalkState.Talking
            if (started.isFailure) container.audioRoute.endSpeaker()
            if (started.isSuccess && talking != null && s.transcribe) {
                host.inputTap = transcriber::feed
                transcriber.start()
            }
        }
    }

    fun stop() {
        talkScope.launch { host.stop(TalkEnd.STOPPED) }
    }

    fun dismiss() {
        talkScope.launch { host.dismiss() }
    }

    fun openTalk(summary: TalkSummary) {
        viewModelScope.launch {
            val turns = container.talkHistory.turns(summary.id)
            _state.update { it.copy(opened = OpenedTalk(summary, turns)) }
        }
    }

    fun closeTalk() = _state.update { it.copy(opened = null) }

    fun deleteTalk(id: Long) {
        viewModelScope.launch {
            container.talkHistory.delete(id)
            _state.update { it.copy(opened = null) }
        }
    }

    /** The recording's file, for sharing. */
    suspend fun audioOf(id: Long): String? = container.talkHistory.talk(id)?.audioPath

    private fun stopTranscript() {
        host.inputTap = null
        transcriber.stop()
    }

    override fun onCleared() {
        stopTranscript()
        // talkScope is left alone: an open in flight finishes and the host owns the talk.
        super.onCleared()
    }
}

/**
 * "The phone is warm" (6.6): more than 5% of the steps of the last 10 s ran
 * late (DE4). Fed the live stats as they arrive (about once a second).
 */
class HotWindow(private val windowMs: Long = 10_000, private val share: Double = 0.05, private val minSteps: Long = 50) {
    private val samples = ArrayDeque<Triple<Long, Long, Long>>()

    fun add(now: Long, stats: TalkStats): Boolean {
        val last = samples.lastOrNull()
        if (last == null || stats.steps != last.second || stats.lateSteps != last.third) {
            if (last != null && stats.steps < last.second) samples.clear() // a new talk
            samples.addLast(Triple(now, stats.steps, stats.lateSteps))
        }
        while (samples.size > 1 && now - samples[1].first >= windowMs) samples.removeFirst()
        val first = samples.firstOrNull() ?: return false
        val steps = stats.steps - first.second
        val late = stats.lateSteps - first.third
        return steps >= minSteps && late > share * steps
    }

    fun clear() = samples.clear()
}

/**
 * The time left in seconds: the room (the context less its last 256
 * positions) over the rate seen so far, or the nominal 25 positions a
 * second before there are 3 s to measure.
 */
fun talkSecondsLeft(positions: Int, contextLength: Int, elapsedMs: Long, startPositions: Int = 0): Int {
    if (contextLength <= 0) return 0
    val room = (contextLength - 256 - positions).coerceAtLeast(0)
    val used = positions - startPositions
    val rate = if (elapsedMs >= 3_000 && used > 0) used * 1000.0 / elapsedMs else 25.0
    return (room / rate).toInt()
}

/** The share of the talk's room used, for the bar. */
fun talkRoomUsed(positions: Int, contextLength: Int): Float =
    if (contextLength <= 256) 0f else (positions.toFloat() / (contextLength - 256)).coerceIn(0f, 1f)

/** Why it ended, as the end card says it (6.6). */
fun endReasonText(reason: TalkEnd, error: String?): String = when (reason) {
    TalkEnd.STOPPED -> "You stopped the talk."
    TalkEnd.CLOSED -> "The model ended the conversation."
    TalkEnd.CONTEXT -> "The talk reached its length."
    TalkEnd.HEADPHONES_REMOVED -> "The headphones were removed."
    TalkEnd.INTERRUPTED -> "Interrupted by a call or another app."
    TalkEnd.MIC_LOST -> "The microphone was lost."
    TalkEnd.AUDIO_ENDED -> "The clip ended."
    TalkEnd.FAILED -> "The talk failed: ${error ?: "unknown error"}"
}

/** m:ss */
fun clock(seconds: Long): String = "%d:%02d".format(seconds / 60, seconds % 60)
