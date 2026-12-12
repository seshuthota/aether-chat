package dev.aether.chatapp.core.models.moe

import dev.aether.chatapp.core.models.gguf.FileSource
import dev.aether.chatapp.core.models.gguf.GgufInfo
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.gguf.GgufTensor
import dev.aether.chatapp.core.models.gguf.GgufTensorType
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExpertFilesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val miniCpm5: GgufInfo by lazy { header("minicpm5-15b-a2.5b-q4_k_m") }
    private val dense: GgufInfo by lazy { header("smollm2-135m-q4_0") }

    private fun header(name: String) = GgufReader.parse(
        javaClass.getResourceAsStream("/gguf/$name.header.gguf.gz")!!.use { GZIPInputStream(it).readBytes() },
    )

    /** A tiny model: one dense layer, then two with 4 experts of 8 F32 each a matrix (384 bytes of experts a layer). */
    private val tiny: GgufInfo by lazy {
        val tensors = (1..2).flatMap { l ->
            listOf(GgufTensor("blk.$l.ffn_gate_inp.weight", listOf(6, 4), GgufTensorType.F32, 0)) +
                listOf("gate", "up", "down").map { GgufTensor("blk.$l.ffn_${it}_exps.weight", listOf(2, 4, 4), GgufTensorType.F32, 0) }
        }
        miniCpm5.copy(tensors = tensors, metadataBytes = 100)
    }

    private fun safetensors(tensors: Map<String, List<Long>>, cut: Int = 0): File {
        var at = 0L
        val json = tensors.entries.joinToString(",", "{\"__metadata__\":{\"format\":\"pt\"},", "}") { (name, shape) ->
            val end = at + shape.fold(2L) { a, b -> a * b }
            "\"$name\":{\"dtype\":\"BF16\",\"shape\":$shape,\"data_offsets\":[$at,$end]}".also { at = end }
        }.toByteArray()
        val bytes = ByteBuffer.allocate(8 + json.size + at.toInt()).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(json.size.toLong()).put(json).array()
        return temp.newFile().apply { writeBytes(bytes.copyOf(bytes.size - cut)) }
    }

    private fun tinyPredictor(shape: List<Long> = listOf(4, 6), layers: IntRange = 1..2) = layers.associate {
        "blk.$it.ffn_gate_inp_pred.weight" to shape
    }

    private fun model(name: String = "Mini.Q4_K_M.gguf", bytes: Int = 2000) =
        File(temp.root, name).apply { writeBytes(ByteArray(bytes)) }

    @Test
    fun theCompanionsAreNamedAfterTheModel() {
        val paths = ExpertPaths(File("/m/MiniCPM5-15B-A2.5B-Q4_K_M.gguf"))
        assertEquals(File("/m/MiniCPM5-15B-A2.5B-Q4_K_M.experts"), paths.pack)
        assertEquals(File("/m/MiniCPM5-15B-A2.5B-Q4_K_M.partial"), paths.packPartial)
        assertEquals(File("/m/MiniCPM5-15B-A2.5B-Q4_K_M.predictor.safetensors"), paths.predictor)
    }

    @Test
    fun deletingRemovesOnlyThisModelsCompanions() {
        val mine = ExpertPaths(model("a.gguf"))
        val other = ExpertPaths(model("a-2.gguf"))
        for (p in listOf(mine, other)) listOf(p.pack, p.packPartial, p.predictor).forEach { it.writeText("x") }
        assertEquals(3, mine.bytes())
        mine.delete()
        assertEquals(0, mine.bytes())
        assertEquals(3, other.bytes())
        assertTrue(mine.model.exists())
    }

    @Test
    fun aPredictorIsKnownByItsTensorsAndTheMeasuredOneByItsHash() {
        val file = safetensors(tinyPredictor())
        assertEquals(PredictorCheck.Other, PredictorFile.check(file, tiny))
        assertEquals(
            PredictorCheck.Tested,
            PredictorFile.check(file, tiny, testedBytes = file.length(), testedSha = PredictorFile.sha256(file)),
        )
        // MiniCPM5's shapes: [160, 2048] for layers 1 to 27.
        val real = tinyPredictor(listOf(160, 2048), 1..27)
        assertEquals(PredictorCheck.Other, PredictorFile.check(safetensors(real), miniCpm5))
    }

    @Test
    fun anotherModelsPredictorSaysWhy() {
        fun why(tensors: Map<String, List<Long>>) = (PredictorFile.check(safetensors(tensors), tiny) as PredictorCheck.WrongModel).reason
        assertEquals("It has no blk.2.ffn_gate_inp_pred.weight.", why(tinyPredictor(layers = 1..1)))
        assertEquals("Its blk.1.ffn_gate_inp_pred.weight is [4, 8], not [4, 6].", why(tinyPredictor(listOf(4, 8))))
        assertTrue(why(tinyPredictor() + ("blk.1.ffn_gate_inp_pred_prev.weight" to listOf(4L, 5L))).startsWith("Layer 1's"))
        assertTrue(PredictorFile.check(safetensors(tinyPredictor()), dense) is PredictorCheck.WrongModel)
    }

    @Test
    fun otherFilesAreNotPredictors() {
        assertEquals(PredictorCheck.NotAPredictor, PredictorFile.check(safetensors(mapOf("blocks.0.conv.weight" to listOf(2L))), tiny))
        // Cut short by one byte: a copy that did not finish.
        assertEquals(PredictorCheck.NotAPredictor, PredictorFile.check(safetensors(tinyPredictor(), cut = 1), tiny))
        assertNull(PredictorFile.shapes(temp.newFile().apply { writeText("GGUF") }))
        assertNull(PredictorFile.shapes(temp.newFile().apply { writeBytes(ByteArray(64) { -1 }) }))
    }

    private fun build(model: File, info: GgufInfo = tiny, free: Long = 1_000_000, write: (File, File) -> Unit) =
        buildExpertPack(model, { free }, { info }, write)

    /** What the engine does: `.partial`, then a rename. */
    private fun enginePack(bytes: Int = 768): (File, File) -> Unit = { m, out ->
        val partial = ExpertPaths(m).packPartial
        partial.writeBytes(ByteArray(bytes))
        if (!partial.renameTo(out)) throw IOException("No such file or directory")
    }

    @Test
    fun thePackIsBuiltOnceOverLeftovers() {
        val paths = ExpertPaths(model())
        paths.packPartial.writeText("killed")
        paths.pack.writeText("cut short")
        assertNull(build(paths.model, write = enginePack()))
        assertTrue(packReady(paths.pack, tiny))
        assertFalse(paths.packPartial.exists())
        assertNull(build(paths.model) { _, _ -> error("built twice") })
    }

    @Test
    fun aPackIsNotStartedWithoutSpaceOrAWholeModel() {
        val never: (File, File) -> Unit = { _, _ -> error("must not start") }
        assertTrue(build(model(), free = 800, write = never)!!.startsWith("Not enough free space"))
        assertEquals("The model file is incomplete.", build(model(bytes = 900), write = never))
        assertEquals("This model has no experts to pack.", build(model(), info = dense, write = never))
        assertEquals("The model file is missing.", build(File(temp.root, "gone.gguf"), write = never))
    }

    @Test
    fun aFailedWriteLeavesNothingBehind() {
        val paths = ExpertPaths(model())
        val error = build(paths.model) { m, _ ->
            ExpertPaths(m).packPartial.writeText("half")
            throw IOException("No space left on device")
        }
        assertEquals("No space left on device", error)
        assertEquals(0, paths.bytes())
        assertEquals("The expert pack came out incomplete.", build(paths.model, write = enginePack(bytes = 10)))
    }

    @Test
    fun aModelDeletedDuringTheBuildTakesItsPackWithIt() {
        val paths = ExpertPaths(model())
        val error = build(paths.model) { m, out ->
            enginePack()(m, out)
            m.delete()
        }
        assertEquals("The model was removed.", error)
        assertFalse(paths.pack.exists())
    }

    @Test
    fun theFileSourceWindowReturnsTheFilesBytes() {
        val bytes = ByteArray(700_000) { (it * 31 + it / 256).toByte() }
        val file = temp.newFile().apply { writeBytes(bytes) }
        FileSource(file).use { source ->
            // Within a window, across its end, longer than one, backwards, and up to the last byte.
            for ((at, n) in listOf(0 to 8, 5 to 100, 262_140 to 8, 10 to 300_000, 3 to 4, 699_990 to 10, 700_000 to 0)) {
                assertArrayEquals("$n at $at", bytes.copyOfRange(at, at + n), source.read(at.toLong(), n))
            }
        }
    }
}
