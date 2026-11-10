package dev.aether.chatapp.core.models.download

import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient

    private val payload = ByteArray(256 * 1024) { (it % 251).toByte() }
    private val sha: String = MessageDigest.getInstance("SHA-256")
        .digest(payload)
        .joinToString("") { String.format(Locale.US, "%02x", it) }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun target() = File(temp.root, "model.gguf")

    @Test
    fun aFreshDownloadChecksTheHashAndRenamesThePart() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))

        val file = Downloader(client).download(
            server.url("/model.gguf").toString(),
            target(),
            sha256 = sha,
            expectedSize = payload.size.toLong(),
        )

        assertArrayEquals(payload, file.readBytes())
        assertFalse(File(file.path + ".part").exists())
    }

    @Test
    fun aPartFileResumesWithARangeRequest() = runBlocking {
        val half = payload.size / 2
        val part = File(target().path + ".part")
        part.writeBytes(payload.copyOfRange(0, half))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes $half-${payload.size - 1}/${payload.size}")
                .setBody(Buffer().write(payload.copyOfRange(half, payload.size))),
        )

        val file = Downloader(client).download(
            server.url("/model.gguf").toString(),
            target(),
            sha256 = sha,
            expectedSize = payload.size.toLong(),
        )

        assertArrayEquals(payload, file.readBytes())
        assertEquals("bytes=$half-", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun aServerThatIgnoresRangeRestartsTheDownload() = runBlocking {
        val half = payload.size / 2
        File(target().path + ".part").writeBytes(ByteArray(half) { 7 })
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))

        val file = Downloader(client).download(
            server.url("/model.gguf").toString(),
            target(),
            sha256 = sha,
            expectedSize = payload.size.toLong(),
        )

        assertArrayEquals(payload, file.readBytes())
    }

    @Test
    fun aHashMismatchDeletesThePart() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        val wrong = "0".repeat(64)

        val error = runCatching {
            Downloader(client).download(
                server.url("/model.gguf").toString(),
                target(),
                sha256 = wrong,
                expectedSize = payload.size.toLong(),
            )
        }.exceptionOrNull()

        assertTrue(error is DownloadException)
        assertFalse(target().exists())
        assertFalse(File(target().path + ".part").exists())
    }

    @Test
    fun aFullDiskFailsBeforeTheRequest() = runBlocking {
        val error = runCatching {
            Downloader(client).download(
                server.url("/model.gguf").toString(),
                target(),
                sha256 = sha,
                expectedSize = 10L * 1024 * 1024,
                freeBytes = { 1024 },
            )
        }.exceptionOrNull()

        assertTrue(error is DownloadException)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun theTokenGoesOnlyToTheConfiguredHost() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        val downloader = Downloader(client, tokenHost = server.url("/").host)

        downloader.download(
            server.url("/model.gguf").toString(),
            target(),
            sha256 = sha,
            token = "hf_secret",
        )

        assertEquals("Bearer hf_secret", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun cancellationLeavesThePartForResume() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        var calls = 0

        val error = runCatching {
            Downloader(client).download(
                server.url("/model.gguf").toString(),
                target(),
                expectedSize = payload.size.toLong(),
                isCancelled = { calls++ > 0 },
            )
        }.exceptionOrNull()

        assertTrue(error is CancellationException)
        val part = File(target().path + ".part")
        assertTrue(part.exists())
        assertTrue(part.length() < payload.size)
        assertFalse(target().exists())
    }

    @Test
    fun cancellingTheCoroutineEndsAReadBlockedOnAStalledServer() = runBlocking {
        // 64 KiB, then nothing for 3 s: the read blocks, as on a socket
        // the system cut off when it stopped the worker.
        server.enqueue(
            MockResponse().setBody(Buffer().write(payload)).throttleBody(64 * 1024, 3, TimeUnit.SECONDS),
        )
        val slow = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
        val part = File(target().path + ".part")

        val job = launch(Dispatchers.IO) {
            Downloader(slow).download(
                server.url("/model.gguf").toString(),
                target(),
                expectedSize = payload.size.toLong(),
            )
        }
        withTimeout(5_000) { while (part.length() == 0L) delay(20) }
        val started = System.nanoTime()
        job.cancelAndJoin()

        // Well before the server's next chunk: the read did not wait for it.
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 1_000)
        assertTrue(part.length() in 1 until payload.size)
        assertFalse(target().exists())
    }

    @Test
    fun aCompletedPartNeedsNoRequest() = runBlocking {
        File(target().path + ".part").writeBytes(payload)

        val file = Downloader(client).download(
            server.url("/model.gguf").toString(),
            target(),
            sha256 = sha,
            expectedSize = payload.size.toLong(),
        )

        assertArrayEquals(payload, file.readBytes())
        assertEquals(0, server.requestCount)
        assertNull(File(file.path + ".part").takeIf { it.exists() })
    }
}
