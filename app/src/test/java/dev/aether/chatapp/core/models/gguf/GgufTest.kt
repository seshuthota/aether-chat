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
        assertEquals(ModelSupport.SUPPORTED, info.support)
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
            setOf(Backend.CPU, Backend.GPU),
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
    fun familiesAndQuantizationLabels() {
        assertEquals(ModelSupport.SUPPORTED, GgufReader.supportFor("qwen2", "Qwen"))
        assertEquals(ModelSupport.SUPPORTED, GgufReader.supportFor("llama", "SmolLM2 360M"))
        assertEquals(ModelSupport.EXPERIMENTAL, GgufReader.supportFor("llama", "Llama 3"))
        assertEquals(ModelSupport.UNSUPPORTED, GgufReader.supportFor("bert", "BERT"))
        assertEquals("Q4_0", GgufReader.fileTypeLabel(2))
        assertEquals("Q4_K_M", GgufReader.fileTypeLabel(15))
        assertEquals("Q8_0", GgufReader.fileTypeLabel(7))
    }
}
