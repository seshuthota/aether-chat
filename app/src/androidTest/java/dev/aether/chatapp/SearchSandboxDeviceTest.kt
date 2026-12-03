package dev.aether.chatapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.agent.IsolatedScriptRunner
import dev.aether.chatapp.core.agent.SearxSearch
import dev.aether.chatapp.core.agent.WebSearch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The checks that need a phone: the sandbox process, Stop and the real key. */
@RunWith(AndroidJUnit4::class)
class SearchSandboxDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theSandboxRunsCodeAndReadsAttachedText() = runBlocking {
        val result = IsolatedScriptRunner(context).run(
            "log(files['a.txt']); return 2 + 2",
            mapOf("a.txt" to "from-file"),
        )
        assertEquals("from-file\n4", result)
    }

    @Test
    fun cancellingASearchEndsTheRequestRightAway() = runBlocking {
        val release = CountDownLatch(1)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                release.await(10, TimeUnit.SECONDS)
                return MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"results":[{"title":"Late","url":"https://example.com","content":"A page."}]}""")
            }
        }
        server.start()
        try {
            val search = WebSearch(
                OkHttpClient(),
                { "tvly-test" },
                SearxSearch(OkHttpClient()),
                server.url("/search").toString(),
            )
            val job = launch(Dispatchers.IO) { search.search("example") }
            val deadline = System.currentTimeMillis() + 3_000
            while (server.requestCount == 0 && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(10)
            }
            assertEquals(1, server.requestCount)
            val started = System.currentTimeMillis()
            search.cancel()
            withTimeout(2_000) { job.join() }
            assertTrue("cancel took ${System.currentTimeMillis() - started} ms", System.currentTimeMillis() - started < 1_000)
        } finally {
            release.countDown()
            server.shutdown()
        }
    }

    @Test
    fun aKeyFromLocalPropertiesAnswersThroughTavily() = runBlocking {
        assumeTrue("no tavily.apiKey in local.properties", BuildConfig.TAVILY_API_KEY.isNotBlank())
        val search = WebSearch(
            OkHttpClient(),
            fallback = SearxSearch(OkHttpClient(), instances = emptyList()),
        )
        val result = search.search("OpenAI official site")
        assertFalse(result, result.startsWith("Web search failed"))
        assertFalse(result, result.startsWith("Tavily"))
        assertTrue(result, result.contains("https://"))
    }
}
