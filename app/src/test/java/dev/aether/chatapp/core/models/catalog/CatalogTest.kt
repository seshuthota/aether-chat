package dev.aether.chatapp.core.models.catalog

import dev.aether.chatapp.core.engine.Backend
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

    @Test
    fun theFirstEntriesAndTheirBackends() {
        val models = catalog()
        val qwen = models.first { it.id == "qwen2.5-0.5b-instruct-q4_0" }
        assertEquals(setOf(Backend.CPU, Backend.GPU, Backend.DSP), qwen.backendSet)
        assertEquals("Q4_0", qwen.quantization)
        val gemma = models.first { it.id == "gemma-4-e2b-it-q4_0" }
        assertEquals(setOf(Backend.CPU, Backend.GPU), gemma.backendSet)
        assertEquals("Q4_0", gemma.quantization)
    }
}
