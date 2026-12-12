package dev.aether.chatapp

import android.app.ActivityManager
import android.os.Debug
import android.os.PowerManager
import android.system.Os
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.chat.ChatMessage
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.ChatStats
import dev.aether.chatapp.core.chat.formatStats
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.ChatEvent
import dev.aether.chatapp.core.engine.EngineHost
import dev.aether.chatapp.core.engine.EngineReservedException
import dev.aether.chatapp.core.engine.EngineState
import dev.aether.chatapp.core.engine.LoadOpts
import dev.aether.chatapp.core.engine.Sampling
import dev.aether.chatapp.core.models.LocalModel
import dev.aether.chatapp.core.models.catalog.Catalog
import dev.aether.chatapp.core.models.download.Downloader
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.hf.HuggingFaceClient
import dev.aether.chatapp.core.models.moe.ExpertCache
import dev.aether.chatapp.core.models.moe.ExpertMemoryException
import dev.aether.chatapp.core.models.moe.ExpertPaths
import dev.aether.chatapp.core.models.moe.PredictorCheck
import dev.aether.chatapp.core.models.moe.PredictorFile
import dev.aether.chatapp.core.models.moe.PredictorMissingException
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * X3 to X5 of docs/moe.md on the phone: MiniCPM5 through the app's own
 * [EngineHost]. The files are links to `/data/local/tmp/aether/` (see
 * [MoeDeviceTest]) in a folder the library never scans.
 */
@RunWith(AndroidJUnit4::class)
class MoeChatDeviceTest {
    @get:Rule
    val screen = KeepScreenOn()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val shared = File("/data/local/tmp/aether")
    private val dir = File(context.filesDir, "moe-chat-test")
    private val model = File(dir, "mini.gguf")
    private val paths = ExpertPaths(model)
    private val local = LocalModel(model, "MiniCPM5")
    private lateinit var activity: ActivityScenario<MainActivity>

    private fun available() = ActivityManager.MemoryInfo()
        .also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem

    private val host by lazy { EngineHost(context.filesDir, ::available) }

    private fun report(line: String) = DuplexTestFiles.report("MoeChat: $line")

    private fun link(name: String, to: File) {
        to.delete()
        Os.symlink(File(shared, name).path, to.path)
    }

    @Before
    fun setUp() {
        assumeTrue("no MiniCPM5 files", File(shared, "MiniCPM5-15B-A2.5B-Q4_K_M.experts").canRead())
        dir.deleteRecursively()
        dir.mkdirs()
        link("MiniCPM5-15B-A2.5B-Q4_K_M.gguf", model)
        link("MiniCPM5-15B-A2.5B-Q4_K_M.experts", paths.pack)
        link("MiniCPM5-15B-A2_5B-expert_prefetch_predictor.safetensors", paths.predictor)
        activity = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        if (!::activity.isInitialized) return
        host.shutdown()
        activity.close()
        dir.deleteRecursively()
    }

    private suspend fun ask(
        turns: List<ChatMessage>,
        tokens: Int = 48,
        thinking: Boolean? = false,
        hide: Boolean = true,
    ): Pair<String, ChatStats> {
        val events = host.chat(
            turns,
            Sampling(temperature = 0f, topP = 1f, maxTokens = tokens, seed = 1, thinking = thinking, hideThink = hide),
        ).toList()
        events.filterIsInstance<ChatEvent.Failed>().firstOrNull()?.let { throw it.error }
        return events.filterIsInstance<ChatEvent.Text>().joinToString("") { it.text } to
            events.filterIsInstance<ChatEvent.Done>().single().stats
    }

    private fun user(text: String) = ChatMessage(ChatRole.USER, text)

    @Test
    fun loadsChatsUnloadsAndLoadsAgain() = runBlocking {
        val avail = available()
        // The GPU asked for: experts run on the CPU, and it says so.
        val first = host.load(local, Backend.GPU).getOrThrow()
        assertEquals(Backend.CPU, first.info.backend)
        assertNull(first.fallbackFrom)
        val experts = first.info.experts!!
        assertEquals(ExpertCache.sizeFor(avail, 4096, null).toDouble(), experts.cacheMb.toDouble(), 500.0)
        assertTrue(experts.fromPack)
        report("avail ${avail shr 20} MB: automatic cache ${experts.cacheMb} MB, loaded in ${first.info.loadMs} ms")

        val question = listOf(user("What is the capital of Australia? Answer in one word."))
        val (text, stats) = ask(question)
        report("reply: $text | ${formatStats(stats)}")
        assertTrue(text, text.contains("Canberra"))
        assertTrue("no experts were counted", stats.experts!!.hits > 0)

        // The second turn reuses the session and counts only itself.
        assertTrue(host.load(local, Backend.GPU).getOrThrow().reused)
        val (_, again) = ask(question + ChatMessage(ChatRole.ASSISTANT, text) + user("And of France? One word."))
        assertTrue("nothing reused", again.reusedTokens > 0)
        assertTrue(again.experts!!.hits > 0)

        host.unload()
        assertEquals(EngineState.Idle, host.state.value)
        val second = host.load(local, Backend.CPU, LoadOpts(expertCacheMb = 2000)).getOrThrow()
        assertEquals(2000, second.info.experts!!.cacheMb)
        assertEquals("another cache size, the same reply", text, ask(question).first)

        // A talk takes the engine like from any model.
        host.reserve("Talk")
        assertTrue(host.load(local, Backend.CPU).exceptionOrNull() is EngineReservedException)
        host.release()
    }

    @Test
    fun refusesWithoutThePredictorOrTheMemory() = runBlocking {
        paths.predictor.delete()
        val missing = host.load(local, Backend.CPU).exceptionOrNull()
        assertTrue("$missing", missing is PredictorMissingException)
        assertTrue(host.state.value is EngineState.Failed)
        // A predictor the engine refuses is an error, never a load without one.
        paths.predictor.writeText("not a predictor")
        assertTrue(host.load(local, Backend.CPU).isFailure)
        assertTrue("a good pack must stay", paths.pack.exists())

        link("MiniCPM5-15B-A2_5B-expert_prefetch_predictor.safetensors", paths.predictor)
        val small = EngineHost(context.filesDir) { 3_000_000_000 }
        try {
            assertTrue(small.load(local, Backend.CPU).exceptionOrNull() is ExpertMemoryException)
        } finally {
            small.shutdown()
        }
    }

    @Test
    fun aPackOfAnotherFileIsDroppedAndTheChatGoesOn() = runBlocking {
        paths.pack.delete()
        // As long as a real one, and empty (sparse: it takes no space).
        RandomAccessFile(paths.pack, "rw").use { it.setLength(File(shared, "MiniCPM5-15B-A2.5B-Q4_K_M.experts").length()) }
        val loaded = host.load(local, Backend.CPU, LoadOpts(expertCacheMb = 2000)).getOrThrow()
        assertTrue(loaded.info.experts!!.packRefused)
        assertFalse(loaded.info.experts!!.fromPack)
        assertFalse(paths.pack.exists())
        assertTrue(ask(listOf(user("What is the capital of Australia? Answer in one word."))).first.contains("Canberra"))

        // The pack is back (built again): the next turn reads from it.
        link("MiniCPM5-15B-A2.5B-Q4_K_M.experts", paths.pack)
        val next = host.load(local, Backend.CPU, LoadOpts(expertCacheMb = 2000)).getOrThrow()
        assertFalse(next.reused)
        assertTrue(next.info.experts!!.fromPack)
    }

    /** What Android lets the processor do now: the heat status, battery saver and the clock caps. */
    private fun limits(): String {
        val power = context.getSystemService(PowerManager::class.java)
        fun cap(cpu: Int) = runCatching {
            File("/sys/devices/system/cpu/cpu$cpu/cpufreq/scaling_max_freq").readText().trim().toInt() / 1000
        }.getOrNull()?.toString() ?: "?"
        return "heat status ${power.currentThermalStatus}, saver ${power.isPowerSaveMode}, caps ${cap(2)}/${cap(6)} MHz"
    }

    /**
     * X6's numbers: thinking, a long prompt, and long replies as the phone warms up.
     * `TEST_ARGS="-e moeCores 6-7"` measures other cores than the app's.
     */
    @Test
    fun measuresALongChat() = runBlocking {
        val cores = InstrumentationRegistry.getArguments().getString("moeCores") ?: LoadOpts().cores
        val loaded = host.load(local, Backend.CPU, LoadOpts(cores = cores)).getOrThrow()
        report("long chat: cores $cores, cache ${loaded.info.experts!!.cacheMb} MB, ${limits()}")
        fun temp() = runCatching { File("/sys/class/thermal/thermal_zone0/temp").readText().trim() }.getOrDefault("?")
        val thought = ask(listOf(user("Which is larger, 9.11 or 9.9?")), tokens = 400, thinking = null, hide = false)
        report("thinking: ${formatStats(thought.second)} | ${thought.first.replace('\n', ' ').take(120)} | ${limits()}")
        assertTrue("it did not reason", thought.first.contains("</think>") || thought.second.decodeTokens >= 399)

        val text = (1..60).joinToString(" ") { "Item $it: the lighthouse keeper wrote down the wind, the tide and the ships of day $it." }
        val (answer, long) = ask(listOf(user("$text\n\nWhich day number is the last one mentioned? Answer with the number.")), tokens = 16)
        report("long prompt: ${formatStats(long)} (${"%.1f".format(long.prefillTokens * 1000 / long.prefillMs)} tok/s prompt) | $answer")
        assertTrue(answer, answer.contains("60"))

        val turns = mutableListOf<ChatMessage>()
        for (topic in listOf("the sea", "mountains", "deserts", "forests")) {
            turns += user("Write a long, detailed essay about $topic.")
            val (essay, stats) = ask(turns, tokens = 600)
            turns += ChatMessage(ChatRole.ASSISTANT, essay)
            report("essay on $topic: ${formatStats(stats)} | PSS ${Debug.getPss() shr 10} MB, avail ${available() shr 20} MB, zone0 ${temp()}, ${limits()}")
        }
    }

    /** The catalog's two files are where it says; the predictor is small enough to fetch for real. */
    @Test
    fun theCatalogsFilesAreThere() = runBlocking {
        val entry = Catalog.load(context).single { it.predictor != null }
        val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
        val hf = HuggingFaceClient(http, token = { null })
        val modelUrl = hf.downloadUrl(entry.repo, entry.revision, entry.file)
        http.newCall(Request.Builder().url(modelUrl).header("Range", "bytes=0-3").build()).execute().use {
            assertEquals(206, it.code)
            assertTrue(it.header("Content-Range")!!.endsWith("/${entry.size}"))
            assertEquals("GGUF", it.body!!.string())
        }
        val predictor = entry.predictor!!
        paths.predictor.delete()
        Downloader(http).download(
            url = hf.downloadUrl(predictor.repo, predictor.revision, predictor.file).toString(),
            target = paths.predictor,
            sha256 = predictor.sha256,
            expectedSize = predictor.size,
        )
        assertEquals(PredictorCheck.Tested, PredictorFile.check(paths.predictor, GgufReader.parse(model)))
    }
}
