package dev.aether.chatapp.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.ChatStats
import dev.aether.chatapp.core.chat.FinishReason
import dev.aether.chatapp.core.chat.MessageState
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.data.ConversationSummary
import dev.aether.chatapp.core.data.DownloadEntity
import dev.aether.chatapp.core.data.DownloadState
import dev.aether.chatapp.core.engine.ExpertInfo
import dev.aether.chatapp.core.chat.ExpertStats
import dev.aether.chatapp.core.data.ExpertState
import dev.aether.chatapp.core.data.PackState
import dev.aether.chatapp.core.models.moe.PredictorCheck
import dev.aether.chatapp.core.models.catalog.CatalogModel
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.data.ModelSettingsEntity
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.EngineInfo
import dev.aether.chatapp.core.engine.EngineState
import dev.aether.chatapp.core.engine.LiveReply
import dev.aether.chatapp.core.models.gguf.GgufInfo
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.gguf.GgufTensor
import dev.aether.chatapp.core.models.gguf.GgufTensorType
import dev.aether.chatapp.core.models.gguf.ModelSupport
import dev.aether.chatapp.core.models.hf.GgufVariant
import dev.aether.chatapp.core.models.hf.HfGguf
import dev.aether.chatapp.core.models.hf.HfModel
import dev.aether.chatapp.core.models.hf.HfRepo
import dev.aether.chatapp.core.models.hf.HfTreeEntry
import dev.aether.chatapp.core.models.hf.engineRuns
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the screens with sample data to PNG on the PC, light and dark, so
 * the design can be looked at without a phone:
 *
 *     ./gradlew :app:testDebugUnitTest --tests '*ScreenshotTest*'
 *
 * The images land in app/build/screenshots/. Nothing is compared; this is a
 * viewer, not a regression test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h860dp-xhdpi")
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val out = File("build/screenshots").apply { mkdirs() }

    /** One render per theme: the content is set once, the theme switched between captures. */
    private fun shoot(name: String, content: @Composable () -> Unit) {
        val dark = mutableStateOf(false)
        compose.setContent { AetherChatTheme(dark = dark.value) { content() } }
        for (d in listOf(false, true)) {
            dark.value = d
            compose.waitForIdle()
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(out, "$name-${if (d) "dark" else "light"}.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    private val qwen = ModelEntity(
        id = "qwen", name = "Qwen2.5 0.5B Instruct", family = "Qwen2", architecture = "qwen2",
        fileType = "Q4_0", path = "/x", sizeBytes = 428_730_208, sha256 = null, source = "catalog",
        contextLength = 32768, backends = 7, addedAt = 0,
    )
    private val lfm = qwen.copy(id = "lfm", name = "LFM3 1.7B", family = "LFM3", fileType = "Q4_K_M", sizeBytes = 1_099_627_808)
    private val gemma = qwen.copy(id = "gemma", name = "Gemma 4 E2B Instruct", family = "Gemma4", sizeBytes = 2_841_481_184, backends = 3)
    private val settings = ModelSettingsEntity(
        modelId = "qwen", backend = "CPU", cores = "2-7", contextLength = 4096, systemPrompt = null,
        temperature = 0.7f, topP = 0.8f, maxTokens = 512, thinking = -1, lookup = 0, useFamilyDefaults = true,
    )
    private val ready = EngineState.Ready(EngineInfo("Qwen2.5 0.5B Instruct", Backend.CPU, 450, true, 4096))
    private val stats = ChatStats(42, 51.0, 118, 640.0, 30, 118, FinishReason.END_OF_TURN)

    private val conversation = listOf(
        UiMessage(1, ChatRole.USER, "What's a good way to start learning chess?"),
        UiMessage(
            2, ChatRole.ASSISTANT,
            "A good way to start is to learn the pieces, then play a lot of short games.\n\n" +
                "1. **Learn how each piece moves**, and the special moves: castling, *en passant* and promotion.\n" +
                "2. **Play quick games** against friends or an app, and look back at your mistakes.\n" +
                "3. **Study simple endgames**, like king and queen against a king.\n\n" +
                "Would you like a short practice plan for the first week?",
            stats = stats, modelName = "Qwen2.5 0.5B Instruct", backend = "CPU",
        ),
        UiMessage(3, ChatRole.USER, "Yes please, 20 minutes a day."),
        UiMessage(4, ChatRole.ASSISTANT, "", state = MessageState.STREAMING),
    )

    private val base = ChatUiState(conversationId = 1, model = qwen, models = listOf(qwen, lfm, gemma), settings = settings)

    @Test
    fun chat() = shoot("chat") {
        ChatContent(base.copy(messages = conversation, streaming = true), ready, "", ChatActions())
    }

    /** LaTeX as models write it: inline, display, a matrix, a fraction. */
    @Test
    fun chatMath() = shoot("chat-math") {
        val reply = "For ${'$'}Y = XW + b${'$'} with ${'$'}X \\in \\mathbb{R}^{1 \\times 128 \\times 256}${'$'}:\n\n" +
            "${'$'}${'$'}X = \\begin{bmatrix}1 & 128 & 256\\end{bmatrix},\\qquad b = \\begin{pmatrix}0.1 \\\\ 0.2\\end{pmatrix}${'$'}${'$'}\n\n" +
            "\\[\\text{softmax}(z)_i = \\frac{e^{z_i}}{\\sum_j e^{z_j}}\\]\n\n" +
            "So the shape is **${'$'}[1, 128, 768]${'$'}**, and it costs ${'$'}5 or ${'$'}10.\n\n" +
            "- **Attention**: ${'$'}\\alpha_{ij} \\propto \\exp(q_i \\cdot k_j / \\sqrt{d})${'$'}"
        ChatContent(
            base.copy(messages = listOf(UiMessage(1, ChatRole.USER, "What is the shape of Y?"), UiMessage(2, ChatRole.ASSISTANT, reply, stats = stats))),
            ready, "", ChatActions(),
        )
    }

    @Test
    fun chatFinished() = shoot("chat-finished") {
        ChatContent(base.copy(messages = conversation.dropLast(2)), ready, "And for the second week?", ChatActions())
    }

    @Test
    fun chatStatsMinimized() = shoot("chat-stats-minimized") {
        ChatContent(
            base.copy(messages = conversation.dropLast(2), statsMinimized = true),
            ready,
            "And for the second week?",
            ChatActions(),
        )
    }

    @Test
    fun newChat() = shoot("new-chat") {
        ChatContent(base, EngineState.Idle, "", ChatActions())
    }

    @Test
    fun welcome() = shoot("welcome") {
        ChatContent(ChatUiState(conversationId = 0), EngineState.Idle, "", ChatActions())
    }

    @Test
    fun drawer() = shoot("drawer") {
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        val summaries = listOf(
            ConversationSummary(1, "Learning chess", "qwen", "Qwen2.5 0.5B", now - day * 10, now - 60_000, "Yes please"),
            ConversationSummary(2, "Poem about the sea", "lfm", "LFM3 1.7B", now - day * 2, now - day, "Waves"),
            ConversationSummary(3, "Reminder email to the landlord", "qwen", "Qwen2.5 0.5B", now - day * 4, now - day * 3, "Dear"),
            ConversationSummary(4, "What is 17 × 23?", "gemma", "Gemma 4", now - day * 5, now - day * 5, "391"),
            ConversationSummary(5, "Home workout plan", "qwen", "Qwen2.5 0.5B", now - day * 40, now - day * 40, "Warm up"),
        )
        Box(Modifier.fillMaxSize()) {
            ChatContent(base.copy(messages = conversation.take(2)), ready, "", ChatActions())
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)))
            Surface(
                Modifier.width(310.dp).fillMaxHeight().align(Alignment.CenterStart),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                DrawerContent(summaries, currentId = 1, modelCount = 3, actions = DrawerActions(), now = now)
            }
        }
    }

    @Test
    fun modelSheet() = shoot("model-sheet") {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            ModelSheetContent(listOf(qwen, lfm, gemma), qwen, "CPU", true, {}, {}, {})
        }
    }

    @Test
    fun settings() = shoot("settings") {
        ChatSettingsContent(qwen, settings, null, 8192, { _, _ -> }, {})
    }

    private val mini = qwen.copy(
        id = "mini", name = "MiniCPM5 15B A2.5B", family = "MiniCPM5", architecture = "minicpm5_moe",
        fileType = "Q4_K_M", sizeBytes = 9_115_883_936, backends = 1, contextLength = 524_288,
    )

    @Test
    fun expertSettings() = shoot("expert-settings") {
        ChatSettingsContent(mini, settings.copy(expertCacheMb = 3000), null, 8192, { _, _ -> }, {}, hasExperts = true)
    }

    @Test
    fun expertChat() = shoot("expert-chat") {
        val stats = ChatStats(
            65, 2600.0, 256, 14_900.0, 0, 256, FinishReason.END_OF_TURN,
            ExpertStats(3500, hits = 131_000, misses = 9_000, bytesRead = 33_400_000_000, waitMs = 3_400.0),
        )
        val state = ChatUiState(
            conversationId = 1, title = "Experts", model = mini, models = listOf(mini), settings = settings, hasExperts = true,
            messages = listOf(
                UiMessage(1, ChatRole.USER, "How does a mixture of experts run on a phone?"),
                UiMessage(2, ChatRole.ASSISTANT, "Each token uses 16 of 160 experts a layer, so most stay in storage.", stats = stats, modelName = mini.name),
            ),
            ramBytes = 4_500_000_000, totalRamBytes = 15_700_000_000,
        )
        val info = EngineInfo(mini.name, Backend.CPU, 800, true, 4096, experts = ExpertInfo(3500, fromPack = true))
        ChatContent(state, EngineState.Ready(info), "", ChatActions())
    }

    private val thoughts = "The user asks which is larger, 9.11 or 9.9. Compare as decimals: 9.9 is 9.90, and 90 hundredths are more " +
        "than 11 hundredths. ".repeat(1) + "But it could also be about version numbers, where 9.11 comes after 9.9. " +
        "The question says larger, so decimals it is. I should mention the other reading in one line. Let me check once more: " +
        "9.90 - 9.11 = 0.79, positive, so 9.9 is larger. Now write a short answer with the comparison and the note on versions."

    private fun thinkingChat(reply: UiMessage, engine: EngineState, live: LiveReply?, streaming: Boolean = true) = @Composable {
        ChatContent(
            base.copy(model = mini, streaming = streaming, messages = listOf(UiMessage(1, ChatRole.USER, "Which is larger, 9.11 or 9.9?"), reply)),
            engine, "", ChatActions(), live,
        )
    }
    private val generating = EngineState.Generating(EngineInfo("MiniCPM5 15B A2.5B", Backend.CPU, 800, true, 4096))

    /** The model loads: the reply has no message yet. */
    @Test
    fun replyLoading() = shoot("reply-loading") {
        ChatContent(
            base.copy(model = mini, streaming = true, messages = listOf(UiMessage(1, ChatRole.USER, "Which is larger, 9.11 or 9.9?"))),
            EngineState.Loading(mini.name, Backend.CPU), "", ChatActions(),
        )
    }

    @Test
    fun replyThinking() = shoot("reply-thinking") {
        thinkingChat(
            UiMessage(2, ChatRole.ASSISTANT, "", MessageState.STREAMING, thinking = thoughts.repeat(4)),
            generating, LiveReply(0, 2_000_000_000, 160, 14_500_000_000),
        )()
    }

    @Test
    fun replyThought() = shoot("reply-thought") {
        thinkingChat(
            UiMessage(2, ChatRole.ASSISTANT, "**9.9** is larger: it is 9.90, and 0.90 is more than 0.11.", stats = stats, thinking = thoughts, thinkingMs = 12_500),
            ready, null, streaming = false,
        )()
    }

    private val catalog = listOf(
        CatalogModel("q", "Qwen2.5 0.5B Instruct", "Qwen2", "Qwen/Qwen2.5-0.5B-Instruct-GGUF", "9217f5db", "qwen2.5-0.5b-instruct-q4_0.gguf", 428_730_208, backends = listOf("cpu", "gpu", "dsp"), context = 32768, notes = "Smallest; a good first download"),
        CatalogModel("s", "SmolLM2 1.7B Instruct", "SmolLM2", "HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF", "2d4a76a3", "smollm2-1.7b-instruct-q4_k_m.gguf", 1_055_609_536, backends = listOf("cpu", "gpu", "dsp"), context = 8192, notes = "SmolLM2; chat template checked by the engine"),
        CatalogModel("l", "LFM3 1.7B", "LFM3", "LiquidAI/LFM3-1.7B-GGUF", "cd0c74c5", "LFM3-1.7B-Q4_K_M.gguf", 1_099_627_808, backends = listOf("cpu", "gpu", "dsp"), context = 32768, notes = "Reasons before it answers"),
        CatalogModel("g", "Gemma 4 E2B Instruct", "Gemma4", "ggml-org/gemma-4-E2B-it-GGUF", "6938c58e", "gemma-4-E2B-it-Q4_0.gguf", 2_841_481_184, backends = listOf("cpu", "gpu"), context = 32768, notes = "The largest; needs 3 GB free"),
    )

    @Test
    fun models() = shoot("models") {
        val download = DownloadEntity(
            "d", "LiquidAI/LFM3-1.7B-GGUF", "cd0c74c5", "LFM3-1.7B-Q4_K_M.gguf", "", 1_099_627_808, null,
            412_000_000, DownloadState.DOWNLOADING, null, "", 0,
        )
        val state = LibraryUiState(
            models = listOf(qwen, gemma),
            downloads = listOf(download),
            disk = DiskInfo(freeBytes = 41_200_000_000, usedBytes = 3_270_000_000),
        )
        LibraryContent(state, LibraryActions(), fileExists = { true })
    }

    @Test
    fun expertModels() = shoot("expert-models") {
        val mini = qwen.copy(
            id = "m1", name = "MiniCPM5 15B A2.5B", family = "MiniCPM5", architecture = "minicpm5_moe",
            fileType = "Q4_K_M", sizeBytes = 9_115_883_936, backends = 1,
        )
        val pack = 8_206_422_016L
        val state = LibraryUiState(
            models = listOf(mini, mini.copy(id = "m2"), mini.copy(id = "m3"), qwen),
            experts = mapOf(
                "m1" to ExpertState(PackState.Ready, PredictorCheck.Tested, pack),
                "m2" to ExpertState(PackState.Building(3_500_000_000, pack), null, 0),
                "m3" to ExpertState(
                    PackState.Missing("Not enough free space: the expert pack needs 9.0 GB, 4.1 GB available."),
                    PredictorCheck.WrongModel("It has no blk.1.ffn_gate_inp_pred.weight."), 0,
                ),
            ),
        )
        LibraryContent(state, LibraryActions(), fileExists = { true })
    }

    @Test
    fun catalog() = shoot("catalog") {
        LibraryContent(LibraryUiState(route = LibraryRoute.Catalog, catalog = catalog, models = listOf(qwen.copy(path = "/m/qwen2.5-0.5b-instruct-q4_0.gguf"))), LibraryActions())
    }

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private fun fixture(name: String) = javaClass.getResourceAsStream("/hf/variants/$name")!!.use { it.readBytes().decodeToString() }

    @Test
    fun search() = shoot("search") {
        val results = json.decodeFromString<List<HfModel>>(fixture("search-expand.json")).take(6) +
            HfModel("unsloth/Qwen3-8B-GGUF", downloads = 151_000, gguf = HfGguf(8_190_735_360, "qwen3", 40960, "{{ x }}"))
        val shown = results.filter { it.engineRuns }
        LibraryContent(
            LibraryUiState(route = LibraryRoute.Search, searchQuery = "qwen2.5 1.5b", searchResults = shown, searchHidden = results.size - shown.size, searchDone = true),
            LibraryActions(),
        )
    }

    @Test
    fun variants() = shoot("variants") {
        val repo = json.decodeFromString<HfRepo>(fixture("repo-expand.json"))
        val variants = GgufVariant.fromTree(json.decodeFromString<List<HfTreeEntry>>(fixture("bartowski-qwen2.5-1.5b.tree.json")))
        fun ready(label: String, types: List<GgufTensorType>): PreviewState.Ready {
            val tensors = types.map { GgufTensor("blk.0.w", listOf(1536, 1536), it, 0) }
            val backends = GgufReader.computeBackends("qwen2", tensors)
            return PreviewState.Ready(
                GgufInfo(
                    "qwen2", "Qwen2.5 1.5B Instruct", 15, label, 32768, "gpt2", tensors, 1, 0, 0,
                    ModelSupport.SUPPORTED, "Qwen2", backends, GgufReader.unsupportedReason(tensors),
                ),
            )
        }
        val key = { l: String -> variants.single { it.label == l }.key }
        val state = LibraryUiState(
            route = LibraryRoute.Repo(repo.id, repo.sha, repo.id, null),
            repoInfo = repo,
            variants = variants,
            totalRamBytes = 12_000_000_000,
            previews = mapOf(
                key("Q4_K_M") to ready("Q4_K_M", listOf(GgufTensorType.Q4_K, GgufTensorType.Q6_K)),
                key("F16") to ready("F16", listOf(GgufTensorType.F16)),
                key("Q4_0") to ready("Q4_0", listOf(GgufTensorType.Q4_0, GgufTensorType.Q4_1)),
            ),
        )
        LibraryContent(state, LibraryActions())
    }
}
