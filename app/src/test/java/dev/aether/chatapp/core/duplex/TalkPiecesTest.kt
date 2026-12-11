package dev.aether.chatapp.core.duplex

import android.media.AudioDeviceInfo
import dev.aether.chatapp.core.data.TALK_TABLES_SQL
import dev.aether.chatapp.core.data.TalkDao
import dev.aether.chatapp.core.data.TalkEntity
import dev.aether.chatapp.core.data.TalkSummary
import dev.aether.chatapp.core.data.TalkTurnEntity
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import dev.aether.chatapp.core.engine.EngineReservation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The route rules, the recorder's WAV layout, the history and the v4 schema. */
class TalkPiecesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    // ------------------------------------------------------------ headphones (6.5)

    private fun dev(type: Int, id: Int, name: String = "d$id") = HeadsetPolicy.Device(type, id, name)

    @Test
    fun withoutHeadphonesThePhonesSpeakerAndMicrophoneAreReady() {
        val outputs = listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 1, "Speaker"), dev(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, 2))
        val inputs = listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_MIC, 3))
        assertEquals(RouteState.Ready(Headset(HeadsetKind.SPEAKER, "Speaker", 1, 3)), HeadsetPolicy.choose(outputs, inputs))
        // Only an earpiece: nothing to talk on.
        assertEquals(RouteState.NoHeadphones, HeadsetPolicy.choose(listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, 2)), inputs))
    }

    @Test
    fun aTalkKeepsTheOutputItBeganOn() {
        // A Bluetooth talk (id 4): wired headphones (7) arriving do not end it.
        assertFalse(HeadsetPolicy.talkLost(4, setOf(1, 4, 7)))
        // The wired ones leaving again do not either.
        assertFalse(HeadsetPolicy.talkLost(4, setOf(1, 4)))
        // Its own headset going does.
        assertTrue(HeadsetPolicy.talkLost(4, setOf(1, 7)))
    }

    @Test
    fun becomingNoisyEndsOnlyTheTalkWhoseOutputIsLeaving() {
        // Media was on the talk's own headset: that one is leaving.
        assertTrue(HeadsetPolicy.noisyEndsTalk(4, setOf(4)))
        // Media was on other headphones plugged in mid-talk: the talk goes on.
        assertFalse(HeadsetPolicy.noisyEndsTalk(4, setOf(7)))
        // The phone cannot say (before Android 13): end it, to be safe.
        assertTrue(HeadsetPolicy.noisyEndsTalk(4, emptySet()))
    }

    @Test
    fun headphonesWinOverTheSpeaker() {
        val outputs = listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 1), dev(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, 7))
        val ready = HeadsetPolicy.choose(outputs, listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_MIC, 3)))
        assertTrue(ready is RouteState.Ready && ready.headset.kind == HeadsetKind.WIRED)
    }

    @Test
    fun wiredAndUsbHeadsetsAreReadyWithTheirOwnMicrophone() {
        val wired = HeadsetPolicy.choose(
            listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 1), dev(AudioDeviceInfo.TYPE_WIRED_HEADSET, 5, "Jack")),
            listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_MIC, 3), dev(AudioDeviceInfo.TYPE_WIRED_HEADSET, 6)),
        )
        assertEquals(RouteState.Ready(Headset(HeadsetKind.WIRED, "Jack", 5, 6)), wired)
        // Headphones without a microphone: the phone's own microphone (no pinned input).
        val plain = HeadsetPolicy.choose(listOf(dev(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, 7)), listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_MIC, 3)))
        assertEquals(RouteState.Ready(Headset(HeadsetKind.WIRED, "d7", 7, null)), plain)
        val usb = HeadsetPolicy.choose(listOf(dev(AudioDeviceInfo.TYPE_USB_HEADSET, 8)), listOf(dev(AudioDeviceInfo.TYPE_USB_HEADSET, 9)))
        assertEquals(RouteState.Ready(Headset(HeadsetKind.USB, "d8", 8, 9)), usb)
    }

    @Test
    fun bluetoothWaitsForItsMeasurementButAWiredOneWins() {
        val bt = HeadsetPolicy.choose(listOf(dev(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 4, "Buds")), emptyList())
        assertEquals(RouteState.Unsupported(Headset(HeadsetKind.BLUETOOTH, "Buds", 4)), bt)
        // Bluetooth without the switch, but the phone has its speaker: the speaker.
        val withSpeaker = HeadsetPolicy.choose(
            listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 1), dev(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 4)),
            emptyList(),
        )
        assertTrue(withSpeaker is RouteState.Ready && withSpeaker.headset.kind == HeadsetKind.SPEAKER)
        val both = HeadsetPolicy.choose(
            listOf(dev(AudioDeviceInfo.TYPE_BLE_HEADSET, 4), dev(AudioDeviceInfo.TYPE_USB_HEADSET, 8)),
            emptyList(),
        )
        assertTrue(both is RouteState.Ready && both.headset.kind == HeadsetKind.USB)
    }

    @Test
    fun theDeveloperSwitchLetsBluetoothStartWithThePhonesMicrophone() {
        val outputs = listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 1), dev(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 4, "Buds"))
        val inputs = listOf(dev(AudioDeviceInfo.TYPE_BUILTIN_MIC, 3), dev(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 5))
        assertEquals(RouteState.Ready(Headset(HeadsetKind.BLUETOOTH, "Buds", 4, 3)), HeadsetPolicy.choose(outputs, inputs, allowBluetooth = true))
        // Without the switch, the phone's speaker instead.
        assertEquals(RouteState.Ready(Headset(HeadsetKind.SPEAKER, "d1", 1, 3)), HeadsetPolicy.choose(outputs, inputs))
        // A wired one still wins with the switch on.
        val both = HeadsetPolicy.choose(outputs + dev(AudioDeviceInfo.TYPE_USB_HEADSET, 8), inputs, allowBluetooth = true)
        assertTrue(both is RouteState.Ready && both.headset.kind == HeadsetKind.USB)
    }

    // ------------------------------------------------------------ the recording (6.7)

    @Test
    fun aTurnIsPlacedAtItsStartFrame() {
        val rec = TalkRecorder(4096)
        rec.turnStart(10)
        rec.audio(FloatArray(1920) { 0.5f })
        rec.audio(FloatArray(1920) { -0.5f })
        rec.turnStart(30)
        rec.audio(FloatArray(100) { 1f })
        val right = rec.modelChannel()
        assertEquals(30 * 1920 + 100, right.size)
        assertEquals("silence before the first turn", 0, right[10 * 1920 - 1].toInt())
        assertEquals((0.5f * 32767).toInt(), right[10 * 1920].toInt())
        assertEquals((-0.5f * 32767).toInt(), right[11 * 1920].toInt())
        assertEquals(0, right[12 * 1920].toInt())
        assertEquals(32767, right[30 * 1920].toInt())
    }

    @Test
    fun theMicrophoneIsResampledTo24kHz() {
        val rec = TalkRecorder(4096)
        rec.input(FloatArray(1280) { 0.25f })
        rec.input(FloatArray(1280) { 0.25f })
        val left = rec.micAt24k()
        assertEquals(2560 * 3 / 2, left.size)
        assertTrue(left.all { it.toInt() == (0.25f * 32767).toInt() })
    }

    @Test
    fun theWavIsStereo24kHzAsLongAsTheLongerSide() {
        val rec = TalkRecorder(4096)
        rec.input(FloatArray(1600) { 0.1f }) // 0.1 s of microphone: 2400 samples at 24 kHz
        rec.turnStart(2)
        rec.audio(FloatArray(1920) { 0.2f }) // 2 × 1920 = 3840 on, so it ends at 5760
        val file = File(tmp.root, "talks/t.wav")
        rec.write(file)
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(file.readBytes(), 0, 4))
        assertEquals(2, b.getShort(22).toInt())
        assertEquals(24_000, b.getInt(24))
        assertEquals(16, b.getShort(34).toInt())
        val frames = b.getInt(40) / 4
        assertEquals(5760, frames)
        // Frame 0: microphone left, silence right; frame 5759: no microphone, the model right.
        assertEquals((0.1f * 32767).toInt(), b.getShort(44).toInt())
        assertEquals(0, b.getShort(46).toInt())
        assertEquals(0, b.getShort(44 + 5759 * 4).toInt())
        assertEquals((0.2f * 32767).toInt(), b.getShort(44 + 5759 * 4 + 2).toInt())
        assertEquals("nothing before the turn", 0, b.getShort(44 + 3839 * 4 + 2).toInt())
    }

    // ------------------------------------------------------------ the history

    private class FakeDao : TalkDao {
        val talks = mutableListOf<TalkEntity>()
        val turns = mutableListOf<TalkTurnEntity>()
        override suspend fun insert(talk: TalkEntity): Long {
            val t = talk.copy(id = talks.size + 1L)
            talks += t
            return t.id
        }

        override suspend fun insertTurns(turns: List<TalkTurnEntity>) {
            this.turns += turns
        }

        override fun summaries(): Flow<List<TalkSummary>> = MutableStateFlow(emptyList())
        override suspend fun talk(id: Long): TalkEntity? = talks.firstOrNull { it.id == id }
        override suspend fun turns(id: Long): List<TalkTurnEntity> = turns.filter { it.talkId == id }
        override suspend fun delete(id: Long) {
            talks.removeAll { it.id == id }
            turns.removeAll { it.talkId == id }
        }
    }

    private fun result(recording: TalkRecorder? = null) = TalkResult(
        turns = listOf(
            TalkTurn(0, 20, 25, backchannel = true, byItself = true, open = false, audioSamples = 1920),
            TalkTurn(1, 58, 118, backchannel = false, byItself = true, text = " Canberra. ", open = false, audioSamples = 60 * 1920L),
        ),
        frames = 131,
        positions = 294,
        contextLength = 4096,
        stats = TalkStats(steps = 131),
        startedAtMs = 1_000,
        endedAtMs = 11_480,
        filesTested = true,
        recording = recording,
    )

    @Test
    fun aTalkIsKeptWithItsTurns() = runBlocking {
        val dao = FakeDao()
        val history = TalkHistory(dao, File(tmp.root, "talks"), Dispatchers.Unconfined)
        val id = history.save(TalkEnd.CLOSED, result())
        val talk = dao.talks.single()
        assertEquals(TalkEntity(id, 1_000, 11_480, "CLOSED", 131, 4096, true, null), talk)
        assertEquals(
            listOf(
                TalkTurnEntity(0, id, 0, 20, 25, true, true, "", 1),
                TalkTurnEntity(0, id, 1, 58, 118, false, true, "Canberra.", 60),
            ),
            dao.turns,
        )
    }

    @Test
    fun aRecordingIsWrittenAndDeletedWithItsTalk() = runBlocking {
        val dao = FakeDao()
        val dir = File(tmp.root, "talks")
        val history = TalkHistory(dao, dir, Dispatchers.Unconfined)
        val rec = TalkRecorder(4096).apply { input(FloatArray(1280)) }
        val id = history.save(TalkEnd.STOPPED, result(rec))
        val path = dao.talks.single().audioPath!!
        assertTrue(File(path).isFile)
        assertEquals(dir, File(path).parentFile)
        history.delete(id)
        assertFalse(File(path).exists())
        assertTrue(dao.talks.isEmpty())
        assertTrue(dao.turns.isEmpty())
    }

    @Test
    fun theHistoryKeepsTalksButNotClips() = runBlocking {
        val dao = FakeDao()
        val history = TalkHistory(dao, File(tmp.root, "talks"), Dispatchers.Unconfined)
        val host = DuplexHost(
            engine = object : EngineReservation {
                override suspend fun reserve(owner: String) {}
                override suspend fun release() {}
            },
            files = { error("unused") },
            opener = { _, _ -> error("unused") },
            availableMemory = { 0 },
            io = Dispatchers.Unconfined,
        )
        // The watch is under test: drive the host's state directly.
        @Suppress("UNCHECKED_CAST")
        val state = DuplexHost::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(host) as MutableStateFlow<TalkState>
        val scope = CoroutineScope(Dispatchers.Unconfined)
        history.watch(host, scope)

        state.value = TalkState.Ended(TalkEnd.AUDIO_ENDED, null, result())
        assertTrue("a clip is not a talk", dao.talks.isEmpty())
        state.value = TalkState.Ended(TalkEnd.STOPPED, null, result())
        state.value = TalkState.Idle
        state.value = TalkState.Ended(TalkEnd.STOPPED, null, result()) // the same talk again
        assertEquals(1, dao.talks.size)
        state.value = TalkState.Ended(TalkEnd.CONTEXT, null, result().copy(startedAtMs = 2_000))
        assertEquals(2, dao.talks.size)
        scope.cancel()
    }

    // ------------------------------------------------------------ Room v4

    /** MIGRATION_3_4 creates the tables exactly as Room's exported schema 4 does, so the migration validates. */
    @Test
    fun theMigrationsSqlIsTheExportedSchemas() {
        val schema = File(System.getProperty("user.dir")!!, "schemas/dev.aether.chatapp.core.data.AppDatabase/4.json")
        val entities = Json.parseToJsonElement(schema.readText()).jsonObject["database"]!!.jsonObject["entities"]!!.jsonArray
        val expected = entities.map { it.jsonObject }
            .filter { it["tableName"]!!.jsonPrimitive.content.startsWith("talk") }
            .flatMap { e ->
                val table = e["tableName"]!!.jsonPrimitive.content
                val indices = e["indices"]?.jsonArray?.map { it.jsonObject["createSql"]!!.jsonPrimitive.content }.orEmpty()
                (listOf(e["createSql"]!!.jsonPrimitive.content) + indices).map { it.replace("\${TABLE_NAME}", table) }
            }
        assertEquals(3, expected.size)
        assertEquals(expected, TALK_TABLES_SQL)
    }
}
