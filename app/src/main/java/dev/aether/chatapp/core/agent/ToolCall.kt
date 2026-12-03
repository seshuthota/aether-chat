package dev.aether.chatapp.core.agent

import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.UiMessage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How many tool calls one user turn may run before the model has to answer. */
const val MAX_TOOL_STEPS = 8

const val TOOL_WEB_SEARCH = "web_search"
const val TOOL_READ_FILE = "read_file"
const val TOOL_LIST_FILES = "list_files"
const val TOOL_WRITE_FILE = "write_file"
const val TOOL_EDIT_FILE = "edit_file"
const val TOOL_RUN_CODE = "run_code"

private val KNOWN_TOOLS = setOf(
    TOOL_WEB_SEARCH,
    TOOL_READ_FILE,
    TOOL_LIST_FILES,
    TOOL_WRITE_FILE,
    TOOL_EDIT_FILE,
    TOOL_RUN_CODE,
)

const val MAX_FILE_CHARS = 32_000

private val toolJson = Json { ignoreUnknownKeys = true; isLenient = true }

/**
 * A tool call. A small model rarely answers with raw JSON, so a reply may
 * also be a line that starts with `TOOL`, a fenced JSON block, or one JSON
 * object on its own line. A JSON object buried in a sentence is not a call.
 */
data class ToolCall(
    val tool: String,
    val query: String? = null,
    val name: String? = null,
    val content: String? = null,
    val find: String? = null,
    val replace: String? = null,
    val code: String? = null,
)

@Serializable
private data class ToolArgs(
    val query: String? = null,
    val name: String? = null,
    val content: String? = null,
    val find: String? = null,
    val replace: String? = null,
    val code: String? = null,
)

@Serializable
private data class ToolCallBody(
    val tool: String? = null,
    val name: String? = null,
    val query: String? = null,
    val content: String? = null,
    val find: String? = null,
    val replace: String? = null,
    val code: String? = null,
    val arguments: ToolArgs? = null,
)

private val toolLine = Regex("""^[ \t]*TOOL[ \t]+([A-Za-z_]+)[ \t]*(.*)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
private val fenced = Regex("""```(?:json)?\s*([\s\S]*?)```""", RegexOption.IGNORE_CASE)
// One character after FIND/REPLACE is the separator; the rest, including
// its leading spaces, is the text.
private val FIND = Regex("""^[ \t]*FIND[ \t](.*)$""")
private val REPLACE = Regex("""^[ \t]*REPLACE(?:[ \t](.*))?$""", RegexOption.MULTILINE)
private val toolDraft = Regex("""^(?:\{|TOOL[ \t]+(?:web_search|read_file|list_files|write_file|edit_file|run_code)\b)""", RegexOption.IGNORE_CASE)

fun parseToolCall(reply: String): ToolCall? {
    parseDirective(reply)?.let { return it }
    // A bare object counts only when it is the whole reply or its last line;
    // the same object inside an answer does not.
    soleJson(reply)?.let(::decodeToolJson)?.let { return it }
    trailingFence(reply)?.let(::decodeToolJson)?.let { return it }
    lastLineJson(reply)?.let(::decodeToolJson)?.let { return it }
    return null
}

private val PAYLOAD_TOOLS = setOf(TOOL_WRITE_FILE, TOOL_EDIT_FILE, TOOL_RUN_CODE)

private fun parseDirective(reply: String): ToolCall? {
    val matches = toolLine.findAll(reply).toList()
    // A write, edit or script owns every line after it, so a TOOL line inside
    // a file or script is text, not a second call. Otherwise the last TOOL
    // line decides: an answer may discuss a TOOL line before its own call,
    // but text after the call stays an answer. Reading a payload line as a
    // call could turn file text into a search; the other way round only ever
    // reaches a diff card or the sandbox.
    val match = matches.firstOrNull { it.groupValues[1].lowercase() in PAYLOAD_TOOLS }
        ?: matches.lastOrNull()
        ?: return null
    val tool = match.groupValues[1].lowercase()
    if (tool !in KNOWN_TOOLS) return null
    val arg = match.groupValues[2].trim()
    val rest = afterLine(reply.substring(match.range.last + 1))
    val simple = when (tool) {
        TOOL_WEB_SEARCH -> arg.take(200).takeIf { it.isNotEmpty() }?.let { ToolCall(tool, query = it) }
        TOOL_READ_FILE -> arg.takeIf(::validFileName)?.let { ToolCall(tool, name = it) }
        TOOL_LIST_FILES -> ToolCall(tool)
        else -> null
    }
    if (tool == TOOL_WEB_SEARCH || tool == TOOL_READ_FILE || tool == TOOL_LIST_FILES) {
        return simple?.takeIf { rest.isBlank() }
    }
    return when (tool) {
        TOOL_WRITE_FILE -> arg.takeIf(::validFileName)?.let { ToolCall(tool, name = it, content = rest.take(MAX_FILE_CHARS)) }
        TOOL_EDIT_FILE -> {
            if (!validFileName(arg)) return null
            val findMatch = rest.lineSequence().mapNotNull { FIND.matchEntire(it) }.firstOrNull()
            val find = findMatch?.groupValues?.get(1).orEmpty()
            if (find.isEmpty()) return null
            val replaceMatch = REPLACE.findAll(rest).lastOrNull()
            val replace = if (replaceMatch == null) {
                ""
            } else {
                val inline = replaceMatch.groupValues[1]
                val after = afterLine(rest.substring(replaceMatch.range.last + 1))
                listOf(inline, after).filter { it.isNotEmpty() }.joinToString("\n")
            }
            ToolCall(tool, name = arg, find = find.take(4_000), replace = replace.take(MAX_FILE_CHARS))
        }
        TOOL_RUN_CODE -> listOf(arg, rest).filter { it.isNotBlank() }.joinToString("\n")
            .takeIf { it.isNotBlank() }
            ?.let { ToolCall(tool, code = it.take(ScriptSandbox.MAX_SOURCE)) }
        else -> null
    }
}

/** Removes the line break that separates a command line from its payload, nothing else. */
private fun afterLine(text: String): String = text.removePrefix("\r\n").removePrefix("\n")

/** A call written as `{"tool": …, "arguments": {…}}`, or null when it is not a call the app runs. */
internal fun toolCallFromJson(payload: String): ToolCall? = decodeToolJson(payload)

private fun decodeToolJson(payload: String): ToolCall? {
    val body = runCatching { toolJson.decodeFromString<ToolCallBody>(payload) }.getOrNull() ?: return null
    val tool = body.tool?.trim()?.takeIf { it in KNOWN_TOOLS } ?: body.name?.trim()?.takeIf { it in KNOWN_TOOLS } ?: return null
    val args = body.arguments
    val query = listOf(body.query, args?.query).firstOrNull { !it.isNullOrBlank() }?.trim()?.take(200)
    val name = listOf(body.name, args?.name).firstOrNull { !it.isNullOrBlank() && it.trim() != tool }?.trim()?.take(120)
    val content = body.content ?: args?.content
    val find = body.find ?: args?.find
    val replace = body.replace ?: args?.replace
    val code = body.code ?: args?.code
    return when (tool) {
        TOOL_WEB_SEARCH -> query?.let { ToolCall(tool, query = it) }
        TOOL_READ_FILE, TOOL_WRITE_FILE, TOOL_EDIT_FILE -> {
            if (name == null || !validFileName(name)) return null
            when (tool) {
                TOOL_WRITE_FILE -> content?.let { ToolCall(tool, name = name, content = it.take(MAX_FILE_CHARS)) }
                TOOL_EDIT_FILE -> find?.takeIf { it.isNotEmpty() }?.let {
                    ToolCall(tool, name = name, find = it.take(4_000), replace = replace.orEmpty().take(MAX_FILE_CHARS))
                }
                else -> ToolCall(tool, name = name)
            }
        }
        TOOL_LIST_FILES -> ToolCall(tool)
        TOOL_RUN_CODE -> code?.trim()?.takeIf { it.isNotEmpty() }?.let { ToolCall(tool, code = it.take(ScriptSandbox.MAX_SOURCE)) }
        else -> null
    }
}

fun validFileName(name: String): Boolean {
    if (name.isBlank() || name.length > 80) return false
    if (name == "." || name == "..") return false
    return name.none { it == '/' || it == '\\' || it == '\u0000' || it == '\t' || it == '\n' }
}

/**
 * True while a reply is still streaming and might become [parseToolCall].
 * Only an opening brace or `TOOL` followed by a known tool name counts, so
 * an answer that starts with "Tools…" is shown.
 */
fun looksLikeToolDraft(text: String): Boolean = toolDraft.containsMatchIn(text.trimStart())

fun toolStatus(call: ToolCall): String = when (call.tool) {
    TOOL_WEB_SEARCH -> "Searching the web for “${call.query}”"
    TOOL_READ_FILE -> "Reading ${call.name}"
    TOOL_LIST_FILES -> "Listing files"
    TOOL_WRITE_FILE -> "Preparing to write ${call.name}"
    TOOL_EDIT_FILE -> "Preparing an edit to ${call.name}"
    TOOL_RUN_CODE -> "Running code"
    else -> "Using ${call.tool}"
}

/** The user-role message that carries a tool's output back to the model. */
fun toolResultMessage(call: ToolCall, body: String): String = "Tool result for ${call.tool}:\n$body"

fun isToolResult(content: String): Boolean = content.startsWith("Tool result for ")

/**
 * Tool calls already run since the last message the user actually wrote.
 * Tool results are user-role messages, so regenerating must not reset the
 * per-turn limit back to zero.
 */
fun toolStepsUsed(messages: List<UiMessage>): Int {
    val start = messages.indexOfLast { it.role == ChatRole.USER && !isToolResult(it.content) }
    if (start < 0) return 0
    return messages.drop(start + 1).count { it.role == ChatRole.USER && isToolResult(it.content) }
}

/**
 * True when an earlier read_file or run_code result is in the chat, so the
 * model has seen file text that a search query could carry off the phone.
 * Counts the whole chat, even messages the context later drops: asking one
 * time too many is the safe side.
 */
fun fileTextInContext(messages: List<UiMessage>): Boolean = messages.any { message ->
    message.role == ChatRole.USER &&
        (message.content.startsWith("Tool result for $TOOL_READ_FILE:") ||
            message.content.startsWith("Tool result for $TOOL_RUN_CODE:"))
}

/**
 * Instructions added to the system prompt while a tool is available.
 * Null when nothing is switched on, so an ordinary chat is unchanged.
 * Agent includes web search. The Web search chip can allow search on its own.
 */
fun toolInstructions(agent: Boolean, webSearch: Boolean, fileNames: List<String>): String? {
    val canRead = agent || fileNames.isNotEmpty()
    val canSearch = agent || webSearch
    if (!agent && !webSearch && !canRead) return null
    val lines = mutableListOf<String>()
    lines += "To use a tool, reply with one TOOL line and no other text. The next message is the tool result. Then answer in plain text, or send another TOOL line."
    if (canSearch) {
        lines += "TOOL web_search what to look up"
        lines += "Web search sends the query off the phone. Tavily is used when the app was built with a key. Otherwise public search instances are used. A search after reading a file or running code waits for the user to allow it. Results are titles, links, and short snippets, not the pages."
    }
    if (canRead) lines += "TOOL read_file file name"
    if (agent) {
        lines += "TOOL list_files"
        lines += "TOOL write_file file name"
        lines += "then the full new text of the file"
        lines += "TOOL edit_file file name"
        lines += "FIND text that appears once"
        lines += "REPLACE new text"
        lines += "TOOL run_code"
        lines += "JavaScript. files holds attached text. log() prints. Use return."
        lines += "write_file and edit_file wait for the user to accept a diff. run_code cannot use the network or the phone's own files."
    }
    if (fileNames.isNotEmpty()) lines += "Files: ${fileNames.joinToString(", ")}"
    return lines.joinToString("\n")
}

private fun soleJson(reply: String): String? {
    val trimmed = reply.trim()
    val payload = if (trimmed.startsWith("```")) {
        val newline = trimmed.indexOf('\n')
        if (newline < 0 || !trimmed.endsWith("```")) return null
        trimmed.substring(newline + 1).removeSuffix("```").trim()
    } else {
        trimmed
    }
    if (!payload.startsWith("{") || !payload.endsWith("}")) return null
    return payload
}

/** A fenced JSON block that ends the reply, with any answer before it. */
private fun trailingFence(reply: String): String? {
    val last = fenced.findAll(reply).lastOrNull() ?: return null
    if (reply.substring(last.range.last + 1).isNotBlank()) return null
    return last.groupValues[1].trim()
}

/** A JSON object on the reply's last non-blank line. */
private fun lastLineJson(reply: String): String? {
    val line = reply.lineSequence().lastOrNull { it.isNotBlank() }?.trim() ?: return null
    return line.takeIf { it.startsWith("{") && it.endsWith("}") }
}
