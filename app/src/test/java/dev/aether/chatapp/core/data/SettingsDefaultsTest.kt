package dev.aether.chatapp.core.data

import dev.aether.chatapp.core.engine.Backend
import org.junit.Assert.assertEquals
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
    fun otherFamiliesUseTheirOwnRecommendedSamplingAndCapTheContext() {
        val qwen = defaultModelSettings(model("qwen2", "Qwen2", 32768))
        assertTrue(qwen.useFamilyDefaults)
        assertEquals(0.7f, qwen.temperature)
        assertEquals(0.8f, qwen.topP)
        assertEquals(4096, qwen.contextLength)
        assertEquals(Backend.CPU.name, qwen.backend)
        val smol = defaultModelSettings(model("llama", "SmolLM2", 8192))
        assertEquals(0.2f, smol.temperature)
        val gemma = defaultModelSettings(model("gemma4", "Gemma 4", 131072))
        assertEquals(1.0f, gemma.temperature)
        assertEquals(0.95f, gemma.topP)
    }

    @Test
    fun miniCpm5StartsWithThinkingOffAndALongerReply() {
        val mini = defaultModelSettings(model("minicpm5_moe", "MiniCPM5", 524288))
        assertEquals(0, mini.thinking)
        assertEquals(1024, mini.maxTokens)
        // The other families keep their template's default and 512 tokens.
        val qwen = defaultModelSettings(model("qwen3", "Qwen3", 32768))
        assertEquals(-1, qwen.thinking)
        assertEquals(512, qwen.maxTokens)
    }

    @Test
    fun aSmallModelKeepsItsSmallerContext() {
        val settings = defaultModelSettings(model("llama", "SmolLM2", 2048))
        assertEquals(2048, settings.contextLength)
    }
}
