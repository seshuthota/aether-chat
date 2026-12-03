package dev.aether.chatapp.core.agent

import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.UiMessage
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTest {
    @Test
    fun aReplyIsAToolCallOnlyWhenItEndsWithTheObjectOrToolLine() {
        val call = parseToolCall("""{"tool":"web_search","query":"snapdragon phones"}""")
        assertEquals(ToolCall(TOOL_WEB_SEARCH, "snapdragon phones", null), call)
        assertEquals(
            ToolCall(TOOL_READ_FILE, null, "notes.txt"),
            parseToolCall("```json\n{\"tool\":\"read_file\",\"name\":\"notes.txt\"}\n```"),
        )
        assertNull(parseToolCall("Sure. {\"tool\":\"web_search\",\"query\":\"x\"}"))
        assertEquals("x", parseToolCall("I'll look it up.\nTOOL web_search x")?.query)
        assertEquals(
            "x",
            parseToolCall("""{"name":"web_search","arguments":{"query":"x"}}""")?.query,
        )
        assertNull(parseToolCall("""{"tool":"delete_file","name":"x"}"""))
        assertNull(parseToolCall("""{"tool":"web_search"}"""))
        assertNull(parseToolCall("""{"tool":"read_file","name":"../secret"}"""))
        assertEquals(
            "print(1)",
            parseToolCall("""{"tool":"run_code","code":"print(1)"}""")?.code,
        )
    }

    @Test
    fun aMentionedToolLineOrAnObjectInsideAnAnswerStaysAnAnswer() {
        assertNull(parseToolCall("TOOL read_file is the command to open a file.\nThen answer."))
        assertNull(parseToolCall("TOOL web_search x\nThat is how you search."))
        assertNull(parseToolCall("You can reply with TOOL read_file."))
        assertNull(parseToolCall("I found this: {\"tool\":\"web_search\",\"query\":\"x\"}"))
        assertEquals(
            "x",
            parseToolCall("Here is the call:\n{\"tool\":\"web_search\",\"query\":\"x\"}")?.query,
        )
        assertEquals(
            "x",
            parseToolCall("Here is the call:\n```json\n{\"tool\":\"web_search\",\"query\":\"x\"}\n```")?.query,
        )
    }

    @Test
    fun aDraftIsHiddenOnlyForAnOpeningBraceOrAKnownTool() {
        assertTrue(looksLikeToolDraft("{\"tool\":\"web_search\""))
        assertTrue(looksLikeToolDraft("TOOL web_search"))
        assertTrue(looksLikeToolDraft("  TOOL read_file notes.txt"))
        assertFalse(looksLikeToolDraft("Tools are useful."))
        assertFalse(looksLikeToolDraft("TOOL is a keyword."))
        assertFalse(looksLikeToolDraft("TOOL delete_file x"))
    }

    @Test
    fun instructionsAppearOnlyForToolsThatAreOn() {
        assertNull(toolInstructions(agent = false, webSearch = false, fileNames = emptyList()))
        val search = toolInstructions(agent = false, webSearch = true, fileNames = emptyList())!!
        assertTrue(search.contains("TOOL web_search"))
        assertTrue(!search.contains("read_file"))
        assertTrue(!search.contains("run_code"))
        assertTrue(!search.contains("saved"))
        assertTrue(search.contains("built with a key"))
        val files = toolInstructions(agent = false, webSearch = false, fileNames = listOf("a.txt"))!!
        assertTrue(files.contains("a.txt"))
        assertTrue(!files.contains("web_search"))
        assertTrue(!files.contains("write_file"))
        val agent = toolInstructions(agent = true, webSearch = false, fileNames = emptyList())!!
        assertTrue(agent.contains("write_file"))
        assertTrue(agent.contains("edit_file"))
        assertTrue(agent.contains("run_code"))
        assertTrue(agent.contains("web_search"))
        assertTrue(agent.contains("off the phone"))
    }

    @Test
    fun fileTextKeepsLeadingSpacesAndOnlyTheSeparatorIsTrimmed() {
        val write = parseToolCall("TOOL write_file notes.txt\n    indented\nsecond")!!
        assertEquals("    indented\nsecond", write.content)
        val edit = parseToolCall("TOOL edit_file notes.txt\nFIND     indented\nREPLACE     changed")!!
        assertEquals("    indented", edit.find)
        assertEquals("    changed", edit.replace)
    }

    @Test
    fun searxHtmlAndTheInstanceFeedBecomeHits() {
        val html = """
            <article class="result result-default">
              <h3><a href="https://rust-lang.org/">Rust Programming Language</a></h3>
              <p class="content">A <b>language</b> for reliable software.</p>
            </article>
            <article class="result">
              <h3><a href="https://example.com/guide">The book</a></h3>
              <p class="content">Second snippet</p>
            </article>
        """.trimIndent()
        val hits = parseSearxHtml(html)
        assertEquals(2, hits.size)
        assertEquals("Rust Programming Language", hits[0].title)
        assertEquals("https://rust-lang.org/", hits[0].url)
        assertEquals("A language for reliable software.", hits[0].snippet)
        val picked = selectSearxInstances(
            """{"instances":{
                "http://insecure.example/":{"error":null},
                "https://down.example/":{"error":"timeout"},
                "https://slow.example/":{"timing":{"search":{"all":{"median":3}}}},
                "https://fast.example/":{"error":null,"timing":{"search":{"all":{"median":0.4}}}}
            }}""",
        )
        assertEquals(listOf("https://fast.example", "https://slow.example"), picked)
    }

    @Test
    fun searchUsesTheNextInstanceWhenTheFirstRefusesJson() = runBlocking {
        val blocked = MockWebServer()
        val open = MockWebServer()
        blocked.enqueue(MockResponse().setResponseCode(403).setBody("json off"))
        blocked.enqueue(MockResponse().setResponseCode(429).setBody("Too Many Requests"))
        open.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"results":[{"title":"Example","url":"https://example.com","content":"A page."}]}"""),
        )
        blocked.start()
        open.start()
        try {
            val search = SearxSearch(
                OkHttpClient(),
                instances = listOf(blocked.url("/").toString(), open.url("/").toString()),
            )
            assertEquals("Example\nhttps://example.com\nA page.", search.search("example"))
        } finally {
            blocked.shutdown()
            open.shutdown()
        }
    }

    @Test
    fun tavilyIsPrimaryAndNeverFallsBackToPublicSearch() = runBlocking {
        val hits = parseTavilyJson(
            """{"results":[{"title":"Example","url":"https://example.com","content":"A page."}]}""",
        )
        assertEquals("Example", hits?.single()?.title)
        val tavily = MockWebServer()
        val searx = MockWebServer()
        tavily.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"results":[{"title":"From Tavily","url":"https://example.com","content":"A page."}]}"""),
        )
        tavily.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail":{"error":"Unauthorized"}}"""))
        tavily.enqueue(MockResponse().setResponseCode(503).setBody("down"))
        tavily.start()
        searx.start()
        try {
            val keyed = WebSearch(OkHttpClient(), { "tvly-test" }, SearxSearch(OkHttpClient(), listOf(searx.url("/").toString())), tavily.url("/search").toString())
            assertEquals("From Tavily\nhttps://example.com\nA page.", keyed.search("example"))
            assertEquals(0, searx.requestCount)
            assertEquals("Tavily rejected the API key.", keyed.search("example"))
            assertEquals(0, searx.requestCount)
            assertEquals("Tavily refused the search (503). Try again later.", keyed.search("example"))
            assertEquals(0, searx.requestCount)
            val open = WebSearch(OkHttpClient(), { null }, SearxSearch(OkHttpClient(), listOf(searx.url("/").toString())), tavily.url("/search").toString())
            searx.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"results":[{"title":"No key","url":"https://searx.example","content":"Public."}]}"""),
            )
            assertEquals("No key\nhttps://searx.example\nPublic.", open.search("example"))
            assertEquals(3, tavily.requestCount)
        } finally {
            tavily.shutdown()
            searx.shutdown()
        }
    }

    @Test
    fun cancellingATurnAbortsTheSearchRequest() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"results":[{"title":"Late","url":"https://example.com","content":"A page."}]}""")
                .setBodyDelay(5, TimeUnit.SECONDS),
        )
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
            while (server.requestCount == 0 && System.currentTimeMillis() < deadline) delay(10)
            assertEquals(1, server.requestCount)
            val started = System.currentTimeMillis()
            job.cancelAndJoin()
            assertTrue("cancel took ${System.currentTimeMillis() - started} ms", System.currentTimeMillis() - started < 1_000)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun aFailedInstanceFeedIsNotRetriedForTenMinutes() = runBlocking {
        val feed = MockWebServer()
        val instance = MockWebServer()
        repeat(2) { feed.enqueue(MockResponse().setResponseCode(503).setBody("down")) }
        repeat(3) {
            instance.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"results":[{"title":"A","url":"https://example.com","content":"B"}]}"""),
            )
        }
        feed.start()
        instance.start()
        var now = 1_000L
        try {
            val search = SearxSearch(
                OkHttpClient(),
                instances = listOf(instance.url("/").toString()),
                directoryUrl = feed.url("/instances.json").toString(),
                clock = { now },
            )
            runCatching { search.search("x") }
            assertEquals(1, feed.requestCount)
            assertEquals(1, instance.requestCount)
            runCatching { search.search("x") }
            assertEquals(1, feed.requestCount) // remembered as failed
            assertEquals(2, instance.requestCount)
            now += 10 * 60_000L
            runCatching { search.search("x") }
            assertEquals(2, feed.requestCount) // tried again after ten minutes
            assertEquals(3, instance.requestCount)
        } finally {
            feed.shutdown()
            instance.shutdown()
        }
    }

    @Test
    fun searchStaysOffUntilTheUserAllowsIt() = runBlocking {
        val tools = tools(webSearch = false, search = { "pages" })
        assertEquals(
            "Web search is off. The user can turn it on from the message box.",
            (tools.step(ToolCall(TOOL_WEB_SEARCH, query = "news")) as ToolStep.Done).text,
        )
        val on = tools(webSearch = true, search = { "1. A page" })
        assertEquals("1. A page", (on.step(ToolCall(TOOL_WEB_SEARCH, query = "news")) as ToolStep.Done).text)
        val agent = tools(agent = true, webSearch = false, search = { "from the agent" })
        assertEquals("from the agent", (agent.step(ToolCall(TOOL_WEB_SEARCH, query = "news")) as ToolStep.Done).text)
    }

    @Test
    fun readFileOnlyOpensAnAttachedName() = runBlocking {
        val tools = tools(openFile = { name ->
            if (name == "notes.txt") FileResult.Text("hello") else FileResult.Missing("No attached file named \"$name\".")
        })
        assertEquals("hello", (tools.step(ToolCall(TOOL_READ_FILE, name = "notes.txt")) as ToolStep.Done).text)
        assertTrue((tools.step(ToolCall(TOOL_READ_FILE, name = "../secret")) as ToolStep.Done).text.contains("No attached file"))
    }

    @Test
    fun aWriteWaitsForTheUserAndAnEditMustMatchOnce() = runBlocking {
        val off = tools(agent = false)
        assertTrue((off.step(ToolCall(TOOL_WRITE_FILE, name = "a.txt", content = "hi")) as ToolStep.Done).text.contains("agent is off"))
        val files = mutableMapOf("notes.txt" to "alpha beta alpha")
        val on = tools(agent = true, openFile = { name ->
            files[name]?.let { FileResult.Text(it) } ?: FileResult.Missing("No attached file named \"$name\".")
        })
        val created = on.step(ToolCall(TOOL_WRITE_FILE, name = "new.txt", content = "hello")) as ToolStep.NeedsConfirm
        assertNull(created.change.before)
        assertEquals("hello", created.change.after)
        val ambiguous = on.step(ToolCall(TOOL_EDIT_FILE, name = "notes.txt", find = "alpha", replace = "x")) as ToolStep.Done
        assertTrue(ambiguous.text.contains("2 times"))
        val edit = on.step(ToolCall(TOOL_EDIT_FILE, name = "notes.txt", find = "beta", replace = "gamma")) as ToolStep.NeedsConfirm
        assertEquals("alpha gamma alpha", edit.change.after)
        assertTrue(unifiedDiff("alpha beta alpha", "alpha gamma alpha").contains("-alpha beta alpha"))
    }

    @Test
    fun codeRunsWithoutJavaAndStopsALoop() {
        assertEquals("4", ScriptSandbox.run("return 2 + 2", emptyMap()))
        assertEquals("hi\n1", ScriptSandbox.run("log('hi'); return 1", emptyMap()))
        assertEquals("from-file", ScriptSandbox.run("return files['a.txt']", mapOf("a.txt" to "from-file")))
        val java = ScriptSandbox.run("return Java.type('java.lang.Runtime')", emptyMap())
        assertTrue(java, java.startsWith("Script failed"))
        val loop = ScriptSandbox.run("while (true) {}", emptyMap())
        assertTrue(loop, loop.contains("too long"))
        val large = trimSandboxFiles(mapOf("a.txt" to "a".repeat(40_000), "b.txt" to "b".repeat(40_000)))
        assertEquals(MAX_SANDBOX_FILE_CHARS, large.values.sumOf { it.length })
        assertEquals("a".repeat(40_000), large["a.txt"])
        assertEquals("b".repeat(8_000), large["b.txt"])
    }

    @Test
    fun attachedTextIsCappedAndBinaryIsRefused() {
        val dir = File.createTempFile("agent", "").apply { delete(); mkdirs() }
        try {
            val text = File(dir, "a.txt").apply { writeText("abcdef") }
            assertEquals("abc", readAttachedText(text, maxChars = 3).removeSuffix("\n…(truncated)").take(3))
            assertTrue(readAttachedText(text, maxChars = 3).contains("truncated"))
            val binary = File(dir, "b.bin").apply { writeBytes(byteArrayOf(1, 0, 2)) }
            assertEquals("This file is not text, so it was not read.", readAttachedText(binary))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun theStoreRemembersAFileOnlyForItsMessage() {
        val root = File.createTempFile("agent-root", "").apply { delete(); mkdirs() }
        val first = File(root, "picked.txt").apply { writeText("hello from a file") }
        val second = File(root, "second.txt").apply { writeText("second body") }
        try {
            val store = AttachmentStore(File(root, "saved"))
            val pending = PendingFile("notes.txt", first.path)
            store.import(7, 3, pending)
            val found = store.find(7, "notes.txt")
            assertEquals("hello from a file", found?.readText())
            assertNull(store.find(7, "other.txt"))
            assertNull(store.find(8, "notes.txt"))
            store.removeMessage(7, 3)
            assertNull(store.find(7, "notes.txt"))
            store.putText(7, 3, "out.txt", "written")
            assertEquals("written", store.find(7, "out.txt")?.readText())
            store.putText(7, 9, "out.txt", "replaced")
            assertEquals("replaced", store.find(7, "out.txt")?.readText())
            // Two names that clean up to the same safe text must not collide.
            store.import(7, 4, PendingFile("a:b.txt", File(root, "one.txt").apply { writeText("one") }.path))
            store.import(7, 4, PendingFile("a?b.txt", File(root, "two.txt").apply { writeText("two") }.path))
            assertEquals("one", store.find(7, "a:b.txt")?.readText())
            assertEquals("two", store.find(7, "a?b.txt")?.readText())
            store.putText(7, 4, "a:b.txt", "second")
            assertEquals("second", store.find(7, "a:b.txt")?.readText())
        } finally {
            root.deleteRecursively()
            second.delete()
            first.delete()
        }
    }

    @Test
    fun toolStepsSinceTheLastRealUserMessageSurviveRegenerate() {
        val messages = listOf(
            UiMessage(1, ChatRole.USER, "hello"),
            UiMessage(2, ChatRole.ASSISTANT, "TOOL read_file notes.txt"),
            UiMessage(3, ChatRole.USER, toolResultMessage(ToolCall(TOOL_READ_FILE, name = "notes.txt"), "text")),
            UiMessage(4, ChatRole.ASSISTANT, "TOOL web_search notes"),
            UiMessage(5, ChatRole.USER, toolResultMessage(ToolCall(TOOL_WEB_SEARCH, query = "notes"), "hits")),
            UiMessage(6, ChatRole.ASSISTANT, "answer"),
        )
        assertEquals(2, toolStepsUsed(messages))
        // Regenerating the answer leaves the two tool results in place.
        assertEquals(2, toolStepsUsed(messages.dropLast(1)))
        // A new user message starts a fresh turn.
        assertEquals(0, toolStepsUsed(messages + UiMessage(7, ChatRole.USER, "again")))
    }

    @Test
    fun aToolLineInsideAFileOrScriptIsTextNotASecondCall() {
        val write = parseToolCall("TOOL write_file notes.md\n# Usage\nTOOL web_search secret notes")
        assertEquals(TOOL_WRITE_FILE, write?.tool)
        assertEquals("# Usage\nTOOL web_search secret notes", write?.content)
        val code = parseToolCall("TOOL run_code\nlog('TOOL web_search x')\nTOOL web_search y")
        assertEquals(TOOL_RUN_CODE, code?.tool)
        // Without a payload tool, the last TOOL line still decides.
        assertEquals("y", parseToolCall("Use TOOL web_search x like this.\nTOOL web_search y")?.query)
    }

    @Test
    fun fileTextFromAnEarlierTurnStillGuardsASearch() {
        val read = listOf(
            UiMessage(1, ChatRole.USER, "hello"),
            UiMessage(2, ChatRole.ASSISTANT, "TOOL read_file notes.txt"),
            UiMessage(3, ChatRole.USER, toolResultMessage(ToolCall(TOOL_READ_FILE, name = "notes.txt"), "secret")),
            UiMessage(4, ChatRole.ASSISTANT, "answer"),
            UiMessage(5, ChatRole.USER, "now search for it"),
        )
        assertTrue(fileTextInContext(read))
        val ran = listOf(UiMessage(1, ChatRole.USER, toolResultMessage(ToolCall(TOOL_RUN_CODE, code = "1"), "out")))
        assertTrue(fileTextInContext(ran))
        // Search results and listings carry no file text.
        val searched = listOf(
            UiMessage(1, ChatRole.USER, "hello"),
            UiMessage(2, ChatRole.USER, toolResultMessage(ToolCall(TOOL_WEB_SEARCH, query = "x"), "hits")),
            UiMessage(3, ChatRole.USER, toolResultMessage(ToolCall(TOOL_LIST_FILES), "notes.txt")),
        )
        assertFalse(fileTextInContext(searched))
    }

    @Test
    fun stopEndsAPublicSearchInsteadOfTryingTheNextInstance() = runBlocking {
        val slow = List(3) {
            MockWebServer().apply {
                repeat(2) {
                    enqueue(MockResponse().setBody("""{"results":[]}""").setBodyDelay(5, TimeUnit.SECONDS))
                }
                start()
            }
        }
        try {
            val search = WebSearch(
                OkHttpClient(),
                { null },
                SearxSearch(OkHttpClient(), slow.map { it.url("/").toString() }),
            )
            var answer: String? = null
            val job = launch(Dispatchers.IO) { answer = search.search("example") }
            val deadline = System.currentTimeMillis() + 3_000
            while (slow[0].requestCount == 0 && System.currentTimeMillis() < deadline) delay(10)
            assertEquals(1, slow[0].requestCount)
            val started = System.currentTimeMillis()
            search.cancel()
            job.join()
            assertTrue("stop took ${System.currentTimeMillis() - started} ms", System.currentTimeMillis() - started < 1_000)
            assertEquals("Web search was stopped.", answer)
            assertEquals(0, slow[1].requestCount + slow[2].requestCount)
        } finally {
            slow.forEach { it.shutdown() }
        }
    }

    @Test
    fun aStopDoesNotCarryOverToTheNextSearch() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"results":[{"title":"Hit","url":"https://example.com","content":"c"}]}"""))
        server.start()
        try {
            val search = WebSearch(OkHttpClient(), { null }, SearxSearch(OkHttpClient(), listOf(server.url("/").toString())))
            search.cancel()
            assertTrue(search.search("example").startsWith("Hit"))
        } finally {
            server.shutdown()
        }
    }
}

private fun tools(
    agent: Boolean = false,
    webSearch: Boolean = false,
    search: suspend (String) -> String = { "" },
    openFile: (String) -> FileResult = { FileResult.Missing("no") },
    runCode: suspend (String, Map<String, String>) -> String = { _, _ -> "" },
) = AgentTools(
    agent = agent,
    webSearch = webSearch,
    search = search,
    openFile = openFile,
    listFiles = { emptyList() },
    runCode = runCode,
    fileText = { emptyMap() },
)
