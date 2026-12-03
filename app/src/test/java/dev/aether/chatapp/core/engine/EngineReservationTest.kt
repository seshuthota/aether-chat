package dev.aether.chatapp.core.engine

import dev.aether.chatapp.core.models.LocalModel
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * One model in memory (PLAN.md rule 7): a talk reserves the engine. None of
 * this opens a session, so it runs without the native library.
 */
class EngineReservationTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun model() = LocalModel(File(tmp.root, "qwen.gguf").apply { writeText("x") }, "qwen")

    @Test
    fun aLoadDuringAReservationFailsWithTheMessage() = runBlocking {
        val engine = EngineHost(tmp.root)
        engine.reserve("Talk")
        assertTrue(engine.reserved)
        assertEquals(EngineState.Reserved("Talk"), engine.state.value)

        val result = engine.load(model(), Backend.CPU)
        val e = result.exceptionOrNull()
        assertTrue("$e", e is EngineReservedException)
        assertEquals("Talk is using the engine", e!!.message)
        assertEquals("a refused load leaves the reservation", EngineState.Reserved("Talk"), engine.state.value)
        engine.shutdown()
    }

    @Test
    fun theIdleTimerAndTrimLeaveAReservedEngineAlone() = runBlocking {
        val engine = EngineHost(tmp.root)
        engine.reserve("Talk")
        // The 10-minute idle timer and onTrimMemory both call unload().
        engine.unload()
        assertTrue(engine.reserved)
        assertEquals(EngineState.Reserved("Talk"), engine.state.value)
        assertTrue(engine.load(model(), Backend.GPU).exceptionOrNull() is EngineReservedException)
        engine.shutdown()
    }

    @Test
    fun releaseLetsTextModelsLoadAgain() = runBlocking {
        val engine = EngineHost(tmp.root)
        engine.reserve("Talk")
        engine.release()
        assertFalse(engine.reserved)
        assertEquals(EngineState.Idle, engine.state.value)
        // A second release is harmless.
        engine.release()
        assertEquals(EngineState.Idle, engine.state.value)
        engine.shutdown()
    }

    @Test
    fun reserveStopsAReplyFirst() = runBlocking {
        val engine = EngineHost(tmp.root)
        engine.resetStop()
        engine.reserve("Talk")
        // The stop flag is what makes a running reply's callback return false.
        val flag = EngineHost::class.java.getDeclaredField("stopFlag").apply { isAccessible = true }
        assertTrue((flag.get(engine) as java.util.concurrent.atomic.AtomicBoolean).get())
        engine.shutdown()
    }
}
