package dev.aether.chatapp.core.models.moe

import dev.aether.chatapp.core.models.gguf.GgufInfo
import dev.aether.chatapp.core.models.gguf.GgufReader
import java.io.File

/**
 * Builds a model's expert pack: the checks around the engine's one blocking
 * call (`Aether.packExperts`), which writes `.partial` and renames it when
 * whole. Pure file work, so the JVM tests drive it.
 *
 * The call cannot be interrupted. A model deleted meanwhile takes its
 * `.partial` with it, so the engine's rename fails; should the pack have been
 * finished just before, it is removed here.
 *
 * @return null when the pack is there, else why not, in words for the library.
 */
fun buildExpertPack(
    model: File,
    freeBytes: (File) -> Long,
    parse: (File) -> GgufInfo = { GgufReader.parse(it) },
    write: (model: File, pack: File) -> Unit,
): String? {
    val paths = ExpertPaths(model)
    if (!model.isFile) return "The model file is missing."
    val info = try {
        parse(model)
    } catch (e: Exception) {
        return e.message ?: "The model file cannot be read."
    }
    val experts = info.expertBytes?.takeIf { it > 0 } ?: return "This model has no experts to pack."
    if (packReady(paths.pack, info)) return null
    // A file still being copied in by adb has its header before its data.
    if (model.length() < info.metadataBytes + info.tensors.sumOf { it.bytes ?: 0L }) return "The model file is incomplete."
    // Leftovers of a build that was killed, or a pack cut short.
    paths.packPartial.delete()
    paths.pack.delete()
    val need = experts + experts / 10
    val free = freeBytes(model.parentFile ?: model)
    if (free < need) return "Not enough free space: the expert pack needs ${gb(need)}, ${gb(free)} available."
    try {
        write(model, paths.pack)
    } catch (e: Exception) {
        paths.packPartial.delete()
        return e.message ?: e.javaClass.simpleName
    }
    if (!model.exists()) {
        paths.delete()
        return "The model was removed."
    }
    return if (packReady(paths.pack, info)) null else "The expert pack came out incomplete."
}

private fun gb(bytes: Long) = String.format(java.util.Locale.US, "%.1f GB", bytes / 1e9)
