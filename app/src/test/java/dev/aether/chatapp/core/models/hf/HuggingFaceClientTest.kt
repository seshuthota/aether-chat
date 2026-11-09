package dev.aether.chatapp.core.models.hf

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HuggingFaceClientTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client(token: String? = null) = HuggingFaceClient(
        OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build(),
        server.url("/"),
        { token },
    )

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/hf/$name")!!.use { it.readBytes().decodeToString() }

    private fun enqueueFixture(name: String) {
        server.enqueue(MockResponse().setBody(fixture(name)))
    }

    @Test
    fun searchParsesTheRealResponse() = runBlocking {
        enqueueFixture("search.json")

        val result = client().search("qwen2.5", limit = 10).models

        assertTrue(result.size >= 5)
        assertTrue(result.all { it.id.isNotBlank() })
        val request = server.takeRequest()
        assertEquals("/api/models", request.requestUrl!!.encodedPath)
        assertEquals("gguf,conversational", request.requestUrl!!.queryParameter("filter"))
        // Relevance leaves the order to the Hub.
        assertNull(request.requestUrl!!.queryParameter("sort"))
        assertEquals("10", request.requestUrl!!.queryParameter("limit"))
    }

    @Test
    fun searchSortsAndSkipsAnEmptyQuery() = runBlocking {
        server.enqueue(MockResponse().setBody("[]"))

        client().search("  ", HfSort.LIKES)

        val url = server.takeRequest().requestUrl!!
        assertNull(url.queryParameter("search"))
        assertEquals("likes", url.queryParameter("sort"))
        assertEquals("-1", url.queryParameter("direction"))
    }

    @Test
    fun searchFollowsTheLinkHeaderOnTheConfiguredHost() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody("""[{"id":"a/one"}]""")
                .setHeader("Link", "<https://huggingface.co/api/models?search=x&cursor=abc>; rel=\"next\""),
        )
        server.enqueue(MockResponse().setBody("""[{"id":"b/two","lastModified":"2026-11-01T00:00:00.000Z"}]"""))

        val first = client().search("x")
        val next = first.next!!
        assertEquals(server.hostName, next.host)
        assertEquals("abc", next.queryParameter("cursor"))

        val second = client().searchPage(next)
        assertEquals(listOf("b/two"), second.models.map { it.id })
        assertEquals("b", second.models.single().author)
        assertEquals("two", second.models.single().name)
        assertNull(second.next)
        server.takeRequest()
        assertEquals("abc", server.takeRequest().requestUrl!!.queryParameter("cursor"))
    }

    @Test
    fun repoInfoAndTreeParse() = runBlocking {
        enqueueFixture("repo.json")
        enqueueFixture("tree.json")

        val repo = client().repoInfo("Qwen/Qwen2.5-0.5B-Instruct-GGUF")
        val files = client().ggufFiles("Qwen/Qwen2.5-0.5B-Instruct-GGUF", repo.sha)

        assertEquals("9217f5db79a29953eb74d5343926648285ec7e67", repo.sha)
        assertTrue(files.any { it.fileName == "qwen2.5-0.5b-instruct-q4_0.gguf" })
        assertTrue(files.any { it.fileName == "qwen2.5-0.5b-instruct-q4_k_m.gguf" })
        assertTrue(files.all { it.path.endsWith(".gguf") })
        val q4 = files.first { it.fileName.endsWith("q4_0.gguf") }
        assertEquals(428_730_208L, q4.sizeBytes)
        assertEquals("7671c0c304e6ce5a7fc577bcb12aba01e2c155cc2efd29b2213c95b18edaf6ed", q4.sha256)
        assertEquals("Q4_0", q4.quantization)
    }

    @Test
    fun aGatedRepoIsAnAuthError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))

        val error = runCatching { client().repoInfo("google/gated") }.exceptionOrNull()

        assertTrue(error is HfAuthException)
        assertTrue(error!!.message!!.contains("token", ignoreCase = true))
    }

    @Test
    fun theTokenGoesToTheConfiguredHostOnly() = runBlocking {
        enqueueFixture("repo.json")

        client("hf_test").repoInfo("Qwen/Qwen2.5-0.5B-Instruct-GGUF")

        assertEquals("Bearer hf_test", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun downloadUrlUsesTheRepoResolvePath() {
        val url = client().downloadUrl(
            "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            "9217f5db79a29953eb74d5343926648285ec7e67",
            "qwen2.5-0.5b-instruct-q4_0.gguf",
        )
        assertEquals(
            "/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/" +
                "qwen2.5-0.5b-instruct-q4_0.gguf",
            url.encodedPath,
        )
    }

    @Test
    fun splitAndAuxiliaryFilesAreFiltered() {
        val entries = listOf(
            HfTreeEntry("file", "model-00001-of-00002.gguf", 10),
            HfTreeEntry("file", "mmproj-model.gguf", 10),
            HfTreeEntry("file", "mtp-model-Q4_0.gguf", 10),
            HfTreeEntry("file", "model-Q4_K_M.gguf", 10),
            HfTreeEntry("file", "README.md", 10),
        )
        assertEquals(listOf("model-Q4_K_M.gguf"), HfFile.fromTree(entries).map { it.fileName })
        assertNull(HfFile.fromTree(entries).singleOrNull()?.sha256)
    }
}
