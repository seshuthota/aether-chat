package dev.aether.chatapp.core.duplex

import dev.aether.chatapp.core.models.gguf.FileSource
import dev.aether.chatapp.core.models.gguf.GgufParseException
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.gguf.GgufSource
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The four files a talk needs (`aether-chat-duplex.md` 4.1, 6.2). They are
 * MAdel121/LFM3-Audio-2B-Full-Duplex's non-commercial release: the user
 * imports their own, and nothing here downloads, bundles or names a source.
 *
 * [fileName] is the name a file is stored under in `filesDir/duplex/`. The
 * engine finds the ear head as `earhead.safetensors` next to the sidecar,
 * so those two names are fixed; the other two only need to differ from
 * `.gguf` names the text library would list, and the folder is one the
 * library never reads (`ModelScanner` is not recursive).
 */
enum class DuplexRole(val fileName: String, val label: String) {
    MODEL("model.gguf", "Language model"),
    MMPROJ("mmproj.gguf", "Audio mmproj"),
    SIDECAR("duplex.json", "Sidecar"),
    EARHEAD("earhead.safetensors", "Ear head"),
}

/** What a file is, judged by its content (never its name). */
sealed interface Identification {
    /** [warning]: allowed, but not what the tested build measured. [needsEarhead]: a sidecar that names the ear head. */
    data class Part(val role: DuplexRole, val warning: String? = null, val needsEarhead: Boolean = false) : Identification

    data class Refused(val reason: String) : Identification
}

/** One file of the tested build (4.1). */
data class Expected(val bytes: Long, val sha256: String)

/**
 * The files the engine's D6–D8 measured on the phone: Q4_0 LM, Q8_0 mmproj,
 * the sidecar and the ear head. A match is "the tested build"; another
 * conversion is allowed with a warning (decision 7's default).
 */
object TestedBuild {
    val files: Map<DuplexRole, Expected> = mapOf(
        DuplexRole.MODEL to Expected(982_029_792, "2434eb9d51b7a7a7376ae8c91a176f87ef9c400688c56d5e43bcd1dd6a68da53"),
        DuplexRole.MMPROJ to Expected(303_811_840, "7a28d1600ca81f21a8c414365d9e0c75efe066384088a265dc32a442b194530c"),
        DuplexRole.SIDECAR to Expected(25_943, "afc8058901c1046f8a7e07fddeaedd3f2a70d6c0bfef550179184e4029c92f34"),
        DuplexRole.EARHEAD to Expected(1_428_604, "58c242248438f95dd8562ec3ec2728aed595212c281f08f0c4817171c4565eb2"),
    )

    const val OTHER_BUILD = "A different conversion from the tested build: its timing and drift on the phone were never measured."
}

/** A role's file in the folder a talk would use. */
sealed interface FileState {
    data object Missing : FileState

    data class Tested(val file: File) : FileState

    data class Other(val file: File, val warning: String) : FileState

    data class Bad(val file: File?, val reason: String) : FileState
}

/** The paths [dev.aether.Duplex.open] takes (the ear head sits next to [sidecar]). */
data class DuplexPaths(val model: File, val mmproj: File, val sidecar: File)

/** The folder a talk would read and what each role holds there. */
data class DuplexSet(val dir: File, val states: Map<DuplexRole, FileState>, val fromAdbFolder: Boolean = false) {
    /** Every needed file is there and usable (the tested build or another one). */
    val complete: Boolean
        get() = states.values.all { it is FileState.Tested || it is FileState.Other }

    /** All four are the tested build. */
    val tested: Boolean get() = states.values.all { it is FileState.Tested }

    val paths: DuplexPaths?
        get() = if (!complete) {
            null
        } else {
            DuplexPaths(file(DuplexRole.MODEL)!!, file(DuplexRole.MMPROJ)!!, file(DuplexRole.SIDECAR)!!)
        }

    private fun file(role: DuplexRole): File? = when (val s = states[role]) {
        is FileState.Tested -> s.file
        is FileState.Other -> s.file
        else -> null
    }
}

sealed interface ImportResult {
    data class Imported(val role: DuplexRole, val tested: Boolean, val warning: String?) : ImportResult

    data class Refused(val name: String, val reason: String) : ImportResult
}

class LicenseNotAcceptedException : IllegalStateException(
    "Accept the LFM3 Duplex license first: the weights, clips and ear head are a non-commercial research release.",
)

/**
 * Where the four files live, what they are and whether they are the tested
 * build. Pure file work (no Android types), so the JVM tests drive it with
 * temporary folders.
 *
 * - [dir]: `filesDir/duplex/`, where imports go.
 * - [adbDir]: the developer option's `getExternalFilesDir(null)/duplex/`
 *   for `adb push`, or null when the option is off. When set, a talk reads
 *   that folder instead (files there keep their own names and are
 *   identified by content).
 * - [licenseAccepted]: no import before the license was accepted.
 * - [beforeChange]: closes a talk before an import or a delete changes the
 *   files under it.
 * - [tested]: the tested build's sizes and hashes ([TestedBuild]; tests
 *   pass their own).
 */
class DuplexFiles(
    private val dir: File,
    private val adbDir: suspend () -> File? = { null },
    private val licenseAccepted: suspend () -> Boolean,
    private val beforeChange: suspend () -> Unit = {},
    private val freeBytes: (File) -> Long = { it.usableSpace },
    private val tested: Map<DuplexRole, Expected> = TestedBuild.files,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val _set = MutableStateFlow<DuplexSet?>(null)

    /** The last [check]'s result; null before the first. */
    val set: StateFlow<DuplexSet?> = _set.asStateFlow()

    /** Identifies and verifies the folder a talk would use. Hashes are cached by path, size and time. */
    suspend fun check(): DuplexSet = withContext(io) {
        mutex.withLock { checkLocked() }
    }

    /**
     * Copies one picked file in, hashing it on the way, and stores it under
     * its role's name if its content is one of the four. [size] (if known)
     * drives [onProgress] and the free-space check.
     */
    suspend fun import(
        name: String,
        size: Long?,
        open: () -> InputStream?,
        onProgress: (done: Long, total: Long?) -> Unit = { _, _ -> },
    ): ImportResult = withContext(io) {
        if (!licenseAccepted()) throw LicenseNotAcceptedException()
        // Outside the mutex: closing a talk takes DuplexHost's lock, and its
        // open() reads the files under that lock (one lock order only).
        beforeChange()
        mutex.withLock {
            dir.mkdirs()
            if (size != null && size > 0) {
                val free = freeBytes(dir)
                if (free < size + size / 10) {
                    throw IllegalStateException(
                        "Not enough free space: $name needs ${mib(size + size / 10)} MB, ${mib(free)} MB available.",
                    )
                }
            }
            val part = File(dir, ".import.part")
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                val input = open() ?: throw IllegalStateException("The picker returned no file for $name.")
                input.use { src ->
                    FileOutputStream(part).use { out ->
                        val buffer = ByteArray(256 * 1024)
                        var done = 0L
                        while (true) {
                            val read = src.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            done += read
                            onProgress(done, size)
                        }
                        out.fd.sync()
                    }
                }
                val sha = hex(digest.digest())
                when (val id = DuplexIdentify.identify(part)) {
                    is Identification.Refused -> {
                        part.delete()
                        ImportResult.Refused(name, id.reason)
                    }
                    is Identification.Part -> {
                        val target = File(dir, id.role.fileName)
                        target.delete()
                        if (!part.renameTo(target)) {
                            part.copyTo(target, overwrite = true)
                            part.delete()
                        }
                        val hashes = loadHashes()
                        hashes[target.absolutePath] = Hashed(target.length(), target.lastModified(), sha)
                        saveHashes(hashes)
                        val tested = matchesTested(id.role, target.length(), sha)
                        checkLocked()
                        ImportResult.Imported(id.role, tested, id.warning ?: TestedBuild.OTHER_BUILD.takeIf { !tested })
                    }
                }
            } catch (e: Exception) {
                part.delete()
                throw e
            }
        }
    }

    /** Deletes the imported files (never the adb folder, which is the user's own). */
    suspend fun delete() = withContext(io) {
        beforeChange()
        mutex.withLock {
            DuplexRole.entries.forEach { File(dir, it.fileName).delete() }
            File(dir, ".import.part").delete()
            File(dir, HASHES).delete()
            checkLocked()
        }
    }

    private suspend fun checkLocked(): DuplexSet {
        val adb = adbDir()
        val result = if (adb != null) scanAdb(adb) else scanImported()
        _set.value = result
        return result
    }

    private fun scanImported(): DuplexSet {
        val hashes = loadHashes()
        val states = LinkedHashMap<DuplexRole, FileState>()
        var needsEarhead = true
        for (role in DuplexRole.entries) {
            val file = File(dir, role.fileName)
            if (!file.isFile) {
                states[role] = FileState.Missing
                continue
            }
            val id = DuplexIdentify.identify(file)
            if (role == DuplexRole.SIDECAR) needsEarhead = (id as? Identification.Part)?.needsEarhead ?: true
            states[role] = stateOf(file, id, role, hashes)
        }
        if (!needsEarhead && states[DuplexRole.EARHEAD] == FileState.Missing) states.remove(DuplexRole.EARHEAD)
        saveHashes(hashes)
        return DuplexSet(dir, states)
    }

    /** Any file in the adb folder may be any role; two of one role is an error. */
    private fun scanAdb(adb: File): DuplexSet {
        val hashes = loadHashes()
        val found = HashMap<DuplexRole, MutableList<Pair<File, Identification.Part>>>()
        adb.listFiles { f -> f.isFile && !f.name.startsWith(".") }?.sortedBy { it.name }?.forEach { f ->
            val id = DuplexIdentify.identify(f)
            if (id is Identification.Part) found.getOrPut(id.role) { mutableListOf() } += f to id
        }
        val states = LinkedHashMap<DuplexRole, FileState>()
        var needsEarhead = true
        for (role in DuplexRole.entries) {
            val list = found[role].orEmpty()
            states[role] = when {
                list.isEmpty() -> FileState.Missing
                list.size > 1 -> FileState.Bad(null, "Two files are the ${role.label.lowercase()}: ${list.joinToString { it.first.name }}. Keep one.")
                role == DuplexRole.EARHEAD && list[0].first.name != role.fileName ->
                    FileState.Bad(list[0].first, "Rename ${list[0].first.name} to ${role.fileName}: the engine looks for that name next to the sidecar.")
                else -> stateOf(list[0].first, list[0].second, role, hashes)
            }
            if (role == DuplexRole.SIDECAR && list.size == 1) needsEarhead = list[0].second.needsEarhead
        }
        val sidecar = found[DuplexRole.SIDECAR]?.singleOrNull()?.first
        val earhead = found[DuplexRole.EARHEAD]?.singleOrNull()?.first
        if (sidecar != null && earhead != null && earhead.parentFile != sidecar.parentFile) {
            states[DuplexRole.EARHEAD] = FileState.Bad(earhead, "The ear head must sit next to the sidecar.")
        }
        if (!needsEarhead && states[DuplexRole.EARHEAD] == FileState.Missing) states.remove(DuplexRole.EARHEAD)
        saveHashes(hashes)
        return DuplexSet(adb, states, fromAdbFolder = true)
    }

    private fun stateOf(file: File, id: Identification, role: DuplexRole, hashes: MutableMap<String, Hashed>): FileState =
        when (id) {
            is Identification.Refused -> FileState.Bad(file, id.reason)
            is Identification.Part -> when {
                id.role != role -> FileState.Bad(file, "This file is the ${id.role.label.lowercase()}, not the ${role.label.lowercase()}.")
                matchesTested(role, file.length(), sha256Cached(file, hashes)) -> FileState.Tested(file)
                else -> FileState.Other(file, id.warning ?: TestedBuild.OTHER_BUILD)
            }
        }

    private fun matchesTested(role: DuplexRole, bytes: Long, sha: String): Boolean {
        val want = tested[role] ?: return false
        return want.bytes == bytes && want.sha256 == sha
    }

    /** The file's SHA-256, from the cache when its size and time are unchanged. */
    private fun sha256Cached(file: File, hashes: MutableMap<String, Hashed>): String {
        val key = file.absolutePath
        val cached = hashes[key]
        if (cached != null && cached.size == file.length() && cached.modified == file.lastModified()) return cached.sha256
        // A file whose size is not the tested one cannot match: skip hashing a GB for nothing.
        val sizes = tested.values.map { it.bytes }.toSet()
        val sha = if (file.length() in sizes) sha256(file) else "size-${file.length()}"
        hashes[key] = Hashed(file.length(), file.lastModified(), sha)
        return sha
    }

    @Serializable
    private data class Hashed(val size: Long, val modified: Long, val sha256: String)

    private fun loadHashes(): MutableMap<String, Hashed> {
        val f = File(dir, HASHES)
        if (!f.isFile) return mutableMapOf()
        return runCatching { json.decodeFromString<Map<String, Hashed>>(f.readText()).toMutableMap() }.getOrElse { mutableMapOf() }
    }

    private fun saveHashes(hashes: Map<String, Hashed>) {
        // Only files that still exist keep an entry; an empty cache is no file.
        val kept = hashes.filterKeys { File(it).exists() }
        if (kept.isEmpty()) {
            File(dir, HASHES).delete()
            return
        }
        dir.mkdirs()
        runCatching { File(dir, HASHES).writeText(json.encodeToString<Map<String, Hashed>>(kept)) }
    }

    companion object {
        private const val HASHES = ".hashes.json"
        private val json = Json { ignoreUnknownKeys = true }

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return hex(digest.digest())
        }

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { String.format(Locale.US, "%02x", it) }

        private fun mib(bytes: Long): Long = bytes / (1024 * 1024)
    }
}

/**
 * Tells the four files apart by content (6.2):
 * - a GGUF of architecture `lfm3` with no `clip.*` key and LFM3-Audio's
 *   named templates (`asr`): the LM. A text LFM3 has the same tensors but
 *   no audio templates, so it is refused;
 * - a GGUF with `clip.has_gen_audio_encoder`: the mmproj (one without it
 *   hears but cannot speak: refused);
 * - JSON with `prompt` and `silence`: the sidecar (the engine validates
 *   the rest at open);
 * - safetensors with `projection.components` and `blocks.0.conv.weight`:
 *   the ear head.
 *
 * The header alone cannot tell the duplex merge from the base LFM3-Audio
 * LM or mmproj (same keys and tensors); the SHA-256 against the tested
 * build is what does.
 */
object DuplexIdentify {
    /** The largest sidecar or safetensors header read as JSON (the real ones are 26 KB and 1.4 KB). */
    private const val MAX_JSON = 4 * 1024 * 1024

    fun identify(file: File): Identification = try {
        FileSource(file).use { identify(it) }
    } catch (e: java.io.IOException) {
        Identification.Refused("Cannot read the file: ${e.message}")
    }

    fun identify(source: GgufSource): Identification {
        if (source.size < 8) return Identification.Refused("The file is empty or truncated.")
        val head = source.read(0, 8)
        return when {
            head[0] == 'G'.code.toByte() && head[1] == 'G'.code.toByte() && head[2] == 'U'.code.toByte() && head[3] == 'F'.code.toByte() ->
                gguf(source)
            firstNonSpace(source) == '{'.code.toByte() -> sidecar(source)
            else -> safetensors(source, head)
        }
    }

    private fun gguf(source: GgufSource): Identification {
        val info = try {
            GgufReader(source).read()
        } catch (e: GgufParseException) {
            return Identification.Refused("A damaged or truncated GGUF: ${e.message}")
        }
        return when {
            info.architecture == "clip" || info.hasClipKeys -> when {
                info.hasGenAudioEncoder -> Identification.Part(DuplexRole.MMPROJ, mmprojWarning(info.fileType, info.quantization))
                else -> Identification.Refused(
                    "An mmproj without the speech generator (clip.has_gen_audio_encoder): it can hear but not speak. " +
                        "LFM3 Duplex needs the audio mmproj with the depth decoder and codec.",
                )
            }
            info.architecture == "lfm3" && "asr" in info.namedTemplates ->
                Identification.Part(DuplexRole.MODEL, modelWarning(info.fileType, info.quantization))
            info.architecture == "lfm3" -> Identification.Refused(
                "A text LFM3 model, not the LFM3-Audio language model the duplex talk runs.",
            )
            else -> Identification.Refused(
                "A ${info.family} model (${info.architecture}), not one of LFM3 Duplex's files.",
            )
        }
    }

    /** The tested LM is Q4_0 (file type 2); Q4_K (14, 15) is known to run at about half real time. */
    private fun modelWarning(fileType: Int, quantization: String): String? = when (fileType) {
        2 -> null
        14, 15 -> "This language model is $quantization: on the phone Q4_K_M runs at about half real time " +
            "(the tested build is Q4_0), so a talk will stutter and fall behind."
        else -> "This language model is $quantization, not the tested Q4_0: its timing on the phone was never measured."
    }

    /**
     * The tested mmproj is Q8_0 (file type 7). The unquantized one misses the
     * budget past about 2000 positions; the engine's "F32" mmproj says file
     * type 1 (its tensors are F32 and F16), so both 0 and 1 warn.
     */
    private fun mmprojWarning(fileType: Int, quantization: String): String? = when (fileType) {
        7 -> null
        0, 1 -> "This mmproj is unquantized ($quantization): it misses the 80 ms step once a talk passes " +
            "about 2000 positions (the tested build is Q8_0)."
        else -> "This mmproj is $quantization, not the tested Q8_0: its timing on the phone was never measured."
    }

    private fun sidecar(source: GgufSource): Identification {
        if (source.size > MAX_JSON) return Identification.Refused("A JSON file too large to be the duplex sidecar.")
        val obj = parseObject(source.read(0, source.size.toInt()))
            ?: return Identification.Refused("Not valid JSON, so not the duplex sidecar.")
        return if ("prompt" in obj && "silence" in obj) {
            Identification.Part(DuplexRole.SIDECAR, needsEarhead = "earhead" in obj)
        } else {
            Identification.Refused("A JSON file without the sidecar's prompt and silence.")
        }
    }

    /** safetensors: a little-endian u64 header length, then that many bytes of JSON. */
    private fun safetensors(source: GgufSource, head: ByteArray): Identification {
        var n = 0L
        for (i in 7 downTo 0) n = (n shl 8) or (head[i].toLong() and 0xff)
        if (n <= 2 || n > MAX_JSON || n > source.size - 8) {
            return Identification.Refused("Not a GGUF, the sidecar or the ear head.")
        }
        val obj = parseObject(source.read(8, n.toInt()))
            ?: return Identification.Refused("Not a GGUF, the sidecar or the ear head.")
        return if ("projection.components" in obj && "blocks.0.conv.weight" in obj) {
            Identification.Part(DuplexRole.EARHEAD)
        } else {
            Identification.Refused("A safetensors file, but not the ear head (no projection.components and blocks.0.conv.weight).")
        }
    }

    private fun parseObject(bytes: ByteArray): JsonObject? =
        runCatching { Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject }.getOrNull()

    private fun firstNonSpace(source: GgufSource): Byte? {
        val n = minOf(source.size, 64L).toInt()
        return source.read(0, n).firstOrNull { it != ' '.code.toByte() && it != '\n'.code.toByte() && it != '\r'.code.toByte() && it != '\t'.code.toByte() }
    }
}
