package dev.aether.chatapp.core.models.catalog

import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.models.hf.Fit
import dev.aether.chatapp.core.models.hf.fitFor
import dev.aether.chatapp.core.models.moe.PredictorFile
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogTest {
    private fun catalog(): List<CatalogModel> =
        Catalog.parse(File("src/main/assets/catalog.json").readText())

    @Test
    fun everyEntryIsCompleteAndUnique() {
        val models = catalog()
        assertTrue(models.size >= 5)
        assertEquals(models.size, models.map { it.id }.toSet().size)
        for (model in models) {
            assertTrue(model.id.isNotBlank())
            assertTrue(model.name.isNotBlank())
            assertTrue(model.repo.contains('/'))
            assertTrue(model.revision.length == 40)
            assertTrue(model.file.endsWith(".gguf"))
            assertTrue(model.size > 0)
            assertNotNull("${model.id} sha256", model.sha256)
            assertEquals("${model.id} sha256", 64, model.sha256!!.length)
            assertTrue("${model.id} backends", model.backendSet.isNotEmpty())
            assertNotNull("${model.id} quantization", model.quantization)
        }
    }

    /** MiniCPM5 (docs/moe.md X5): the model, the predictor the engine was measured with, and the pack built after. */
    @Test
    fun theMixtureOfExpertsComesWithItsPredictor() {
        val mini = catalog().single { it.expertPackBytes > 0 }
        assertEquals("MiniCPM5", mini.family)
        assertEquals(setOf(Backend.CPU), mini.backendSet)
        assertEquals("Q4_K_M", mini.quantization)
        val predictor = mini.predictor!!
        assertEquals(PredictorFile.TESTED_BYTES, predictor.size)
        assertEquals(PredictorFile.TESTED_SHA256, predictor.sha256)
        assertEquals(40, predictor.revision.length)
        assertEquals(9_115_883_936 + 35_395_232 + 8_206_422_016, mini.totalBytes)
        // 2.9 GB in memory, not 9.1: it fits a 12 GB phone.
        assertEquals(Fit.COMFORTABLE, fitFor(mini.memoryBytes, 12_000_000_000))
        assertTrue(catalog().filter { it.expertPackBytes == 0L }.all { it.predictor == null && it.memoryBytes == it.size })
    }

    @Test
    fun theFirstEntriesAndTheirBackends() {
        val models = catalog()
        val qwen = models.first { it.id == "qwen2.5-0.5b-instruct-q4_0" }
        assertEquals(setOf(Backend.CPU, Backend.GPU, Backend.DSP), qwen.backendSet)
        assertEquals("Q4_0", qwen.quantization)
        val gemma = models.first { it.id == "gemma-4-e2b-it-q4_0" }
        assertEquals(setOf(Backend.CPU, Backend.GPU, Backend.DSP), gemma.backendSet)
        assertEquals("Q4_0", gemma.quantization)
        val bonsai = models.first { it.id == "bonsai-1.7b-q1_0" }
        assertEquals(setOf(Backend.CPU), bonsai.backendSet)
        assertEquals("Q1_0", bonsai.quantization)
        val qwen3 = models.first { it.id == "qwen3-0.6b-q4_k_m" }
        assertEquals("Qwen3", qwen3.family)
        assertEquals("Q4_K_M", qwen3.quantization)
    }
}
