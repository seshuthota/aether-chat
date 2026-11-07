package dev.aether.chatapp.core.data

import dev.aether.chatapp.core.engine.Backend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDefaultsTest {
    private fun model(arch: String, family: String, context: Int) = ModelEntity(
        id = "m",
        name = "Model",
        family = family,
        architecture = arch,
        fileType = "Q4_0",
        path = "/m.gguf",
        sizeBytes = 1,
        sha256 = null,
        source = "local",
        contextLength = context,
        backends = 7,
        addedAt = 1,
    )

    @Test
    fun lfm3UsesItsFamilyDefaults() {
        val settings = defaultModelSettings(model("lfm3", "LFM3", 262144))
        assertTrue(settings.useFamilyDefaults)
        assertEquals(0.1f, settings.temperature)
        assertEquals(1.0f, settings.topP)
        assertEquals(4096, settings.contextLength)
    }

    @Test
    fun otherFamiliesUseTheAppDefaultsAndCapTheContext() {
        val settings = defaultModelSettings(model("qwen2", "Qwen2", 32768))
        assertFalse(settings.useFamilyDefaults)
        assertEquals(0.7f, settings.temperature)
        assertEquals(0.9f, settings.topP)
        assertEquals(4096, settings.contextLength)
        assertEquals(Backend.CPU.name, settings.backend)
    }

    @Test
    fun aSmallModelKeepsItsSmallerContext() {
        val settings = defaultModelSettings(model("llama", "SmolLM2", 2048))
        assertEquals(2048, settings.contextLength)
    }
}
