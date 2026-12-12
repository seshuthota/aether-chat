package dev.aether.chatapp.core.models.gguf

import dev.aether.chatapp.core.chat.FamilySamplings
import dev.aether.chatapp.core.chat.thinkingOn
import dev.aether.chatapp.core.engine.Backend
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MiniCPM5-15B-A2.5B Q4_K_M, the first mixture-of-experts model (docs/moe.md
 * X1). The fixture is the real file's header with the vocabulary arrays
 * emptied; the JSON holds values computed from the full header by a separate
 * script (ggml block sizes), including the expert bytes the `.experts` pack
 * holds (the pack is those bytes plus its own 4 KB header: 8,206,422,016).
 */
class MiniCpm5GgufTest {
    private fun info(): GgufInfo = GgufReader.parse(
        javaClass.getResourceAsStream("/gguf/minicpm5-15b-a2.5b-q4_k_m.header.gguf.gz")!!
            .use { GZIPInputStream(it).readBytes() },
    )

    private val expected = Json.parseToJsonElement(
        javaClass.getResourceAsStream("/gguf/minicpm5-15b-a2.5b-q4_k_m.json")!!.use { it.readBytes().decodeToString() },
    ).jsonObject

    private fun num(key: String) = expected[key]!!.jsonPrimitive

    @Test
    fun readsTheMiniCpm5Header() {
        val info = info()
        assertEquals("minicpm5_moe", info.architecture)
        assertEquals("MiniCPM5", info.family)
        assertEquals("Q4_K_M", info.quantization)
        assertEquals(num("context_length").int, info.contextLength)
        assertEquals(num("tensor_count").int, info.tensorCount)
        assertEquals(ModelSupport.SUPPORTED, info.support)
        assertTrue(info.hasChatTemplate)
        assertEquals("gpt2", info.tokenizerModel)
    }

    @Test
    fun knowsItHasRoutedExpertsFromTheTensors() {
        val info = info()
        assertTrue(info.hasRoutedExperts)
        assertEquals(num("expert_count").int, info.expertCount)
        assertEquals(num("expert_used_count").int, info.expertsUsed)
        assertEquals(num("expert_tensor_count").int, info.tensors.count { it.isRoutedExpert })
        assertEquals(num("expert_bytes").long, info.expertBytes)
        // The shared expert and the router stay in the resident core.
        assertFalse(info.tensors.first { it.name == "blk.1.ffn_up_shexp.weight" }.isRoutedExpert)
        assertFalse(info.tensors.first { it.name == "blk.1.ffn_gate_inp.weight" }.isRoutedExpert)
        // Every tensor's size is known, and they add up to the file's data.
        val all = info.tensors.sumOf { it.bytes!! }
        assertEquals(num("all_tensor_bytes").long, all)
        assertTrue(all < num("file_size").long)
    }

    @Test
    fun runsOnTheCpuOnlyAndSaysSo() {
        val info = info()
        assertEquals(setOf(Backend.CPU), info.backends)
        assertEquals("MiniCPM5 runs on the CPU only.", info.note)
    }

    @Test
    fun thinksByDefaultWithItsOwnSampling() {
        val family = FamilySamplings.of("minicpm5_moe", "MiniCPM5")
        assertEquals(FamilySamplings.MINICPM5, family)
        assertEquals(1.0f, family.temperature)
        assertEquals(0.95f, family.topP)
        assertTrue(thinkingOn(-1, family))
        assertFalse(thinkingOn(0, family))
    }

    @Test
    fun aDenseModelHasNoExperts() {
        val dense = GgufReader.parse(
            javaClass.getResourceAsStream("/gguf/smollm2-135m-q4_0.header.gguf.gz")!!
                .use { GZIPInputStream(it).readBytes() },
        )
        assertFalse(dense.hasRoutedExperts)
        assertEquals(0L, dense.expertBytes)
        assertEquals(0, dense.expertCount)
    }

    @Test
    fun supportFollowsTheEnginesTemplateCheck() {
        val minicpm5 = "{%- if enable_thinking is false %}{{- '<think>\\n\\n</think>\\n\\n' }}" +
            "{%- elif enable_thinking is true %}{{- '<think>\\n' }}{%- endif %}<|im_start|>"
        val chatml = "{{'<|im_start|>' + message['role'] + '\\n' + message['content'] + '<|im_end|>\\n'}}"
        assertEquals(ModelSupport.SUPPORTED, GgufReader.supportFor("minicpm5_moe", "MiniCPM5", minicpm5))
        assertEquals(ModelSupport.EXPERIMENTAL, GgufReader.supportFor("minicpm5_moe", "MiniCPM5 fine-tune", chatml))
        assertEquals(ModelSupport.EXPERIMENTAL, GgufReader.supportFor("minicpm5_moe", "MiniCPM5 base", null))
        assertEquals(ModelSupport.UNSUPPORTED, GgufReader.supportFor("minicpm5_moe", "Other", "{{ message }}"))
    }
}
