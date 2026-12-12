package dev.aether.chatapp.core.models.download

import dev.aether.chatapp.core.data.DownloadDao
import dev.aether.chatapp.core.data.DownloadEntity
import dev.aether.chatapp.core.data.DownloadState
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadRunTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val dao = FakeDao()
    private val recorded = mutableListOf<File>()

    private val payload = ByteArray(128 * 1024) { (it % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(payload)
        .joinToString("") { String.format(Locale.US, "%02x", it) }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun run(): DownloadRun = DownloadRun(
        dao = dao,
        downloader = Downloader(OkHttpClient.Builder().readTimeout(2, TimeUnit.SECONDS).build()),
        token = { null },
        recordDownloaded = { target, _ -> recorded += target },
    )

    private fun row(sha256: String? = sha) = DownloadEntity(
        id = "d1",
        repo = "a/b",
        revision = "main",
        file = "model.gguf",
        url = server.url("/model.gguf").toString(),
        sizeBytes = payload.size.toLong(),
        sha256 = sha256,
        bytesDone = 0,
        state = DownloadState.QUEUED,
        error = null,
        targetPath = File(temp.root, "model.gguf").path,
        createdAt = 0,
    )

    @Test
    fun aCompleteRunRecordsTheModel() = runBlocking {
        dao.rows["d1"] = row()
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        var started = false

        val result = run().run("d1", 0, { false }, { false }, onStart = { started = true })

        assertEquals(RunResult.SUCCESS, result)
        assertTrue(started)
        assertEquals(DownloadState.COMPLETE, dao.rows.getValue("d1").state)
        assertEquals(payload.size.toLong(), dao.rows.getValue("d1").bytesDone)
        assertEquals(listOf(File(temp.root, "model.gguf")), recorded)
    }

    @Test
    fun aMissingOrFinishedRowIsNothingToDo() = runBlocking {
        assertEquals(RunResult.SUCCESS, run().run("gone", 0, { false }, { false }))
        dao.rows["d1"] = row().copy(state = DownloadState.COMPLETE)
        assertEquals(RunResult.SUCCESS, run().run("d1", 0, { false }, { false }))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aDroppedConnectionGoesBackToTheQueueForARetry() = runBlocking {
        dao.rows["d1"] = row()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

        val result = run().run("d1", 0, { false }, { false })

        assertEquals(RunResult.RETRY, result)
        assertEquals(DownloadState.QUEUED, dao.rows.getValue("d1").state)
        assertTrue(recorded.isEmpty())
    }

    @Test
    fun aBadHashFailsWithTheMessage() = runBlocking {
        dao.rows["d1"] = row(sha256 = "00".repeat(32))
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))

        val result = run().run("d1", 0, { false }, { false })

        assertEquals(RunResult.FAILURE, result)
        val saved = dao.rows.getValue("d1")
        assertEquals(DownloadState.FAILED, saved.state)
        assertTrue(saved.error!!.startsWith("The SHA-256 does not match"))
    }

    @Test
    fun aPauseKeepsThePausedStateAndTheBytes() = runBlocking {
        dao.rows["d1"] = row()
        server.enqueue(MockResponse().setBody(Buffer().write(payload)).throttleBody(16 * 1024, 50, TimeUnit.MILLISECONDS))
        var reads = 0

        val result = run().run(
            "d1",
            0,
            isStopped = { ++reads > 2 },
            stoppedByApp = { true },
            onStart = { dao.rows["d1"] = dao.rows.getValue("d1").copy(state = DownloadState.PAUSED) },
        )

        assertEquals(RunResult.FAILURE, result)
        val saved = dao.rows.getValue("d1")
        assertEquals(DownloadState.PAUSED, saved.state)
        assertNull(saved.error)
        assertEquals(File(temp.root, "model.gguf.part").length(), saved.bytesDone)
        assertTrue(saved.bytesDone > 0)
    }

    private class FakeDao : DownloadDao {
        val rows = mutableMapOf<String, DownloadEntity>()
        override fun observeAll(): Flow<List<DownloadEntity>> = flowOf(rows.values.toList())
        override suspend fun byTarget(path: String): DownloadEntity? = null
        override suspend fun byId(id: String) = rows[id]
        override suspend fun upsert(download: DownloadEntity) { rows[download.id] = download }
        override suspend fun update(id: String, bytes: Long, state: String, error: String?) {
            rows[id]?.let { rows[id] = it.copy(bytesDone = bytes, state = state, error = error) }
        }
        override suspend fun updateBytes(id: String, bytes: Long) {
            rows[id]?.let { rows[id] = it.copy(bytesDone = bytes) }
        }
        override suspend fun inState(state: String) = rows.values.filter { it.state == state }
        override suspend fun updateBytesWhenIn(id: String, bytes: Long, state: String) {
            rows[id]?.takeIf { it.state == state }?.let { rows[id] = it.copy(bytesDone = bytes) }
        }
        override suspend fun delete(id: String) { rows.remove(id) }
    }
}
