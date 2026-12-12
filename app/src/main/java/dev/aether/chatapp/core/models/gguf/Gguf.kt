package dev.aether.chatapp.core.models.gguf

import dev.aether.chatapp.core.engine.Backend
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/** How well the engine's chat templates cover this family. */
enum class ModelSupport { SUPPORTED, EXPERIMENTAL, UNSUPPORTED }

/** One tensor in the file's header: name, shape, element type and data offset. */
data class GgufTensor(
    val name: String,
    val dims: List<Long>,
    val type: GgufTensorType,
    val offset: Long,
) {
    /** The tensor's size in the file, from ggml's block sizes; null for a type the app has no size for. */
    val bytes: Long?
        get() {
            val perBlock = type.blockBytes ?: return null
            val elements = dims.fold(1L) { a, d -> a * d }
            return elements / type.blockElements * perBlock
        }

    /** A routed expert matrix (`blk.N.ffn_{gate,up,down}_exps.weight`), read from storage by the engine's MoE path. */
    val isRoutedExpert: Boolean get() = ROUTED_EXPERT.matches(name)

    private companion object {
        val ROUTED_EXPERT = Regex("""blk\.\d+\.ffn_(gate|up|down)_exps\.weight""")
    }
}

/** Everything the library needs from a GGUF header. */
data class GgufInfo(
    val architecture: String,
    val name: String,
    val fileType: Int,
    val quantization: String,
    val contextLength: Int,
    val tokenizerModel: String?,
    val tensors: List<GgufTensor>,
    val splitCount: Int,
    val metadataBytes: Long,
    val sizeBytes: Long,
    val support: ModelSupport,
    val family: String,
    val backends: Set<Backend>,
    val note: String?,
    /** Whether the file carries `tokenizer.chat_template`; a base model has none. */
    val hasChatTemplate: Boolean = true,
    /** Whether any `clip.*` key is present: an mmproj (vision or audio), not an LM. */
    val hasClipKeys: Boolean = false,
    /** `clip.has_gen_audio_encoder`: an audio mmproj that can also speak (LFM3-Audio's depth decoder and codec). */
    val hasGenAudioEncoder: Boolean = false,
    /** The named templates (`tokenizer.chat_template.<name>`), such as LFM3-Audio's `asr` and `tts`. */
    val namedTemplates: Set<String> = emptySet(),
    /** `<arch>.expert_count`: routed experts per layer; 0 for a dense model. */
    val expertCount: Int = 0,
    /** `<arch>.expert_used_count`: experts each token runs through. */
    val expertsUsed: Int = 0,
) {
    val tensorCount: Int get() = tensors.size

    /**
     * Whether the file has routed experts. Such a model is opened on the
     * engine's MoE path (experts read from storage into a cache), never whole.
     */
    val hasRoutedExperts: Boolean get() = tensors.any { it.isRoutedExpert }

    /** The routed experts' bytes: what the expert pack holds. Null if a type has no known size. */
    val expertBytes: Long?
        get() = tensors.filter { it.isRoutedExpert }
            .fold(0L as Long?) { sum, t -> t.bytes?.let { b -> sum?.plus(b) } }

    val tensorTypes: Set<GgufTensorType> get() = tensors.mapTo(mutableSetOf()) { it.type }
    val isMultipart: Boolean get() = splitCount > 1
}

class GgufParseException(message: String) : Exception(message)

/** Random access to a GGUF file: the parser skips large vocab strings by offset. */
interface GgufSource {
    val size: Long
    fun read(offset: Long, length: Int): ByteArray
}

class ByteArraySource(private val bytes: ByteArray) : GgufSource {
    override val size: Long get() = bytes.size.toLong()

    override fun read(offset: Long, length: Int): ByteArray {
        require(offset >= 0 && length >= 0 && length.toLong() <= size - offset) { "read out of range" }
        return bytes.copyOfRange(offset.toInt(), offset.toInt() + length)
    }
}

/**
 * Reads through a window: a header is hundreds of thousands of reads of a few
 * bytes (a length per vocabulary entry), each a system call of its own without it.
 */
class FileSource(file: File) : GgufSource, Closeable {
    private val raf = RandomAccessFile(file, "r")
    override val size: Long = raf.length()
    private val window = ByteArray(WINDOW)
    private var windowStart = 0L
    private var windowLength = 0

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || length.toLong() > size - offset) {
            throw GgufParseException("read of $length bytes at $offset outside the file ($size bytes)")
        }
        if (length > WINDOW) {
            val out = ByteArray(length)
            raf.seek(offset)
            raf.readFully(out)
            return out
        }
        if (offset < windowStart || offset + length > windowStart + windowLength) {
            val fill = minOf(WINDOW.toLong(), size - offset).toInt()
            windowLength = 0
            raf.seek(offset)
            raf.readFully(window, 0, fill)
            windowStart = offset
            windowLength = fill
        }
        val at = (offset - windowStart).toInt()
        return window.copyOfRange(at, at + length)
    }

    override fun close() = raf.close()

    private companion object {
        const val WINDOW = 256 * 1024
    }
}

/**
 * Reads a GGUF v2/v3 header: the metadata keys the library needs and every
 * tensor's name, shape and type. It never reads tensor data, and it skips
 * the tokenizer arrays by seeking past them, so a remote preview does not
 * download the vocabulary.
 */
class GgufReader(private val source: GgufSource) {
    private var position = 0L

    fun read(): GgufInfo {
        val magic = read(4)
        if (magic.size != 4 || magic[0] != 'G'.code.toByte() || magic[1] != 'G'.code.toByte() ||
            magic[2] != 'U'.code.toByte() || magic[3] != 'F'.code.toByte()
        ) {
            throw GgufParseException("not a GGUF file (bad magic)")
        }
        val version = readU32()
        if (version != 2L && version != 3L) {
            throw GgufParseException("GGUF version $version is not supported (2 and 3 are)")
        }
        val tensorCount = readU64()
        val kvCount = readU64()
        if (tensorCount < 0 || tensorCount > MAX_TENSORS) {
            throw GgufParseException("implausible tensor count $tensorCount")
        }
        if (kvCount < 0 || kvCount > MAX_KV) {
            throw GgufParseException("implausible metadata count $kvCount")
        }

        val strings = mutableMapOf<String, String>()
        val numbers = mutableMapOf<String, Long>()
        var clipKeys = false
        var genAudio = false
        val namedTemplates = mutableSetOf<String>()

        var i = 0L
        while (i < kvCount) {
            if (position > MAX_METADATA_BYTES) {
                throw GgufParseException("metadata is larger than ${MAX_METADATA_BYTES / (1024 * 1024)} MB")
            }
            val key = readString()
            val type = readU32()
            if (key.startsWith("clip.")) clipKeys = true
            if (key.startsWith(NAMED_TEMPLATE)) namedTemplates += key.removePrefix(NAMED_TEMPLATE)
            when {
                key == "clip.has_gen_audio_encoder" && type == TYPE_BOOL -> genAudio = readU8() != 0
                key == "general.architecture" && type == TYPE_STRING -> strings[key] = readString()
                key == "general.name" && type == TYPE_STRING -> strings[key] = readString()
                key == "general.file_type" -> numbers[key] = readUnsigned(type)
                key == "split.count" -> numbers[key] = readUnsigned(type)
                key == "tokenizer.ggml.model" && type == TYPE_STRING -> strings[key] = readString()
                key == "tokenizer.chat_template" && type == TYPE_STRING -> strings[key] = readString()
                key.endsWith(".context_length") -> numbers[key] = readUnsigned(type)
                key.endsWith(".expert_count") || key.endsWith(".expert_used_count") ->
                    numbers[key] = readUnsigned(type)
                else -> skipValue(type, 0)
            }
            i++
        }

        val tensors = ArrayList<GgufTensor>(tensorCount.toInt())
        var t = 0L
        while (t < tensorCount) {
            val name = readString()
            val dimsCount = readU32()
            if (dimsCount > MAX_DIMS) throw GgufParseException("tensor $name has $dimsCount dimensions")
            val dims = List(dimsCount.toInt()) { readU64() }
            val typeId = readU32().toInt()
            val type = GgufTensorType.fromId(typeId)
            val offset = readU64()
            tensors += GgufTensor(name, dims, type, offset)
            t++
        }

        val architecture = strings["general.architecture"].orEmpty()
        val displayName = strings["general.name"].orEmpty()
        val fileType = numbers["general.file_type"]?.toInt() ?: -1
        val context = (
            numbers["$architecture.context_length"]
                ?: numbers.entries.firstOrNull { it.key.endsWith(".context_length") }?.value
                ?: 0L
            ).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        val splitCount = (numbers["split.count"] ?: 1L).coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
        val template = strings["tokenizer.chat_template"]
        val support = supportFor(architecture, displayName, template)
        val family = if (architecture == "llama" && displayName.contains("smollm", ignoreCase = true)) {
            "SmolLM2"
        } else {
            familyLabel(architecture)
        }
        val backends = computeBackends(architecture, tensors)

        val notes = buildList {
            if (architecture in CHAT_ARCHITECTURES && template == null) {
                add(BASE_MODEL_NOTE)
            } else if (support == ModelSupport.EXPERIMENTAL && architecture in CHATML_ARCHITECTURES) {
                add("Experimental: the engine renders this model's chat as plain ChatML, unchecked for this model.")
            }
            if (support == ModelSupport.UNSUPPORTED && architecture in CHAT_ARCHITECTURES) {
                add("The engine does not render this model's chat template.")
            }
            if (tensors.any { it.type == GgufTensorType.Q1_0 }) {
                add("Q1_0 weights run on the CPU only.")
            }
            if (splitCount > 1) add("Split GGUF; the app loads one file.")
            if (backends.isEmpty()) add(unsupportedReason(tensors) ?: "The engine cannot load this file.")
            if (architecture in CPU_ONLY_ARCHITECTURES && backends.isNotEmpty()) {
                add("${familyLabel(architecture)} runs on the CPU only.")
            }
        }

        return GgufInfo(
            architecture = architecture.ifBlank { "unknown" },
            name = displayName,
            fileType = fileType,
            quantization = fileTypeLabel(fileType),
            contextLength = context,
            tokenizerModel = strings["tokenizer.ggml.model"],
            tensors = tensors,
            splitCount = splitCount,
            metadataBytes = position,
            sizeBytes = source.size,
            support = support,
            family = family,
            backends = backends,
            note = notes.takeIf { it.isNotEmpty() }?.joinToString(" "),
            hasChatTemplate = template != null,
            hasClipKeys = clipKeys,
            hasGenAudioEncoder = genAudio,
            namedTemplates = namedTemplates,
            expertCount = (numbers["$architecture.expert_count"] ?: 0L).coerceIn(0, 1L shl 20).toInt(),
            expertsUsed = (numbers["$architecture.expert_used_count"] ?: 0L).coerceIn(0, 1L shl 20).toInt(),
        )
    }

    private fun read(n: Int): ByteArray {
        if (n < 0) throw GgufParseException("negative read")
        if (position > source.size - n) {
            throw GgufParseException("file ends at ${source.size} bytes while reading $n at $position")
        }
        val bytes = source.read(position, n)
        if (bytes.size != n) throw GgufParseException("short read at $position")
        position += n
        return bytes
    }

    private fun skip(n: Long) {
        if (n < 0 || position > source.size - n) {
            throw GgufParseException("file ends at ${source.size} bytes while skipping $n at $position")
        }
        position += n
    }

    private fun readU8(): Int = read(1)[0].toInt() and 0xff

    private fun readU16(): Long {
        val b = read(2)
        return ((b[0].toLong() and 0xff) or ((b[1].toLong() and 0xff) shl 8))
    }

    private fun readU32(): Long {
        val b = read(4)
        var v = 0L
        for (i in 0..3) v = v or ((b[i].toLong() and 0xff) shl (8 * i))
        return v
    }

    private fun readU64(): Long {
        val b = read(8)
        var v = 0L
        for (i in 0..7) v = v or ((b[i].toLong() and 0xff) shl (8 * i))
        return v
    }

    private fun readString(): String {
        val length = readU64()
        if (length < 0 || length > MAX_STRING) throw GgufParseException("implausible string length $length")
        if (length > Int.MAX_VALUE) throw GgufParseException("string too long")
        return String(read(length.toInt()), Charsets.UTF_8)
    }

    private fun skipString() {
        val length = readU64()
        if (length < 0 || length > MAX_STRING) throw GgufParseException("implausible string length $length")
        skip(length)
    }

    private fun skipValue(type: Long, depth: Int) {
        if (depth > MAX_DEPTH) throw GgufParseException("metadata arrays nested too deeply")
        when (type) {
            TYPE_STRING -> skipString()
            TYPE_ARRAY -> {
                val elementType = readU32()
                val count = readU64()
                if (count < 0 || count > MAX_ARRAY) throw GgufParseException("implausible array length $count")
                when (elementType) {
                    TYPE_STRING -> {
                        var i = 0L
                        while (i < count) {
                            skipString()
                            i++
                        }
                    }
                    TYPE_ARRAY -> {
                        var i = 0L
                        while (i < count) {
                            skipValue(TYPE_ARRAY, depth + 1)
                            i++
                        }
                    }
                    else -> {
                        val size = fixedSize(elementType)
                            ?: throw GgufParseException("unknown metadata element type $elementType")
                        skip(mul(count, size))
                    }
                }
            }
            else -> {
                val size = fixedSize(type) ?: throw GgufParseException("unknown metadata type $type")
                skip(size)
            }
        }
    }

    /** Reads a u32/u64 but accepts the other unsigned widths too. */
    private fun readUnsigned(type: Long): Long = when (type) {
        0L, 1L, 7L -> readU8().toLong()
        2L, 3L -> readU16()
        4L, 5L -> readU32()
        10L, 11L -> readU64()
        12L -> read(8).let { 0L } // double: not used for ints
        else -> {
            skipValue(type, 0)
            0L
        }
    }

    private fun fixedSize(type: Long): Long? = when (type) {
        0L, 1L, 7L -> 1L
        2L, 3L -> 2L
        4L, 5L, 6L -> 4L
        10L, 11L, 12L -> 8L
        else -> null
    }

    private fun mul(a: Long, b: Long): Long {
        if (a != 0L && b > Long.MAX_VALUE / a) throw GgufParseException("metadata size overflow")
        return a * b
    }

    companion object {
        private const val TYPE_BOOL = 7L
        private const val TYPE_STRING = 8L
        private const val NAMED_TEMPLATE = "tokenizer.chat_template."
        private const val TYPE_ARRAY = 9L
        private const val MAX_STRING = 32L * 1024 * 1024
        private const val MAX_METADATA_BYTES = 32L * 1024 * 1024
        private const val MAX_ARRAY = 20_000_000L
        private const val MAX_TENSORS = 10_000_000L
        private const val MAX_KV = 1_000_000L
        private const val MAX_DIMS = 8L
        private const val MAX_DEPTH = 4

        /**
         * A ChatML-family file without a chat template is almost always a base
         * (pretrained) model: it continues text and does not answer, so its
         * replies look like rambling or loops whatever the sampling.
         */
        const val BASE_MODEL_NOTE = "No chat template: this looks like a base model, which continues text " +
            "instead of answering, so replies will ramble or loop. Use its Instruct version to chat."

        /** The [BASE_MODEL_NOTE] for [file], or null when it has a chat template or cannot be read. */
        fun baseModelNote(file: File): String? = runCatching { parse(file) }.getOrNull()
            ?.takeIf { it.architecture in CHAT_ARCHITECTURES && !it.hasChatTemplate }
            ?.let { BASE_MODEL_NOTE }

        fun parse(file: File): GgufInfo = FileSource(file).use { GgufReader(it).read() }

        fun parse(bytes: ByteArray): GgufInfo = GgufReader(ByteArraySource(bytes)).read()

        fun familyLabel(architecture: String): String = when (architecture) {
            "qwen2" -> "Qwen2"
            "qwen3" -> "Qwen3"
            "qwen35" -> "Qwen3.5"
            "lfm3" -> "LFM3"
            "gemma3" -> "Gemma 3"
            "gemma4" -> "Gemma 4"
            "llama" -> "Llama"
            "minicpm5_moe" -> "MiniCPM5"
            else -> architecture.ifBlank { "Unknown" }
        }

        /** Architectures the engine chats with in ChatML. */
        val CHATML_ARCHITECTURES = setOf("qwen2", "qwen3", "qwen35", "llama")

        /** Architectures whose chat template the engine reads from the file. */
        val CHAT_ARCHITECTURES = CHATML_ARCHITECTURES + setOf("lfm3", "gemma3", "gemma4", "minicpm5_moe")

        /** Families the engine has no GPU or DSP path for yet. MiniCPM5's experts are CPU only. */
        val CPU_ONLY_ARCHITECTURES = setOf("qwen3", "qwen35", "minicpm5_moe")

        /**
         * How well the engine's chat templates cover a model. LFM3, Gemma 3
         * and Gemma 4 have their own. Qwen2.5, Qwen3 and Qwen3.5 use ChatML
         * with the default system message their [template] names (the engine
         * reads it from the GGUF), and Llama files use either ChatML
         * (SmolLM2) or Llama 3's header template. Checked against Hugging
         * Face for Qwen2.5, Qwen3, SmolLM2 and Llama 3; unchecked for other
         * fine-tunes, and refused for a template the engine does not render.
         */
        fun supportFor(architecture: String, name: String, template: String?): ModelSupport = when (architecture) {
            "lfm3", "gemma3", "gemma4" -> ModelSupport.SUPPORTED
            "qwen35" -> when {
                template == null -> ModelSupport.EXPERIMENTAL
                template.contains("<|im_start|>") -> ModelSupport.SUPPORTED
                else -> ModelSupport.UNSUPPORTED
            }
            "qwen2" -> when {
                template == null -> ModelSupport.EXPERIMENTAL
                !template.contains("<|im_start|>") -> ModelSupport.UNSUPPORTED
                template.contains("You are Qwen, created by Alibaba Cloud") -> ModelSupport.SUPPORTED
                else -> ModelSupport.EXPERIMENTAL
            }
            "qwen3" -> when {
                template == null -> ModelSupport.EXPERIMENTAL
                template.contains("<|im_start|>") -> ModelSupport.SUPPORTED
                else -> ModelSupport.UNSUPPORTED
            }
            // The engine's `ChatTemplate::MiniCpm5`: ChatML whose generation
            // prompt opens a reasoning block unless thinking is off.
            "minicpm5_moe" -> when {
                template == null -> ModelSupport.EXPERIMENTAL
                template.contains("enable_thinking is false") && template.contains("{{- '<think>\\n' }}") ->
                    ModelSupport.SUPPORTED
                template.contains("<|im_start|>") -> ModelSupport.EXPERIMENTAL
                else -> ModelSupport.UNSUPPORTED
            }
            "llama" -> when {
                template == null -> ModelSupport.EXPERIMENTAL
                template.contains("<|start_header_id|>") -> ModelSupport.SUPPORTED
                !template.contains("<|im_start|>") -> ModelSupport.UNSUPPORTED
                name.contains("smollm", ignoreCase = true) -> ModelSupport.SUPPORTED
                else -> ModelSupport.EXPERIMENTAL
            }
            else -> ModelSupport.UNSUPPORTED
        }

        fun fileTypeLabel(fileType: Int): String = when (fileType) {
            0 -> "F32"
            1 -> "F16"
            2 -> "Q4_0"
            3 -> "Q4_1"
            7 -> "Q8_0"
            8 -> "Q5_0"
            9 -> "Q5_1"
            10 -> "Q2_K"
            11 -> "Q3_K_S"
            12 -> "Q3_K_M"
            13 -> "Q3_K_L"
            14 -> "Q4_K_S"
            15 -> "Q4_K_M"
            16 -> "Q5_K_S"
            17 -> "Q5_K_M"
            18 -> "Q6_K"
            32 -> "BF16"
            40 -> "Q1_0"
            41 -> "Q2_0"
            else -> if (fileType >= 0) "type $fileType" else "?"
        }

        /**
         * The backends able to load this tensor set. GPU and DSP need every
         * matrix in a format they read, with three engine-side exceptions:
         * Gemma 4's per-layer table is read by row, its per-layer projection
         * stays on the CPU, and its per-layer F32 matrices are converted to
         * Q8_0 before upload (`ple_to_q8_0`). A load can still refuse a file;
         * the library records what actually loaded (PLAN.md 8).
         */
        fun computeBackends(architecture: String, tensors: List<GgufTensor>): Set<Backend> {
            if (tensors.isEmpty()) return emptySet()
            val cpu = tensors.all { runsOnCpu(it) }
            val matrices = tensors.filter { it.dims.size >= 2 }
            val quantizedMatrices = matrices.isNotEmpty() && matrices.all { fitsDevice(it) }
            // Qwen3's per-head q/k norms and Qwen3.5's linear-attention
            // layers have a CPU path only.
            val gpu = cpu && quantizedMatrices && architecture !in CPU_ONLY_ARCHITECTURES
            return buildSet {
                if (cpu) add(Backend.CPU)
                if (gpu) {
                    add(Backend.GPU)
                    add(Backend.DSP)
                }
            }
        }

        /** Whether a matrix fits the GPU and DSP paths as stored, or is converted on load. */
        private fun fitsDevice(t: GgufTensor): Boolean = when {
            t.name in LOOKUP_TABLES -> t.type in TABLE_TYPES
            t.name in DEVICE_CPU_MATRICES -> true
            PLE_MATRICES.matches(t.name) -> t.type == GgufTensorType.F32 || t.type in MATRIX_TYPES
            else -> t.type in MATRIX_TYPES
        }

        /**
         * Why the engine cannot load these tensors, in words, or null when it
         * can: the formats it has no kernels for, named the way a model page
         * names them.
         */
        fun unsupportedReason(tensors: List<GgufTensor>): String? {
            val bad = tensors.filterNot { runsOnCpu(it) }.map { it.type.label }.distinct().sorted()
            return when {
                tensors.isEmpty() -> "The file has no tensors."
                bad.isEmpty() -> null
                else -> "It uses ${bad.joinToString(", ")} weights, which the engine cannot run yet."
            }
        }

        /**
         * The engine's rules (aether-infer `model/gguf.rs`): a table it looks
         * rows up in takes [TABLE_TYPES] (`rows`), every other tensor
         * [CPU_TYPES] (`matrix`, `vector`). Q5_K is a table type only, so a
         * Q5_K_M or Q4_K_S file, whose layers carry Q5_K, does not load; an F16
         * or Q5_0 table does not either.
         */
        private fun runsOnCpu(t: GgufTensor): Boolean =
            if (t.name in LOOKUP_TABLES) t.type in TABLE_TYPES else t.type in CPU_TYPES

        /** Gemma 4's per-layer embeddings, read a row at a time. */
        private val LOOKUP_TABLES = setOf("per_layer_token_embd.weight")

        /**
         * Gemma 4's per-layer projection: the device paths use it on the CPU
         * (`ple_inputs`), so its format never reaches a shader.
         */
        private val DEVICE_CPU_MATRICES = setOf("per_layer_model_proj.weight")

        /**
         * Gemma 4's per-layer blocks. `Weights::ple_to_q8_0` turns their F32
         * matrices into Q8_0 before the GPU or DSP uploads them.
         */
        private val PLE_MATRICES = Regex("""blk\.\d+\.(inp_gate|proj)\.weight""")

        private val TABLE_TYPES = setOf(
            GgufTensorType.F32,
            GgufTensorType.BF16,
            GgufTensorType.Q8_0,
            GgufTensorType.Q4_0,
            GgufTensorType.Q4_K,
            GgufTensorType.Q5_K,
            GgufTensorType.Q6_K,
        )

        private val CPU_TYPES = setOf(
            GgufTensorType.F32,
            GgufTensorType.F16,
            GgufTensorType.BF16,
            GgufTensorType.Q8_0,
            GgufTensorType.Q4_0,
            GgufTensorType.Q5_0,
            GgufTensorType.Q4_K,
            GgufTensorType.Q6_K,
            // Bonsai's 1-bit matrices: CPU only until the device kernels land.
            GgufTensorType.Q1_0,
        )

        private val MATRIX_TYPES = setOf(
            GgufTensorType.Q4_0,
            GgufTensorType.Q5_0,
            GgufTensorType.Q8_0,
            GgufTensorType.Q4_K,
            GgufTensorType.Q6_K,
            GgufTensorType.BF16,
        )
    }
}

/** GGML tensor type ids; names match ggml's enum. */
enum class GgufTensorType(
    val id: Int,
    val label: String,
    /** Elements per ggml block. */
    val blockElements: Int = 1,
    /** Bytes per ggml block; null where the app has no size for the type. */
    val blockBytes: Int? = null,
) {
    F32(0, "F32", 1, 4),
    F16(1, "F16", 1, 2),
    Q4_0(2, "Q4_0", 32, 18),
    Q4_1(3, "Q4_1", 32, 20),
    Q5_0(6, "Q5_0", 32, 22),
    Q5_1(7, "Q5_1", 32, 24),
    Q8_0(8, "Q8_0", 32, 34),
    Q8_1(9, "Q8_1", 32, 36),
    Q2_K(10, "Q2_K", 256, 84),
    Q3_K(11, "Q3_K", 256, 110),
    Q4_K(12, "Q4_K", 256, 144),
    Q5_K(13, "Q5_K", 256, 176),
    Q6_K(14, "Q6_K", 256, 210),
    Q8_K(15, "Q8_K", 256, 292),
    IQ2_XXS(16, "IQ2_XXS"),
    IQ2_XS(17, "IQ2_XS"),
    IQ3_XXS(18, "IQ3_XXS"),
    IQ1_S(19, "IQ1_S"),
    IQ4_NL(20, "IQ4_NL"),
    IQ3_S(21, "IQ3_S"),
    IQ2_S(22, "IQ2_S"),
    IQ4_XS(23, "IQ4_XS"),
    I8(24, "I8", 1, 1),
    I16(25, "I16", 1, 2),
    I32(26, "I32", 1, 4),
    I64(27, "I64", 1, 8),
    F64(28, "F64", 1, 8),
    IQ1_M(29, "IQ1_M"),
    BF16(30, "BF16", 1, 2),
    TQ1_0(34, "TQ1_0"),
    TQ2_0(35, "TQ2_0"),
    MXFP4(39, "MXFP4"),
    NVFP4(40, "NVFP4"),
    Q1_0(41, "Q1_0"),
    UNKNOWN(-1, "?"),
    ;

    companion object {
        fun fromId(id: Int): GgufTensorType = entries.firstOrNull { it.id == id } ?: UNKNOWN
    }
}
