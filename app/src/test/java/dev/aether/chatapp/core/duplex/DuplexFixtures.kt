package dev.aether.chatapp.core.duplex

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Synthetic stand-ins for the four duplex files. Nothing here is cut from
 * the real ones: they are a non-commercial release and never go into a
 * commit (PLAN.md rule 6). The keys mirror what `gguf-dump` printed for
 * the tested build on 2026-12-03:
 *
 * - LFM3-Duplex-2B-Q4_0.gguf: `general.architecture = 'lfm3'`,
 *   `general.file_type = 2`, no `clip.*` key, `tokenizer.chat_template`
 *   plus `tokenizer.chat_template.asr` and `.tts` (the text LFM3 1.7B has
 *   the same tensors but neither named template);
 * - mmproj-LFM3-Duplex-Q8_0.gguf: `general.architecture = 'clip'`,
 *   `clip.has_audio_encoder = True`, `clip.has_gen_audio_encoder = True`,
 *   `general.file_type = 7`;
 * - duplex.json: top-level `version`, `prompt`, `silence`, `earhead`, ...;
 * - earhead.safetensors: tensors `projection.components`,
 *   `blocks.0.conv.weight`, `inp.weight`, ...
 *
 * A real GGUF is checked by [DuplexFilesTest.theRealFilesWhenPresent],
 * which reads the files from the engine's hostdata only when they exist.
 */
object DuplexFixtures {
    private sealed interface Value
    private data class Str(val v: String) : Value
    private data class U32(val v: Int) : Value
    private data class Bool(val v: Boolean) : Value
    private data class StrArray(val v: List<String>) : Value

    private class Gguf {
        val kv = mutableListOf<Pair<String, Value>>()
        val tensors = mutableListOf<Pair<String, List<Long>>>()

        fun bytes(): ByteArray {
            val out = ByteArrayOutputStream()
            fun u32(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
            fun u64(v: Long) = out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
            fun str(s: String) {
                val b = s.toByteArray()
                u64(b.size.toLong())
                out.write(b)
            }
            out.write("GGUF".toByteArray())
            u32(3)
            u64(tensors.size.toLong())
            u64(kv.size.toLong())
            for ((key, value) in kv) {
                str(key)
                when (value) {
                    is Str -> { u32(8); str(value.v) }
                    is U32 -> { u32(4); u32(value.v) }
                    is Bool -> { u32(7); out.write(if (value.v) 1 else 0) }
                    is StrArray -> { u32(9); u32(8); u64(value.v.size.toLong()); value.v.forEach(::str) }
                }
            }
            for ((name, dims) in tensors) {
                str(name)
                u32(dims.size)
                dims.forEach(::u64)
                u32(2) // Q4_0
                u64(0)
            }
            // A little padding stands in for the tensor data.
            out.write(ByteArray(64))
            return out.toByteArray()
        }
    }

    private fun lm(fileType: Int, audioTemplates: Boolean) = Gguf().apply {
        kv += "general.architecture" to Str("lfm3")
        kv += "general.name" to Str("Hf")
        kv += "lfm3.context_length" to U32(128000)
        kv += "tokenizer.ggml.model" to Str("gpt2")
        kv += "tokenizer.ggml.tokens" to StrArray(listOf("<|pad|>", "a", "b"))
        kv += "tokenizer.chat_template" to Str("{{- bos_token -}}")
        if (audioTemplates) {
            kv += "tokenizer.chat_template.asr" to Str("{{- bos_token -}}asr")
            kv += "tokenizer.chat_template.tts" to Str("tts")
            kv += "tokenizer.chat_templates" to StrArray(listOf("asr", "tts"))
        }
        kv += "general.file_type" to U32(fileType)
        tensors += "token_embd.weight" to listOf(2048L, 128000L)
        tensors += "blk.0.attn_q.weight" to listOf(2048L, 2048L)
    }.bytes()

    /** The duplex LM's header shape (Q4_0 unless [fileType] says otherwise). */
    fun model(fileType: Int = 2): ByteArray = lm(fileType, audioTemplates = true)

    /** A text LFM3: same architecture and tensors, no audio templates. */
    fun textLfm3(): ByteArray = lm(2, audioTemplates = false)

    fun mmproj(speaks: Boolean = true, fileType: Int = 7): ByteArray = Gguf().apply {
        kv += "general.architecture" to Str("clip")
        kv += "general.type" to Str("mmproj")
        kv += "clip.has_audio_encoder" to Bool(true)
        kv += "clip.audio.projector_type" to Str("lfm3a")
        if (speaks) {
            kv += "clip.has_gen_audio_encoder" to Bool(true)
            kv += "clip.gen.audio.projector_type" to Str("lfm3a_gen")
        }
        kv += "general.file_type" to U32(fileType)
        tensors += "a.blk.0.attn_q.weight" to listOf(768L, 768L)
    }.bytes()

    /** A vision mmproj: clip keys, no audio at all. */
    fun visionMmproj(): ByteArray = Gguf().apply {
        kv += "general.architecture" to Str("clip")
        kv += "clip.has_vision_encoder" to Bool(true)
        kv += "general.file_type" to U32(7)
    }.bytes()

    fun qwen(): ByteArray = Gguf().apply {
        kv += "general.architecture" to Str("qwen2")
        kv += "general.name" to Str("Qwen2.5 0.5B Instruct")
        kv += "tokenizer.chat_template" to Str("{{ chatml }}")
        kv += "general.file_type" to U32(2)
        tensors += "token_embd.weight" to listOf(896L, 151936L)
    }.bytes()

    fun sidecar(earhead: Boolean = true): ByteArray =
        (
            """{"version": 2, "offset": 1, "start_over": 0.4, "prompt": [1, 2, 3], "silence": [[0, 0]]""" +
                (if (earhead) ""","earhead": {"line": [0.1], "voiced_over": 0.5}""" else "") +
                ""","clips": []}"""
            ).toByteArray()

    fun otherJson(): ByteArray = """{"model_type": "lfm3", "vocab_size": 128000}""".toByteArray()

    fun earhead(): ByteArray = safetensors(
        """{"__metadata__":{"format":"pt"},""" +
            """"blocks.0.conv.weight":{"dtype":"F32","shape":[1],"data_offsets":[0,4]},""" +
            """"projection.components":{"dtype":"F32","shape":[1],"data_offsets":[4,8]}}""",
        8,
    )

    fun otherSafetensors(): ByteArray = safetensors(
        """{"model.embed_tokens.weight":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""",
        4,
    )

    private fun safetensors(header: String, data: Int): ByteArray {
        val h = header.toByteArray()
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(h.size.toLong()).array() + h + ByteArray(data)
    }
}
