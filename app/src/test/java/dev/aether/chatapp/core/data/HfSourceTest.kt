package dev.aether.chatapp.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HfSourceTest {
    @Test
    fun readsTheRepoAndFileOfADownloadedModel() {
        assertEquals(
            "HuggingFaceTB/SmolLM2-360M-Instruct-GGUF" to "smollm2-360m-instruct-q8_0.gguf",
            hfSource("hf:HuggingFaceTB/SmolLM2-360M-Instruct-GGUF@593b5a2e:smollm2-360m-instruct-q8_0.gguf"),
        )
    }

    @Test
    fun keepsASubfolderInTheFilePath() {
        assertEquals(
            "a/b" to "Q4_K_M/model-Q4_K_M.gguf",
            hfSource("hf:a/b@main:Q4_K_M/model-Q4_K_M.gguf"),
        )
    }

    @Test
    fun otherSourcesHaveNone() {
        assertNull(hfSource("imported"))
        assertNull(hfSource("local"))
    }
}
