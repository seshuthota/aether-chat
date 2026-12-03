package dev.aether.chatapp.core.agent

import dev.aether.chatapp.core.chat.ChatMessage
import dev.aether.chatapp.core.chat.ChatRole
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/*
 * Tool calling through the engine's chatJson, for models whose chat template
 * renders tools (Aether.hasTools). The model then calls in the format it was
 * trained on and the engine parses the call, instead of the app asking for a
 * TOOL line and parsing it itself (ToolCall.kt, still used for the others).
 *
 * The chat is stored as before: a call is an assistant message (its JSON,
 * [storedCall]) and its result the next user message ("Tool result for …").
 * [messagesJson] turns those pairs into OpenAI's tool_calls and tool messages
 * on the way to the engine, so a chat can switch between the two kinds of
 * model.
 */

private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }

private fun tool(name: String, description: String, params: Map<String, String>): JsonObject = buildJsonObject {
    put("type", "function")
    putJsonObject("function") {
        put("name", name)
        put("description", description)
        putJsonObject("parameters") {
            put("type", "object")
            putJsonObject("properties") {
                params.forEach { (param, about) ->
                    putJsonObject(param) {
                        put("type", "string")
                        put("description", about)
                    }
                }
            }
            put("required", JsonArray(params.keys.map(::JsonPrimitive)))
        }
    }
}

/**
 * OpenAI's tools array for what is switched on, as [toolInstructions] offers
 * them; null when nothing is.
 */
fun toolsJson(agent: Boolean, webSearch: Boolean, hasFiles: Boolean): String? {
    val tools = buildList {
        if (agent || webSearch) {
            add(
                tool(
                    TOOL_WEB_SEARCH,
                    "Search the web. The query leaves the phone; after a file was read or code ran, " +
                        "the user must allow it. Results are titles, links and short snippets, not whole pages.",
                    mapOf("query" to "What to look up."),
                ),
            )
        }
        if (agent || hasFiles) {
            add(tool(TOOL_READ_FILE, "Read a file the user attached or the agent saved.", mapOf("name" to "The file name.")))
        }
        if (agent) {
            add(tool(TOOL_LIST_FILES, "List the files in this chat.", emptyMap()))
            add(
                tool(
                    TOOL_WRITE_FILE,
                    "Write a whole file. The user sees a diff and accepts or rejects it.",
                    mapOf("name" to "The file name.", "content" to "The full new text of the file."),
                ),
            )
            add(
                tool(
                    TOOL_EDIT_FILE,
                    "Replace one piece of a file. The user sees a diff and accepts or rejects it.",
                    mapOf(
                        "name" to "The file name.",
                        "find" to "Text that appears exactly once in the file.",
                        "replace" to "The new text.",
                    ),
                ),
            )
            add(
                tool(
                    TOOL_RUN_CODE,
                    "Run JavaScript in a sandbox with no network and no access to the phone's files. " +
                        "`files` maps attached file names to their text, log() prints, and `return` gives the result.",
                    mapOf("code" to "The JavaScript to run."),
                ),
            )
        }
    }
    return tools.takeIf { it.isNotEmpty() }?.let { JsonArray(it).toString() }
}

/** The system prompt's line about files, for a chat with [toolsJson]; the tools describe themselves. */
fun nativeToolInstructions(fileNames: List<String>): String? =
    fileNames.takeIf { it.isNotEmpty() }?.let { "Files in this chat: ${it.joinToString(", ")}" }

private fun arguments(call: ToolCall): JsonObject = buildJsonObject {
    when (call.tool) {
        TOOL_WEB_SEARCH -> put("query", call.query.orEmpty())
        TOOL_READ_FILE -> put("name", call.name.orEmpty())
        TOOL_WRITE_FILE -> {
            put("name", call.name.orEmpty())
            put("content", call.content.orEmpty())
        }
        TOOL_EDIT_FILE -> {
            put("name", call.name.orEmpty())
            put("find", call.find.orEmpty())
            put("replace", call.replace.orEmpty())
        }
        TOOL_RUN_CODE -> put("code", call.code.orEmpty())
    }
}

/** How a call is saved as its assistant message; [parseToolCall] reads it back. */
fun storedCall(call: ToolCall): String = buildJsonObject {
    put("tool", call.tool)
    put("arguments", arguments(call))
}.toString()

/** A chatJson reply's tool calls the app can run, in order. */
data class ReplyCalls(val calls: List<ToolCall>, val unreadable: Int)

/** The calls in a chatJson reply (OpenAI's assistant message). */
fun callsFromReply(message: String): ReplyCalls {
    val root = runCatching { json.parseToJsonElement(message).jsonObject }.getOrNull() ?: return ReplyCalls(emptyList(), 0)
    val items = root["tool_calls"] as? JsonArray ?: return ReplyCalls(emptyList(), 0)
    var unreadable = 0
    val calls = items.mapNotNull { item ->
        val function = (item as? JsonObject)?.get("function") as? JsonObject
        val name = (function?.get("name") as? JsonPrimitive)?.contentOrNull
        // Arguments are a JSON string in OpenAI's form; accept an object too.
        val args: JsonElement? = when (val raw = function?.get("arguments")) {
            is JsonPrimitive -> raw.contentOrNull?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
            is JsonObject -> raw
            else -> null
        }
        val call = if (name != null) {
            toolCallFromJson(
                buildJsonObject {
                    put("tool", name)
                    put("arguments", args as? JsonObject ?: JsonObject(emptyMap()))
                }.toString(),
            )
        } else {
            null
        }
        if (call == null) unreadable++
        call
    }
    return ReplyCalls(calls, unreadable)
}

/**
 * OpenAI's messages array for chatJson. An assistant message that is a call,
 * followed by its result, becomes a tool_calls message and a tool message;
 * anything else (a result whose call was dropped from the context, say)
 * stays as the text it is.
 */
fun messagesJson(messages: List<ChatMessage>): String {
    var next = 0
    val out = buildJsonArray {
        var i = 0
        while (i < messages.size) {
            val message = messages[i]
            val result = messages.getOrNull(i + 1)?.takeIf { it.role == ChatRole.USER && isToolResult(it.content) }
            val call = if (message.role == ChatRole.ASSISTANT && result != null) parseToolCall(message.content) else null
            if (call != null && result != null) {
                val id = "call_${next++}"
                add(
                    buildJsonObject {
                        put("role", "assistant")
                        put("content", "")
                        put(
                            "tool_calls",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("id", id)
                                        put("type", "function")
                                        putJsonObject("function") {
                                            put("name", call.tool)
                                            put("arguments", arguments(call).toString())
                                        }
                                    },
                                )
                            },
                        )
                    },
                )
                add(
                    buildJsonObject {
                        put("role", "tool")
                        put("tool_call_id", id)
                        put("content", result.content.substringAfter('\n', ""))
                    },
                )
                i += 2
                continue
            }
            add(
                buildJsonObject {
                    put(
                        "role",
                        when (message.role) {
                            ChatRole.SYSTEM -> "system"
                            ChatRole.USER -> "user"
                            ChatRole.ASSISTANT -> "assistant"
                        },
                    )
                    put("content", message.content)
                },
            )
            i++
        }
    }
    return out.toString()
}
