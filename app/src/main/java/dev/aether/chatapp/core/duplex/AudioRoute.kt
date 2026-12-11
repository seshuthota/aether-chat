package dev.aether.chatapp.core.duplex

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What kind of output a talk uses (6.5). [SPEAKER] is the phone's own loudspeaker and
 * microphone, with the platform's echo cancellation (communication mode), so the model
 * does not hear itself; it is the fallback when no headphones are present.
 */
enum class HeadsetKind(val label: String) {
    WIRED("Wired headphones"),
    USB("USB headset"),
    BLUETOOTH("Bluetooth headset"),
    SPEAKER("Phone speaker"),
}

/** A headphone output the phone reports, with the headset's microphone when it has one. */
data class Headset(
    val kind: HeadsetKind,
    val name: String,
    val outputId: Int,
    val inputId: Int? = null,
)

/** Whether a talk may start, from the outputs present. */
sealed interface RouteState {
    /** No headphones: the model would hear itself (no echo cancellation). */
    data object NoHeadphones : RouteState

    /** Only Bluetooth headphones: not supported until T5 measures them. */
    data class Unsupported(val headset: Headset) : RouteState

    data class Ready(val headset: Headset) : RouteState
}

/**
 * The rules, without Android: which output types are headphones, and which
 * of them a talk may use. Wired and USB are supported from T4; Bluetooth
 * (A2DP or LE) waits for T5's measurement of its latency and of the SCO
 * switch (6.5), so it is shown but cannot start a talk.
 */
object HeadsetPolicy {
    fun kindOf(type: Int): HeadsetKind? = when (type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> HeadsetKind.WIRED
        AudioDeviceInfo.TYPE_USB_HEADSET -> HeadsetKind.USB
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> HeadsetKind.BLUETOOTH
        else -> null
    }

    fun supported(kind: HeadsetKind, allowBluetooth: Boolean = false): Boolean = kind != HeadsetKind.BLUETOOTH || allowBluetooth

    /**
     * The microphone for an output: the wired or USB headset's own input; for Bluetooth the phone's
     * own one. Left to the system, `VOICE_COMMUNICATION` picks the headset's SCO microphone, which
     * stays silent without a call link (measured 2026-12-04: the model heard nothing).
     */
    private fun inputTypeFor(kind: HeadsetKind): Int? = when (kind) {
        HeadsetKind.WIRED -> AudioDeviceInfo.TYPE_WIRED_HEADSET
        HeadsetKind.USB -> AudioDeviceInfo.TYPE_USB_HEADSET
        HeadsetKind.BLUETOOTH, HeadsetKind.SPEAKER -> AudioDeviceInfo.TYPE_BUILTIN_MIC
    }

    /**
     * A talk keeps the output it began on: it is lost only when that device is gone,
     * not when another one arrives or the phone would now pick a different one.
     */
    fun talkLost(begun: Int, present: Set<Int>): Boolean = begun !in present

    /**
     * `ACTION_AUDIO_BECOMING_NOISY` is about the device media plays on ([mediaOutputs]),
     * about a second before Android moves media to the speaker. It ends the talk only
     * when that device is the talk's own; an empty [mediaOutputs] (unknown) ends it, to be safe.
     */
    fun noisyEndsTalk(begun: Int, mediaOutputs: Set<Int>): Boolean = mediaOutputs.isEmpty() || begun in mediaOutputs

    /** One device as the policy sees it (type, id, name). */
    data class Device(val type: Int, val id: Int, val name: String)

    /**
     * Picks the route from the outputs and inputs present; a supported headset wins over Bluetooth,
     * and any usable headset wins over the phone's speaker (headphones sound better and need no
     * echo cancellation).
     * [allowBluetooth] (a debug build's developer switch) lets Bluetooth start a talk, with the
     * phone's own microphone pinned, so Android does not move to the headset's SCO one.
     */
    fun choose(outputs: List<Device>, inputs: List<Device>, allowBluetooth: Boolean = false): RouteState {
        val headsets = outputs.mapNotNull { d ->
            val kind = kindOf(d.type) ?: return@mapNotNull null
            val input = inputTypeFor(kind)?.let { t -> inputs.firstOrNull { it.type == t }?.id }
            Headset(kind, d.name, d.id, input)
        }
        val usable = headsets.firstOrNull { supported(it.kind) } ?: headsets.firstOrNull { supported(it.kind, allowBluetooth) }
        val speaker = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { d ->
            Headset(HeadsetKind.SPEAKER, d.name, d.id, inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }?.id)
        }
        return when {
            usable != null -> RouteState.Ready(usable)
            speaker != null -> RouteState.Ready(speaker)
            headsets.isNotEmpty() -> RouteState.Unsupported(headsets.first())
            else -> RouteState.NoHeadphones
        }
    }
}

/**
 * The phone's audio outputs as a [RouteState], kept current by an
 * [AudioDeviceCallback], and the devices to pin a talk to (DE5).
 */
class AudioRoute(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<RouteState> = _state.asStateFlow()

    private val _outputs = MutableStateFlow(outputIds())

    /** The ids of the outputs present now, for [TalkGuard] to see the talk's own device go. */
    val outputs: StateFlow<Set<Int>> = _outputs.asStateFlow()

    /** The output the current talk began on ([routeFor]); a talk keeps it to the end. */
    @Volatile
    var talkOutputId: Int? = null
        private set

    /** The developer switch (debug builds): Bluetooth headphones count as ready. */
    @Volatile
    var allowBluetooth: Boolean = false
        set(value) {
            field = value
            _state.value = read()
        }

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            _outputs.value = outputIds()
            _state.value = read()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            _outputs.value = outputIds()
            _state.value = read()
        }
    }

    init {
        audio.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
    }

    private fun outputIds(): Set<Int> = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapTo(HashSet()) { it.id }

    /**
     * The outputs media plays on now (API 33+); empty when the phone cannot say.
     * Read when `ACTION_AUDIO_BECOMING_NOISY` comes, while the leaving device is still listed.
     */
    fun mediaOutputIds(): Set<Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return emptySet()
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        return runCatching { audio.getAudioDevicesForAttributes(media).mapTo(HashSet()) { it.id } }.getOrDefault(emptySet())
    }

    private fun read(): RouteState {
        fun list(flag: Int) = audio.getDevices(flag).map {
            HeadsetPolicy.Device(it.type, it.id, it.productName?.toString().orEmpty())
        }
        return HeadsetPolicy.choose(list(AudioManager.GET_DEVICES_OUTPUTS), list(AudioManager.GET_DEVICES_INPUTS), allowBluetooth)
    }

    /**
     * The devices to pass to `Duplex.start` for [headset] (null where the phone no longer has one).
     * The speaker plays as a voice call ([AudioAttributes.USAGE_VOICE_COMMUNICATION]): with
     * [beginSpeaker]'s communication mode, that is what turns on the echo canceller.
     */
    fun routeFor(headset: Headset): TalkRoute {
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val speaker = headset.kind == HeadsetKind.SPEAKER
        talkOutputId = headset.outputId
        return TalkRoute(
            input = headset.inputId?.let { id -> inputs.firstOrNull { it.id == id } },
            output = outputs.firstOrNull { it.id == headset.outputId },
            usage = if (speaker) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA,
        )
    }

    /** The mode before [beginSpeaker], restored by [endSpeaker]; null when no speaker talk is on. */
    @Volatile
    private var savedMode: Int? = null

    /** A speaker talk is on: [TalkGuard] does not end it when headphones come or go. */
    val speakerActive: Boolean get() = savedMode != null

    /**
     * Puts the phone in communication mode on its loudspeaker, before the microphone opens:
     * `VOICE_COMMUNICATION` input then gets the platform's echo canceller, so the model does not
     * hear its own voice. Undone by [endSpeaker].
     */
    @Synchronized
    fun beginSpeaker() {
        if (savedMode != null) return
        savedMode = audio.mode
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        val speaker = audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        if (speaker == null || !audio.setCommunicationDevice(speaker)) Log.w(TAG, "could not route the talk to the speaker")
        Log.i(TAG, "speaker talk: communication mode on")
    }

    /** Leaves [beginSpeaker]'s communication mode; does nothing if it is not on. */
    @Synchronized
    fun endSpeaker() {
        val mode = savedMode ?: return
        savedMode = null
        audio.clearCommunicationDevice()
        audio.mode = mode
        Log.i(TAG, "speaker talk: communication mode off")
    }

    private companion object {
        const val TAG = "AudioRoute"
    }
}

/**
 * Ends a talk when its audio goes away (6.5): headphones unplugged
 * (`ACTION_AUDIO_BECOMING_NOISY`, or the talk's headset no longer present) stop it as
 * [TalkEnd.HEADPHONES_REMOVED], before the speaker feeds the model its own
 * voice; a loss of the audio focus (a call, another app) as
 * [TalkEnd.INTERRUPTED]. A duck-only loss (a notification sound) does not.
 * A talk keeps the output it began on: another one arriving or leaving does
 * not end or move it. A speaker talk watches only the focus, and its end leaves communication
 * mode ([AudioRoute.endSpeaker]). Watches [DuplexHost.state] for the whole
 * process, like `TalkService`.
 */
object TalkGuard {
    private const val TAG = "TalkGuard"

    fun watch(context: Context, host: DuplexHost, route: AudioRoute, scope: CoroutineScope) {
        val app = context.applicationContext
        val audio = app.getSystemService(AudioManager::class.java)
        var release: (() -> Unit)? = null

        fun end(reason: TalkEnd) {
            Log.i(TAG, "ending the talk: $reason")
            scope.launch { host.stop(reason) }
        }

        scope.launch {
            host.state.collect { state ->
                val talking = state is TalkState.Talking
                if (talking && (state as TalkState.Talking).guarded && release == null && route.speakerActive) {
                    // The speaker talk: no headphones to lose, only the audio focus.
                    val focus = focusRequest(AudioAttributes.USAGE_VOICE_COMMUNICATION) { end(TalkEnd.INTERRUPTED) }
                    if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) end(TalkEnd.INTERRUPTED)
                    release = {
                        audio.abandonAudioFocusRequest(focus)
                        route.endSpeaker()
                    }
                } else if (talking && state.guarded && release == null) {
                    // The output the talk began on: it keeps it, whatever comes or goes besides.
                    val begun = route.talkOutputId
                    val noisy = object : BroadcastReceiver() {
                        override fun onReceive(c: Context, intent: Intent) {
                            if (intent.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
                            val media = route.mediaOutputIds()
                            if (begun == null || HeadsetPolicy.noisyEndsTalk(begun, media)) {
                                end(TalkEnd.HEADPHONES_REMOVED)
                            } else {
                                Log.i(TAG, "another output is leaving ($media); the talk keeps $begun")
                            }
                        }
                    }
                    ContextCompat.registerReceiver(
                        app,
                        noisy,
                        IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                    val focus = focusRequest(AudioAttributes.USAGE_MEDIA) { end(TalkEnd.INTERRUPTED) }
                    if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                        // A call is going on: the talk cannot have the audio.
                        end(TalkEnd.INTERRUPTED)
                    }
                    // Only the talk's own headset going ends it; a new one arriving does not.
                    val unplugged = scope.launch {
                        route.outputs.collect { present ->
                            if (begun == null || HeadsetPolicy.talkLost(begun, present)) end(TalkEnd.HEADPHONES_REMOVED)
                        }
                    }
                    release = {
                        runCatching { app.unregisterReceiver(noisy) }
                        audio.abandonAudioFocusRequest(focus)
                        unplugged.cancel()
                    }
                } else if (!talking && state !is TalkState.Stopping) {
                    release?.invoke()
                    release = null
                }
            }
        }
    }

    /** Focus for a talk; a loss (a call, another app) calls [lost], a duck-only loss does not. */
    private fun focusRequest(usage: Int, lost: () -> Unit): AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> lost()
                }
            }
            .build()
}
