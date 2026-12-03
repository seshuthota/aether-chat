package dev.aether.chatapp.core.agent

import dev.aether.chatapp.core.chat.ChatMessage
import dev.aether.chatapp.core.chat.ChatRole
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeToolsTest {
    private fun names(tools: String?): List<String> =
        Json.parseToJsonElement(tools!!).jsonArray.map {
            it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
        }

    @Test
    fun toolsFollowWhatIsSwitchedOn() {
        assertNull(toolsJson(agent = false, webSearch = false, hasFiles = false))
        assertEquals(listOf(TOOL_WEB_SEARCH), names(toolsJson(agent = false, webSearch = true, hasFiles = false)))
        assertEquals(listOf(TOOL_READ_FILE), names(toolsJson(agent = false, webSearch = false, hasFiles = true)))
        assertEquals(
            listOf(TOOL_WEB_SEARCH, TOOL_READ_FILE, TOOL_LIST_FILES, TOOL_WRITE_FILE, TOOL_EDIT_FILE, TOOL_RUN_CODE),
            names(toolsJson(agent = true, webSearch = false, hasFiles = false)),
        )
    }

    @Test
    fun aStoredCallReadsBackAsTheSameCall() {
        val calls = listOf(
            ToolCall(TOOL_WEB_SEARCH, query = "weather in Paris"),
            ToolCall(TOOL_READ_FILE, name = "notes.txt"),
            ToolCall(TOOL_LIST_FILES),
            ToolCall(TOOL_WRITE_FILE, name = "a.md", content = "line one\nTOOL web_search not a call"),
            ToolCall(TOOL_EDIT_FILE, name = "a.md", find = "one", replace = "two"),
            ToolCall(TOOL_RUN_CODE, code = "return 1 + 1"),
        )
        for (call in calls) assertEquals(call, parseToolCall(storedCall(call)))
    }

    @Test
    fun replyCallsAreRead() {
        val reply = """{"role": "assistant", "content": "", "tool_calls": [
            {"id": "call_0", "type": "function", "function": {"name": "web_search", "arguments": "{\"query\": \"Paris\"}"}},
            {"id": "call_1", "type": "function", "function": {"name": "read_file", "arguments": {"name": "a.txt"}}},
            {"id": "call_2", "type": "function", "function": {"name": "get_weather", "arguments": "{}"}},
            {"id": "call_3", "type": "function", "function": {"name": "web_search", "arguments": "not json"}}
        ]}"""
        val read = callsFromReply(reply)
        assertEquals(listOf(ToolCall(TOOL_WEB_SEARCH, query = "Paris"), ToolCall(TOOL_READ_FILE, name = "a.txt")), read.calls)
        assertEquals(2, read.unreadable)
        assertTrue(callsFromReply("""{"role": "assistant", "content": "hi"}""").calls.isEmpty())
        assertTrue(callsFromReply("garbage").calls.isEmpty())
    }

    @Test
    fun callsAndResultsBecomeToolMessages() {
        val search = ToolCall(TOOL_WEB_SEARCH, query = "Paris")
        val messages = listOf(
            ChatMessage(ChatRole.SYSTEM, "Be brief."),
            ChatMessage(ChatRole.USER, "Weather?"),
            ChatMessage(ChatRole.ASSISTANT, storedCall(search)),
            ChatMessage(ChatRole.USER, toolResultMessage(search, "Sunny\n21 C")),
            // An old chat's TOOL line counts too.
            ChatMessage(ChatRole.ASSISTANT, "TOOL web_search Lyon"),
            ChatMessage(ChatRole.USER, toolResultMessage(ToolCall(TOOL_WEB_SEARCH, query = "Lyon"), "Rain")),
            ChatMessage(ChatRole.ASSISTANT, "Sunny in Paris, rain in Lyon."),
        )
        val out = Json.parseToJsonElement(messagesJson(messages)).jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user", "assistant", "tool", "assistant", "tool", "assistant"), out.map { it.role() })

        val call = (out[2]["tool_calls"] as JsonArray).single().jsonObject
        assertEquals("call_0", call["id"]!!.jsonPrimitive.content)
        val function = call["function"]!!.jsonObject
        assertEquals("web_search", function["name"]!!.jsonPrimitive.content)
        assertEquals("""{"query":"Paris"}""", function["arguments"]!!.jsonPrimitive.content)
        assertEquals("call_0", out[3]["tool_call_id"]!!.jsonPrimitive.content)
        assertEquals("Sunny\n21 C", out[3]["content"]!!.jsonPrimitive.content)
        assertEquals("call_1", out[5]["tool_call_id"]!!.jsonPrimitive.content)
        assertEquals("Sunny in Paris, rain in Lyon.", out[6]["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun aResultWhoseCallWasDroppedStaysText() {
        val result = toolResultMessage(ToolCall(TOOL_WEB_SEARCH, query = "x"), "found")
        val out = Json.parseToJsonElement(
            messagesJson(listOf(ChatMessage(ChatRole.USER, result), ChatMessage(ChatRole.USER, "And?"))),
        ).jsonArray.map { it.jsonObject }
        assertEquals(listOf("user", "user"), out.map { it.role() })
        assertEquals(result, out[0]["content"]!!.jsonPrimitive.content)
    }

    private fun JsonObject.role() = this["role"]!!.jsonPrimitive.content
}
