package dev.aether.chatapp.core.models.gguf

import dev.aether.chatapp.core.engine.Backend
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GgufTest {
    private fun headerBytes(): ByteArray =
        javaClass.getResourceAsStream("/gguf/smollm2-135m-q4_0.header.gguf.gz")!!
            .use { GZIPInputStream(it).readBytes() }

    private fun dump(): kotlinx.serialization.json.JsonObject =
        Json.parseToJsonElement(
            javaClass.getResourceAsStream("/gguf/smollm2-135m-q4_0.json")!!
                .use { it.readBytes().decodeToString() },
        ).jsonObject

    @Test
    fun readsTheSmolLM2Header() {
        val info = GgufReader.parse(headerBytes())

        assertEquals("llama", info.architecture)
        assertEquals("SmolLM2 135M", info.name)
        assertEquals(2, info.fileType)
        assertEquals("Q4_0", info.quantization)
        assertEquals(8192, info.contextLength)
        assertEquals("SmolLM2", info.family)
        assertEquals("gpt2", info.tokenizerModel)
        assertEquals(272, info.tensorCount)
        // The base SmolLM2-135M has no chat template: chat is unchecked, and
        // the note says it is a base model that will not answer.
        assertEquals(ModelSupport.EXPERIMENTAL, info.support)
        assertFalse(info.hasChatTemplate)
        assertEquals(GgufReader.BASE_MODEL_NOTE, info.note)
        assertEquals(setOf(Backend.CPU, Backend.GPU, Backend.DSP), info.backends)
        assertFalse(info.isMultipart)
        assertTrue(info.metadataBytes > 1_000_000)
    }

    @Test
    fun everyTensorMatchesGgufDump() {
        val info = GgufReader.parse(headerBytes())
        val dumped = dump()["tensors"]!!.jsonObject

        assertEquals(dumped.size, info.tensorCount)
        for ((name, tensor) in info.tensors.withIndex().associate { it.value.name to it.value }) {
            val reference = dumped[name]!!.jsonObject
            assertEquals("tensor $name type", reference["type"]!!.jsonPrimitive.content, tensor.type.label)
            val shape = reference["shape"]!!.let { it as kotlinx.serialization.json.JsonArray }
            assertEquals("tensor $name shape", shape.map { it.jsonPrimitive.content.toLong() }, tensor.dims)
        }
    }

    @Test
    fun headerFieldsMatchGgufDump() {
        val info = GgufReader.parse(headerBytes())
        val metadata = dump()["metadata"]!!.jsonObject
        assertEquals(
            metadata["general.file_type"]!!.jsonObject["value"]!!.jsonPrimitive.content.toInt(),
            info.fileType,
        )
        assertEquals(
            metadata["llama.context_length"]!!.jsonObject["value"]!!.jsonPrimitive.content.toInt(),
            info.contextLength,
        )
        assertEquals(
            metadata["tokenizer.ggml.model"]!!.jsonObject["value"]!!.jsonPrimitive.content,
            info.tokenizerModel,
        )
    }

    @Test(expected = GgufParseException::class)
    fun aTruncatedHeaderIsRejected() {
        GgufReader.parse(headerBytes().copyOf(600))
    }

    @Test(expected = GgufParseException::class)
    fun aNonGgufFileIsRejected() {
        GgufReader.parse("this is not a model".toByteArray())
    }

    private fun tensor(type: GgufTensorType, vararg dims: Long) =
        GgufTensor("t", dims.toList(), type, 0)

    @Test
    fun gpuAndDspNeedQuantizedMatrices() {
        val tensors = listOf(
            tensor(GgufTensorType.Q4_K, 576, 1536),
            tensor(GgufTensorType.Q6_K, 1536, 576),
            tensor(GgufTensorType.F32, 576),
        )
        assertEquals(
            setOf(Backend.CPU, Backend.GPU, Backend.DSP),
            GgufReader.computeBackends("qwen2", tensors),
        )
        assertEquals(
            setOf(Backend.CPU, Backend.GPU, Backend.DSP),
            GgufReader.computeBackends("gemma4", tensors),
        )
    }

    @Test
    fun gemmasPerLayerMatricesStillReachTheDevicePaths() {
        // A Q4_K_M Gemma 4: the per-layer projection is BF16 and computed on
        // the CPU; the per-layer F32 matrices are converted to Q8_0 on load.
        val tensors = listOf(
            tensor(GgufTensorType.Q4_K, 1536, 6144),
            GgufTensor("per_layer_model_proj.weight", listOf(1536, 256), GgufTensorType.BF16, 0),
            GgufTensor("blk.0.inp_gate.weight", listOf(1536, 256), GgufTensorType.F32, 0),
            GgufTensor("blk.0.proj.weight", listOf(256, 1536), GgufTensorType.F32, 0),
        )
        assertEquals(
            setOf(Backend.CPU, Backend.GPU, Backend.DSP),
            GgufReader.computeBackends("gemma4", tensors),
        )
    }

    @Test
    fun anF32MatrixKeepsTheCpuOnly() {
        val tensors = listOf(tensor(GgufTensorType.F32, 32, 32), tensor(GgufTensorType.F32, 32))
        assertEquals(setOf(Backend.CPU), GgufReader.computeBackends("qwen2", tensors))
    }

    @Test
    fun anUnsupportedTensorTypeDropsEveryBackend() {
        val tensors = listOf(tensor(GgufTensorType.Q4_1, 32, 32))
        assertEquals(emptySet<Backend>(), GgufReader.computeBackends("qwen2", tensors))
    }

    @Test
    fun q5kRunsOnlyAsGemmasLookupTable() {
        // A Q4_K_S file: its layers carry Q5_K, which the engine has no kernel for.
        val q4ks = listOf(tensor(GgufTensorType.Q4_K, 576, 1536), tensor(GgufTensorType.Q5_K, 1536, 576))
        assertEquals(emptySet<Backend>(), GgufReader.computeBackends("qwen2", q4ks))
        assertEquals("It uses Q5_K weights, which the engine cannot run yet.", GgufReader.unsupportedReason(q4ks))
        // Gemma 4's per-layer embedding table is only looked up by row.
        val gemma = listOf(
            tensor(GgufTensorType.Q4_0, 576, 1536),
            GgufTensor("per_layer_token_embd.weight", listOf(8960, 262144), GgufTensorType.Q5_K, 0),
        )
        assertEquals(setOf(Backend.CPU, Backend.GPU, Backend.DSP), GgufReader.computeBackends("gemma4", gemma))
        assertEquals(null, GgufReader.unsupportedReason(gemma))
    }

    @Test
    fun gemmasLookupTableTakesTheEngineTableTypesOnly() {
        fun gemma(table: GgufTensorType) = listOf(
            tensor(GgufTensorType.Q4_K, 1536, 6144),
            GgufTensor("per_layer_token_embd.weight", listOf(8960, 262144), table, 0),
        )
        // Q6_K: what a Gemma 4 E4B Q4_K_M stores (the engine reads it since f6aea50).
        assertEquals(
            setOf(Backend.CPU, Backend.GPU, Backend.DSP),
            GgufReader.computeBackends("gemma4", gemma(GgufTensorType.Q6_K)),
        )
        // The engine's `rows` has no F16 or Q5_0 table.
        for (type in listOf(GgufTensorType.F16, GgufTensorType.Q5_0)) {
            assertEquals(emptySet<Backend>(), GgufReader.computeBackends("gemma4", gemma(type)))
            assertEquals("It uses ${type.label} weights, which the engine cannot run yet.", GgufReader.unsupportedReason(gemma(type)))
        }
    }

    @Test
    fun qwen3AndQwen35RunOnTheCpuOnly() {
        val tensors = listOf(tensor(GgufTensorType.Q4_K, 576, 1536), tensor(GgufTensorType.Q6_K, 1536, 576))
        assertEquals(setOf(Backend.CPU), GgufReader.computeBackends("qwen3", tensors))
        assertEquals(setOf(Backend.CPU), GgufReader.computeBackends("qwen35", tensors))
    }

    @Test
    fun oneBitWeightsRunOnTheCpuOnly() {
        // Bonsai: qwen3 with every matrix Q1_0, including the tied classifier.
        val tensors = listOf(tensor(GgufTensorType.Q1_0, 2048, 151936), tensor(GgufTensorType.F32, 2048))
        assertEquals(setOf(Backend.CPU), GgufReader.computeBackends("qwen3", tensors))
        assertEquals(null, GgufReader.unsupportedReason(tensors))
        assertEquals("Q1_0", GgufReader.fileTypeLabel(40))
    }

    @Test
    fun familiesAndQuantizationLabels() {
        val qwen = "{{- '<|im_start|>system\\nYou are Qwen, created by Alibaba Cloud. You are a helpful assistant.<|im_end|>\\n' }}"
        val smol = "{{ '<|im_start|>system\nYou are a helpful AI assistant named SmolLM, trained by Hugging Face<|im_end|>\n' }}"
        val chatml = "{{'<|im_start|>' + message['role'] + '\\n' + message['content'] + '<|im_end|>\\n'}}"
        val llama3 = "{{- '<|start_header_id|>' + message['role'] + '<|end_header_id|>\\n\\n' + message['content'] + '<|eot_id|>' }}"
        assertEquals(ModelSupport.SUPPORTED, GgufReader.supportFor("qwen2", "Qwen", qwen))
        assertEquals(ModelSupport.SUPPORTED, GgufReader.supportFor("qwen3", "Qwen3", chatml))
        assertEquals(ModelSupport.SUPPORTED, GgufReader.supportFor("qwen35", "Qwen3.5", chatml))
        assertEquals(ModelSupport.SUPPORTED, GgufReader.supportFor("llama", "SmolLM2 360M", smol))
        assertEquals(ModelSupport.SUPPORTED, GgufReader.supportFor("llama", "Llama 3.2 1B", llama3))
        assertEquals(ModelSupport.SUPPORTED, GgufReader.supportFor("gemma3", "Gemma 3", null))
        assertEquals(ModelSupport.SUPPORTED, GgufReader.supportFor("gemma4", "Gemma 4", null))
        // A ChatML fine-tune that is not Qwen2.5: rendered, but unchecked.
        assertEquals(ModelSupport.EXPERIMENTAL, GgufReader.supportFor("qwen2", "Some fine-tune", chatml))
        assertEquals(ModelSupport.EXPERIMENTAL, GgufReader.supportFor("qwen3", "Qwen3 base", null))
        assertEquals(ModelSupport.EXPERIMENTAL, GgufReader.supportFor("llama", "Llama", null))
        // A template the engine does not render (here, one with no ChatML or
        // Llama 3 markers) is refused.
        assertEquals(ModelSupport.UNSUPPORTED, GgufReader.supportFor("llama", "Other", "{{ messages }}"))
        assertEquals(ModelSupport.UNSUPPORTED, GgufReader.supportFor("bert", "BERT", null))
        assertEquals("Q4_0", GgufReader.fileTypeLabel(2))
        assertEquals("Q4_K_M", GgufReader.fileTypeLabel(15))
        assertEquals("Q8_0", GgufReader.fileTypeLabel(7))
    }
}
