package dev.aether.chatapp.core.duplex

import dev.aether.chatapp.core.models.ModelScanner
import dev.aether.chatapp.core.models.gguf.ByteArraySource
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DuplexFilesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun id(bytes: ByteArray) = DuplexIdentify.identify(ByteArraySource(bytes))

    private fun part(bytes: ByteArray): Identification.Part {
        val id = id(bytes)
        assertTrue("expected a part, got $id", id is Identification.Part)
        return id as Identification.Part
    }

    private fun refused(bytes: ByteArray): String {
        val id = id(bytes)
        assertTrue("expected a refusal, got $id", id is Identification.Refused)
        return (id as Identification.Refused).reason
    }

    // ------------------------------------------------------------ identification

    @Test
    fun identifiesTheFourByContent() {
        assertEquals(Identification.Part(DuplexRole.MODEL), part(DuplexFixtures.model()))
        assertEquals(Identification.Part(DuplexRole.MMPROJ), part(DuplexFixtures.mmproj()))
        assertEquals(Identification.Part(DuplexRole.SIDECAR, needsEarhead = true), part(DuplexFixtures.sidecar()))
        assertEquals(Identification.Part(DuplexRole.SIDECAR, needsEarhead = false), part(DuplexFixtures.sidecar(earhead = false)))
        assertEquals(Identification.Part(DuplexRole.EARHEAD), part(DuplexFixtures.earhead()))
    }

    @Test
    fun aTextLfm3IsNotTheLm() {
        assertTrue(refused(DuplexFixtures.textLfm3()).contains("text LFM3"))
    }

    @Test
    fun anMmprojThatCannotSpeakIsRefused() {
        assertTrue(refused(DuplexFixtures.mmproj(speaks = false)).contains("hear but not speak"))
        assertTrue(refused(DuplexFixtures.visionMmproj()).contains("speech generator"))
    }

    @Test
    fun otherModelsAndFilesAreRefused() {
        assertTrue(refused(DuplexFixtures.qwen()).contains("qwen2"))
        assertTrue(refused(DuplexFixtures.otherJson()).contains("sidecar"))
        assertTrue(refused(DuplexFixtures.otherSafetensors()).contains("not the ear head"))
        refused("hello, not a model at all".toByteArray())
        refused(ByteArray(0))
    }

    @Test
    fun aTruncatedGgufIsRefused() {
        val lm = DuplexFixtures.model()
        assertTrue(refused(lm.copyOf(lm.size / 2)).contains("truncated"))
    }

    @Test
    fun otherQuantizationsWarn() {
        // Q4_K_M (15) runs at about half real time on the phone (plan 4.1).
        assertTrue(part(DuplexFixtures.model(fileType = 15)).warning!!.contains("half real time"))
        assertTrue(part(DuplexFixtures.model(fileType = 7)).warning!!.contains("never measured"))
        // The F32 mmproj misses the budget past about 2000 positions.
        assertTrue(part(DuplexFixtures.mmproj(fileType = 0)).warning!!.contains("2000 positions"))
        assertTrue(part(DuplexFixtures.mmproj(fileType = 1)).warning!!.contains("unquantized"))
        assertNull(part(DuplexFixtures.mmproj()).warning)
    }

    // ------------------------------------------------------------ the folder

    private val fourFiles = mapOf(
        DuplexRole.MODEL to DuplexFixtures.model(),
        DuplexRole.MMPROJ to DuplexFixtures.mmproj(),
        DuplexRole.SIDECAR to DuplexFixtures.sidecar(),
        DuplexRole.EARHEAD to DuplexFixtures.earhead(),
    )

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** The synthetic four as "the tested build". */
    private val syntheticTested = fourFiles.mapValues { (_, b) -> Expected(b.size.toLong(), sha(b)) }

    private fun files(
        dir: File,
        accepted: Boolean = true,
        adb: File? = null,
        tested: Map<DuplexRole, Expected> = syntheticTested,
        free: Long = Long.MAX_VALUE,
        changes: MutableList<String> = mutableListOf(),
    ) = DuplexFiles(
        dir = dir,
        adbDir = { adb },
        licenseAccepted = { accepted },
        beforeChange = { changes += "close" },
        freeBytes = { free },
        tested = tested,
        io = Dispatchers.Unconfined,
    )

    private fun importAll(f: DuplexFiles, files: Map<String, ByteArray>): List<ImportResult> = runBlocking {
        files.map { (name, bytes) -> f.import(name, bytes.size.toLong(), { bytes.inputStream() }) }
    }

    @Test
    fun anEmptyFolderIsMissingEverything() = runBlocking {
        val set = files(tmp.newFolder("duplex")).check()
        assertFalse(set.complete)
        assertNull(set.paths)
        assertTrue(set.states.values.all { it == FileState.Missing })
    }

    @Test
    fun importStoresEachFileUnderItsRoleAndVerifiesIt() = runBlocking {
        val dir = File(tmp.root, "duplex")
        val changes = mutableListOf<String>()
        val f = files(dir, changes = changes)
        // Picker names say nothing: identification is by content.
        val results = importAll(
            f,
            mapOf(
                "a.bin" to fourFiles.getValue(DuplexRole.EARHEAD),
                "b.bin" to fourFiles.getValue(DuplexRole.MODEL),
                "c.bin" to fourFiles.getValue(DuplexRole.SIDECAR),
                "d.bin" to fourFiles.getValue(DuplexRole.MMPROJ),
            ),
        )
        assertEquals(
            listOf(DuplexRole.EARHEAD, DuplexRole.MODEL, DuplexRole.SIDECAR, DuplexRole.MMPROJ),
            results.map { (it as ImportResult.Imported).role },
        )
        assertTrue(results.all { (it as ImportResult.Imported).tested })
        assertEquals("every import closes a talk first", 4, changes.size)
        for (role in DuplexRole.entries) assertTrue(File(dir, role.fileName).isFile)

        val set = f.check()
        assertTrue(set.complete)
        assertTrue(set.tested)
        assertEquals(File(dir, "model.gguf"), set.paths!!.model)
        assertEquals(File(dir, "duplex.json"), set.paths!!.sidecar)
        assertEquals(set, f.set.value)
    }

    @Test
    fun anotherBuildIsAllowedWithAWarning() = runBlocking {
        val dir = File(tmp.root, "duplex")
        // The real table: the synthetic files are "a different conversion".
        val f = files(dir, tested = TestedBuild.files)
        val results = importAll(f, fourFiles.mapKeys { it.key.fileName })
        assertTrue(results.all { it is ImportResult.Imported && !it.tested && it.warning == TestedBuild.OTHER_BUILD })
        val set = f.check()
        assertTrue(set.complete)
        assertFalse(set.tested)
        assertTrue(set.states.values.all { it is FileState.Other })
    }

    @Test
    fun aRefusedImportLeavesNothingBehind() = runBlocking {
        val dir = File(tmp.root, "duplex")
        val f = files(dir)
        val result = importAll(f, mapOf("LFM3-1.7B-Q4_0.gguf" to DuplexFixtures.textLfm3())).single()
        assertTrue(result is ImportResult.Refused)
        assertTrue(dir.list()!!.toList().toString(), dir.listFiles()!!.all { it.name == ".hashes.json" })
    }

    @Test
    fun noImportWithoutTheLicense() {
        val f = files(File(tmp.root, "duplex"), accepted = false)
        try {
            importAll(f, mapOf("m.gguf" to DuplexFixtures.model()))
            throw AssertionError("import ran without the license")
        } catch (_: LicenseNotAcceptedException) {
        }
        assertFalse(File(tmp.root, "duplex/model.gguf").exists())
    }

    @Test
    fun notEnoughSpaceIsRefusedBeforeCopying() {
        val f = files(File(tmp.root, "duplex"), free = 10)
        try {
            importAll(f, mapOf("m.gguf" to DuplexFixtures.model()))
            throw AssertionError("import ran without space")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("free space"))
        }
    }

    @Test
    fun aSidecarWithoutAnEarheadNeedsNone() = runBlocking {
        val dir = File(tmp.root, "duplex")
        val f = files(dir, tested = TestedBuild.files)
        importAll(
            f,
            mapOf(
                "m" to DuplexFixtures.model(),
                "p" to DuplexFixtures.mmproj(),
                "s" to DuplexFixtures.sidecar(earhead = false),
            ),
        )
        val set = f.check()
        assertTrue(set.complete)
        assertFalse(DuplexRole.EARHEAD in set.states)
    }

    @Test
    fun deleteRemovesTheImportedFilesAndClosesATalk() = runBlocking {
        val dir = File(tmp.root, "duplex")
        val changes = mutableListOf<String>()
        val f = files(dir, changes = changes)
        importAll(f, fourFiles.mapKeys { it.key.fileName })
        changes.clear()
        f.delete()
        assertEquals(listOf("close"), changes)
        assertTrue(dir.listFiles()!!.isEmpty())
        assertFalse(f.check().complete)
    }

    @Test
    fun aWrongFileUnderARoleNameIsBad() = runBlocking {
        val dir = tmp.newFolder("duplex")
        File(dir, "model.gguf").writeBytes(DuplexFixtures.mmproj())
        val set = files(dir).check()
        assertTrue((set.states[DuplexRole.MODEL] as FileState.Bad).reason.contains("audio mmproj"))
    }

    @Test
    fun theAdbFolderIsReadByContentWithItsOwnNames() = runBlocking {
        val adb = tmp.newFolder("external", "duplex")
        File(adb, "LFM3-Duplex-2B-Q4_0.gguf").writeBytes(fourFiles.getValue(DuplexRole.MODEL))
        File(adb, "mmproj-LFM3-Duplex-Q8_0.gguf").writeBytes(fourFiles.getValue(DuplexRole.MMPROJ))
        File(adb, "duplex.json").writeBytes(fourFiles.getValue(DuplexRole.SIDECAR))
        File(adb, "earhead.safetensors").writeBytes(fourFiles.getValue(DuplexRole.EARHEAD))
        File(adb, "notes.txt").writeText("ignored")
        val set = files(File(tmp.root, "duplex"), adb = adb).check()
        assertTrue(set.fromAdbFolder)
        assertTrue(set.tested)
        assertEquals("LFM3-Duplex-2B-Q4_0.gguf", set.paths!!.model.name)
    }

    @Test
    fun theAdbFolderNeedsTheEarheadsOwnName() = runBlocking {
        val adb = tmp.newFolder("external", "duplex")
        File(adb, "lm.gguf").writeBytes(fourFiles.getValue(DuplexRole.MODEL))
        File(adb, "mm.gguf").writeBytes(fourFiles.getValue(DuplexRole.MMPROJ))
        File(adb, "duplex.json").writeBytes(fourFiles.getValue(DuplexRole.SIDECAR))
        File(adb, "head.safetensors").writeBytes(fourFiles.getValue(DuplexRole.EARHEAD))
        val set = files(File(tmp.root, "duplex"), adb = adb).check()
        assertFalse(set.complete)
        assertTrue((set.states[DuplexRole.EARHEAD] as FileState.Bad).reason.contains("earhead.safetensors"))
    }

    @Test
    fun twoFilesOfOneRoleInTheAdbFolderAreBad() = runBlocking {
        val adb = tmp.newFolder("external", "duplex")
        File(adb, "a.gguf").writeBytes(DuplexFixtures.model())
        File(adb, "b.gguf").writeBytes(DuplexFixtures.model(fileType = 15))
        val set = files(File(tmp.root, "duplex"), adb = adb).check()
        assertTrue((set.states[DuplexRole.MODEL] as FileState.Bad).reason.contains("Two files"))
    }

    // ------------------------------------------------------------ the text library

    @Test
    fun theTextLibraryNeverSeesTheDuplexFiles() {
        val filesDir = tmp.newFolder("files")
        val externalDir = tmp.newFolder("ext")
        for (base in listOf(File(filesDir, "duplex"), File(externalDir, "duplex"))) {
            base.mkdirs()
            File(base, "model.gguf").writeBytes(DuplexFixtures.model())
            File(base, "mmproj.gguf").writeBytes(DuplexFixtures.mmproj())
            File(base, "LFM3-Duplex-2B-Q4_0.gguf").writeBytes(DuplexFixtures.model())
            File(base, "duplex.json").writeBytes(DuplexFixtures.sidecar())
            File(base, "earhead.safetensors").writeBytes(DuplexFixtures.earhead())
        }
        assertEquals(emptyList<Any>(), ModelScanner.scan(filesDir, externalDir))
    }

    // ------------------------------------------------------------ the real files

    /**
     * The tested build itself, read from the engine's hostdata when this PC
     * has it (skipped elsewhere: the files are never in the repo). Checks the
     * identification of real headers and the 4.1 table's sizes and hashes.
     */
    @Test
    fun theRealFilesWhenPresent() = runBlocking {
        val gguf = File(System.getProperty("user.dir")!!, "../../aether-infer/hostdata/lfm3-duplex/gguf").canonicalFile
        val names = mapOf(
            DuplexRole.MODEL to "LFM3-Duplex-2B-Q4_0.gguf",
            DuplexRole.MMPROJ to "mmproj-LFM3-Duplex-Q8_0.gguf",
            DuplexRole.SIDECAR to "duplex.json",
            DuplexRole.EARHEAD to "earhead.safetensors",
        )
        assumeTrue("no duplex files at $gguf", names.values.all { File(gguf, it).isFile })
        for ((role, name) in names) {
            assertEquals(name, Identification.Part(role, needsEarhead = role == DuplexRole.SIDECAR), DuplexIdentify.identify(File(gguf, name)))
        }
        // The other builds next to them warn as plan 4.1 says.
        File(gguf, "LFM3-Duplex-2B-Q4_K_M.gguf").takeIf { it.isFile }?.let {
            assertTrue((DuplexIdentify.identify(it) as Identification.Part).warning!!.contains("half real time"))
        }
        File(gguf, "mmproj-LFM3-Duplex-F32.gguf").takeIf { it.isFile }?.let {
            assertTrue((DuplexIdentify.identify(it) as Identification.Part).warning!!.contains("2000 positions"))
        }
        // The engine's text LFM3, if present, is refused as the LM.
        File(gguf, "../../../testdata/gguf/LFM3-1.7B-Q4_K_M.gguf").canonicalFile.takeIf { it.isFile }?.let {
            assertTrue(DuplexIdentify.identify(it) is Identification.Refused)
        }

        // Read in place through a copy-free adb-folder view of the tested build.
        val adb = tmp.newFolder("adb")
        for ((_, name) in names) {
            java.nio.file.Files.createSymbolicLink(File(adb, name).toPath(), File(gguf, name).toPath())
        }
        val set = files(File(tmp.root, "duplex"), adb = adb, tested = TestedBuild.files).check()
        assertTrue(set.states.toString(), set.tested)
        assertNotNull(set.paths)
    }
}
