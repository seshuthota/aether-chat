package dev.aether.chatapp.core.models

import java.io.File

/** A .gguf file the app can load. [name] is the file name without ".gguf". */
data class LocalModel(val file: File, val name: String)

/**
 * Finds `.gguf` files in the library folder, the app's internal files and
 * (for `adb push`) its external files directory. One entry per path.
 */
object ModelScanner {
    fun scan(filesDir: File, externalDir: File?): List<LocalModel> {
        val dirs = listOf(File(filesDir, "models"), filesDir, externalDir)
        return dirs
            .filterNotNull()
            .asSequence()
            .flatMap { dir ->
                dir.listFiles { f -> f.isFile && f.name.endsWith(".gguf", ignoreCase = true) }
                    ?.asSequence()
                    ?: emptySequence()
            }
            .distinctBy { it.absolutePath }
            .sortedBy { it.name.lowercase() }
            .map { LocalModel(it, it.nameWithoutExtension) }
            .toList()
    }
}
