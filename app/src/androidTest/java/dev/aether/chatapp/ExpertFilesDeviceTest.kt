package dev.aether.chatapp

import android.net.Uri
import android.os.SystemClock
import android.system.Os
import android.view.WindowManager
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.data.AppDatabase
import dev.aether.chatapp.core.data.ExpertRepository
import dev.aether.chatapp.core.data.Imported
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.data.ModelRepository
import dev.aether.chatapp.core.data.PackState
import dev.aether.chatapp.core.engine.EngineHost
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.gguf.GgufSource
import dev.aether.chatapp.core.models.moe.ExpertPaths
import dev.aether.chatapp.core.models.moe.PredictorCheck
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * X2 of docs/moe.md on the phone: the app's worker builds MiniCPM5's expert
 * pack (the real 8.2 GB), byte for byte the one the engine's own tool wrote;
 * the predictor is imported by content; deleting the model deletes them all.
 *
 * The model is a link to `/data/local/tmp/aether/` (see [MoeDeviceTest]) in a
 * folder the library never scans, with a database in memory, so the phone's
 * own library is not touched.
 */
@RunWith(AndroidJUnit4::class)
class ExpertFilesDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val shared = File("/data/local/tmp/aether")
    private val source = File(shared, "MiniCPM5-15B-A2.5B-Q4_K_M.gguf")
    private val enginePack = File(shared, "MiniCPM5-15B-A2.5B-Q4_K_M.experts")
    private val predictor = File(shared, "MiniCPM5-15B-A2_5B-expert_prefetch_predictor.safetensors")

    private fun report(line: String) = DuplexTestFiles.report("ExpertFiles: $line")

    @Test
    fun theAppBuildsThePackTakesThePredictorAndDeletesAllOfIt() = runBlocking {
        assumeTrue("$source, $enginePack or $predictor missing", source.canRead() && enginePack.canRead() && predictor.canRead())
        val dir = File(context.filesDir, "moe-test").apply { deleteRecursively(); mkdirs() }
        assumeTrue("needs 10 GB free", dir.usableSpace > 10_000_000_000)
        val model = File(dir, "mini.gguf")
        Os.symlink(source.path, model.path)
        val paths = ExpertPaths(model)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val activity = ActivityScenario.launch(MainActivity::class.java)
        activity.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        try {
            val experts = ExpertRepository(context, db.models())
            val models = ModelRepository(context, db.models(), EngineHost(context.filesDir), experts)
            val row = ModelEntity(
                id = "t", name = "Mini", family = "MiniCPM5", architecture = "minicpm5_moe", fileType = "Q4_K_M",
                path = model.path, sizeBytes = model.length(), sha256 = null, source = "local",
                contextLength = 4096, backends = 1, addedAt = 0, lastUsedAt = null,
            )
            db.models().upsert(row)
            assertEquals(PackState.Missing(), experts.states.first()["t"]!!.pack)

            var started = SystemClock.elapsedRealtime()
            var seen = 0L
            experts.build(model, row.name)
            withTimeout(300_000) {
                experts.states.onEach { (it["t"]?.pack as? PackState.Building)?.let { b -> seen = maxOf(seen, b.done) } }
                    .first { it["t"]?.pack == PackState.Ready }
            }
            report("pack built by the worker in ${SystemClock.elapsedRealtime() - started} ms, last progress seen ${seen / 1_000_000} MB")
            assertTrue("no progress was shown", seen > 0)
            assertEquals(enginePack.length(), paths.pack.length())
            assertFalse(paths.packPartial.exists())
            assertSameBytes(enginePack, paths.pack)
            report("the pack is byte for byte the engine's (${paths.pack.length()} bytes)")

            val imported = models.import(Uri.fromFile(predictor))
            assertEquals(Imported.Predictor(listOf("Mini"), tested = true), imported)
            assertEquals(PredictorCheck.Tested, experts.states.first()["t"]!!.predictor)

            models.delete(row)
            assertEquals("left behind", emptyList<String>(), dir.list()!!.toList())
            assertTrue("the link's target must stay", source.length() > 9_000_000_000)

            // Deleted while the engine writes: nothing may be left once it ends.
            Os.symlink(source.path, model.path)
            db.models().upsert(row)
            experts.build(model, row.name)
            withTimeout(60_000) { experts.states.first { ((it["t"]?.pack as? PackState.Building)?.done ?: 0) > 0 } }
            models.delete(row)
            started = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - started < 45_000) Thread.sleep(500)
            assertEquals("left behind by a build in progress", emptyList<String>(), dir.list()!!.toList())
            report("deleted during a build: nothing left behind")
        } finally {
            activity.close()
            db.close()
            dir.deleteRecursively()
        }
    }

    /** What the window in FileSource saves: the guard in EngineHost parses a header at every load. */
    @Test
    fun readingAHeaderIsQuick() {
        assumeTrue("$source missing", source.canRead())
        fun ms(block: () -> Unit): Long {
            val t = SystemClock.elapsedRealtime()
            block()
            return SystemClock.elapsedRealtime() - t
        }
        GgufReader.parse(source)
        val windowed = ms { GgufReader.parse(source) }
        val direct = ms {
            RandomAccessFile(source, "r").use { raf ->
                val plain = object : GgufSource {
                    override val size = raf.length()
                    override fun read(offset: Long, length: Int) = ByteArray(length).also { raf.seek(offset); raf.readFully(it) }
                }
                GgufReader(plain).read()
            }
        }
        report("MiniCPM5's header: $windowed ms through the window, $direct ms read by read")
        assertTrue("$windowed ms", windowed < 1000)
    }

    private fun assertSameBytes(want: File, got: File) {
        val a = ByteArray(8 shl 20)
        val b = ByteArray(8 shl 20)
        DataInputStream(want.inputStream()).use { x ->
            DataInputStream(got.inputStream()).use { y ->
                var left = want.length()
                while (left > 0) {
                    val n = minOf(left, a.size.toLong()).toInt()
                    x.readFully(a, 0, n)
                    y.readFully(b, 0, n)
                    if (!a.contentEquals(b)) assertArrayEquals(a, b)
                    left -= n
                }
            }
        }
    }
}
