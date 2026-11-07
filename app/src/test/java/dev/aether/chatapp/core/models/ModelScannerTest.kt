package dev.aether.chatapp.core.models

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelScannerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun touch(file: File) {
        file.parentFile?.mkdirs()
        file.writeText("not a real model")
    }

    @Test
    fun findsModelsInTheLibraryInternalAndExternalFolders() {
        val internal = temp.newFolder("files")
        val external = temp.newFolder("external")
        touch(File(internal, "models/library.gguf"))
        touch(File(internal, "pushed.gguf"))
        touch(File(external, "shared.GGUF"))
        touch(File(external, "notes.txt"))

        val found = ModelScanner.scan(internal, external)

        assertEquals(listOf("library", "pushed", "shared"), found.map { it.name })
    }

    @Test
    fun theSameFileIsListedOnce() {
        val internal = temp.newFolder("files")
        touch(File(internal, "model.gguf"))

        val found = ModelScanner.scan(internal, internal)

        assertEquals(1, found.size)
    }

    @Test
    fun aMissingFolderIsNotAnError() {
        val internal = temp.newFolder("files")
        assertEquals(emptyList<LocalModel>(), ModelScanner.scan(internal, null))
    }
}
