package dev.aether.chatapp.core.models.hf

import dev.aether.chatapp.core.models.gguf.ModelSupport
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Variants, predictions and the recommendation, over real repository trees saved from the Hub. */
class VariantsTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun text(name: String) = javaClass.getResourceAsStream("/hf/variants/$name")!!.use { it.readBytes().decodeToString() }
    private fun tree(name: String) = GgufVariant.fromTree(json.decodeFromString<List<HfTreeEntry>>(text("$name.tree.json")))
    private fun List<GgufVariant>.byLabel(label: String) = single { it.label == label }

    private val gb = 1_000_000_000L

    @Test
    fun labelsFromEveryNamingStyle() {
        assertEquals("Q4_K_M", Quant.parse("Qwen2.5-1.5B-Instruct-Q4_K_M.gguf"))
        assertEquals("Q4_K_M", Quant.parse("mistral-7b-instruct-v0.2.Q4_K_M.gguf"))
        assertEquals("F16", Quant.parse("Qwen2.5-1.5B-Instruct-f16.gguf"))
        assertEquals("F16", Quant.parse("model-fp16.gguf"))
        assertEquals("BF16", Quant.parse("BF16/Qwen3-32B-BF16-00001-of-00002.gguf"))
        assertEquals("UD-Q4_K_XL", Quant.parse("Qwen3-8B-UD-Q4_K_XL.gguf"))
        assertEquals("IQ4_XS", Quant.parse("Qwen3-8B-IQ4_XS.gguf"))
        assertEquals("Q4_0_4_4", Quant.parse("Qwen2.5-1.5B-Instruct-Q4_0_4_4.gguf"))
        assertEquals("Q8_0", Quant.parse("qwen2.5-0.5b-instruct-q8_0.gguf"))
        assertEquals("Q4_0", Quant.parse("gemma-4-E2B-it-Q4_0.gguf"))
        assertEquals("Q1_0", Quant.parse("Bonsai-1.7B-Q1_0.gguf"))
        assertEquals("Q2_0", Quant.parse("Ternary-Bonsai-1.7B-Q2_0.gguf"))
        assertEquals("Q4_K_M", Quant.parse("Q4_K_M/model-00001-of-00003.gguf"))
        assertNull(Quant.parse("model.gguf"))
    }

    @Test
    fun predictionsFollowWhatTheEngineRuns() {
        for (l in listOf("F16", "BF16", "Q8_0", "Q6_K", "Q6_K_L", "Q5_0", "Q4_0", "Q4_K_M", "Q4_K_L", "Q1_0")) {
            assertEquals(l, Prediction.LIKELY, Quant.info(l).prediction)
        }
        for (l in listOf("Q4_K_S", "Q5_K_M", "Q5_K_S", "IQ4_XS", "Q3_K_M", "Q2_K", "Q2_0", "Q4_1", "Q4_0_4_8", "MXFP4")) {
            val info = Quant.info(l)
            assertEquals(l, Prediction.WONT_RUN, info.prediction)
            assertNotNull(l, info.reason)
        }
        assertEquals(Prediction.UNKNOWN, Quant.info("UD-Q4_K_XL").prediction)
        assertTrue(Quant.info("Q8_0").quality > Quant.info("Q4_K_M").quality)
        assertTrue(Quant.info("Q4_K_M").quality > Quant.info("Q2_K").quality)
    }

    @Test
    fun bartowskiTreeBecomesOneVariantPerFile() {
        val variants = tree("bartowski-qwen2.5-1.5b")
        assertEquals(24, variants.size)
        assertEquals("F16", variants.first().label) // largest first
        assertTrue(variants.zipWithNext().all { (a, b) -> a.sizeBytes >= b.sizeBytes })
        assertTrue(variants.none { it.isSplit })
        assertNotNull(variants.byLabel("Q4_K_M").file.sha256)
    }

    @Test
    fun splitFilesAreJoinedIntoOneVariant() {
        val variants = tree("unsloth-qwen3-32b")
        val bf16 = variants.byLabel("BF16")
        assertTrue(bf16.isSplit)
        assertEquals(2, bf16.files.size)
        assertEquals(49_871_764_512L + 15_659_811_424L, bf16.sizeBytes)
        assertEquals(Prediction.WONT_RUN, bf16.runs(null))
        assertEquals(26, variants.size)
    }

    @Test
    fun aMidSizeModelGetsQ4KM() {
        val variants = tree("bartowski-qwen2.5-1.5b")
        val r = recommend(variants, totalRamBytes = 12 * gb, checked = emptyMap())
        assertEquals("Q4_K_M", r.recommended?.label)
        assertNotNull(r.why)
        assertEquals("F16", r.bestQuality?.label)
        assertEquals("Q4_0", r.smallest?.label)
        assertEquals(listOf("Q4_K_M", "F16", "Q4_0"), r.toCheck.map { it.label })
    }

    @Test
    fun aFailedCheckMovesTheChoiceOn() {
        val variants = tree("bartowski-qwen2.5-1.5b")
        val checked = mapOf(
            variants.byLabel("Q4_K_M").key to Checked.FAILS,
            variants.byLabel("Q4_0").key to Checked.FAILS,
        )
        val r = recommend(variants, 12 * gb, checked)
        assertEquals("Q4_K_L", r.recommended?.label)
        assertNull(r.smallest) // Q4_K_L is now the smallest that runs, and already recommended
        assertFalse(r.toCheck.any { it.key in checked })
    }

    @Test
    fun aOneBitRepoIsCheckedOnce() {
        val bonsai = GgufVariant("Q1_0", listOf(HfFile("Bonsai-1.7B-Q1_0.gguf", 248_302_272, null)))
        val r = recommend(listOf(bonsai), 12 * gb, emptyMap())
        assertNull(r.recommended)
        assertEquals(bonsai, r.smallest)
        assertEquals(listOf("Q1_0"), r.toCheck.map { it.label })
    }

    @Test
    fun aSmallModelKeepsEightBits() {
        val variants = listOf(
            GgufVariant("Q8_0", listOf(HfFile("m-q8_0.gguf", 531_000_000, null))),
            GgufVariant("Q4_K_M", listOf(HfFile("m-q4_k_m.gguf", 398_000_000, null))),
        )
        assertEquals("Q8_0", recommend(variants, 8 * gb, emptyMap()).recommended?.label)
    }

    @Test
    fun memoryDecidesWhatFits() {
        val variants = tree("thebloke-mistral-7b")
        assertEquals("Q4_K_M", recommend(variants, 16 * gb, emptyMap()).recommended?.label)
        val small = recommend(variants, 8 * gb, emptyMap())
        assertNull(small.recommended)
        assertEquals("Q4_0", small.smallest?.label) // Q2/Q3 do not run
        assertEquals(Fit.COMFORTABLE, fitFor(2 * gb, 8 * gb))
        assertEquals(Fit.TIGHT, fitFor(3 * gb, 8 * gb))
        assertEquals(Fit.TOO_LARGE, fitFor(4 * gb, 8 * gb))
        assertEquals(Speed.FAST, speedFor(1 * gb))
        assertEquals(Speed.SLOW, speedFor(5 * gb))
    }

    @Test
    fun dynamicQuantsWaitForTheCheck() {
        val variants = tree("unsloth-qwen3-8b")
        assertEquals(Prediction.UNKNOWN, variants.byLabel("UD-Q4_K_XL").runs(null))
        assertEquals(Prediction.LIKELY, variants.byLabel("UD-Q4_K_XL").runs(Checked.RUNS))
    }

    @Test
    fun repoSupportFromHubMetadata() {
        assertEquals(ModelSupport.SUPPORTED, repoSupport(HfGguf(1_543_714_304, "qwen2", 32768, QWEN), "bartowski/Qwen2.5-1.5B-Instruct-GGUF").support)
        // Qwen3 is a family the engine runs; this repository's template is one it does not render.
        val qwen3 = repoSupport(HfGguf(8_190_735_360, "qwen3", 40960, "{{ x }}"), "unsloth/Qwen3-8B-GGUF")
        assertEquals(ModelSupport.UNSUPPORTED, qwen3.support)
        assertTrue(qwen3.reason!!.contains("chat template"))
        val unknown = repoSupport(HfGguf(1_000_000, "phi3", 4096, null), "x/phi3")
        assertEquals(ModelSupport.UNSUPPORTED, unknown.support)
        assertTrue(unknown.reason!!.contains("phi3"))
        assertEquals(ModelSupport.EXPERIMENTAL, repoSupport(null, "x/y").support)
        assertEquals("1.5B", paramsLabel(1_543_714_304))
        assertEquals("494M", paramsLabel(494_032_768))
        assertNull(paramsLabel(null))
    }

    @Test
    fun clientReadsHubMetadataAndVariants() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val client = HuggingFaceClient(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build(), server.url("/"), { null })
            server.enqueue(MockResponse().setBody(text("search-expand.json")))
            val found = client.search("qwen2.5 1.5b").models
            val first = found.first()
            assertEquals("qwen2", first.gguf?.architecture)
            assertNotNull(first.gguf?.total)
            val searchUrl = server.takeRequest().requestUrl!!
            assertTrue(searchUrl.queryParameterValues("expand[]").containsAll(listOf("gguf", "downloads")))

            server.enqueue(MockResponse().setBody(text("repo-expand.json")))
            val repo = client.repoInfo("bartowski/Qwen2.5-1.5B-Instruct-GGUF")
            assertEquals("qwen2", repo.gguf?.architecture)
            assertEquals(32768, repo.gguf?.contextLength)
            assertNotNull(repo.gguf?.chatTemplate)
            server.takeRequest()

            server.enqueue(MockResponse().setBody(text("bartowski-qwen2.5-1.5b.tree.json")))
            val variants = client.variants("bartowski/Qwen2.5-1.5B-Instruct-GGUF", repo.sha)
            assertEquals(24, variants.size)
            assertTrue(server.takeRequest().requestUrl!!.encodedPath.contains("/tree/"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun onlyWhatTheEngineRunsIsShown() {
        val qwen = HfModel("bartowski/Qwen2.5-1.5B-Instruct-GGUF", gguf = HfGguf(1_543_714_304, "qwen2", 32768, QWEN))
        assertTrue(qwen.engineRuns)
        assertFalse(HfModel("unsloth/Qwen3-8B-GGUF", gguf = HfGguf(8_190_735_360, "qwen3", 40960, "{{ x }}")).engineRuns)
        assertFalse(HfModel("someone/no-metadata").engineRuns)

        val variants = tree("bartowski-qwen2.5-1.5b")
        assertEquals(
            listOf("F16", "Q8_0", "Q6_K_L", "Q6_K", "Q4_K_L", "Q4_K_M", "Q4_0"),
            shownVariants(variants, emptyMap()).map { it.label },
        )
        // A failed header check hides the variant too.
        val afterCheck = shownVariants(variants, mapOf(variants.byLabel("Q4_0").key to Checked.FAILS))
        assertFalse(afterCheck.any { it.label == "Q4_0" })
        // Split variants are never shown.
        assertTrue(shownVariants(tree("unsloth-qwen3-32b"), emptyMap()).none { it.isSplit })
    }

    private companion object {
        const val QWEN = "{{- '<|im_start|>system\\nYou are Qwen, created by Alibaba Cloud. You are a helpful assistant.<|im_end|>\\n' }}"
    }
}
