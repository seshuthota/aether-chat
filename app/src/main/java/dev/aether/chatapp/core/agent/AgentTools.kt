package dev.aether.chatapp.core.agent

/**
 * One step of the agent loop. [NeedsConfirm] writes nothing: the chat shows
 * the diff and only then saves. [runCode] is the sandbox.
 */
class AgentTools(
    private val agent: Boolean,
    private val webSearch: Boolean,
    private val search: suspend (String) -> String,
    private val openFile: (String) -> FileResult,
    private val listFiles: () -> List<String>,
    private val runCode: suspend (String, Map<String, String>) -> String,
    private val fileText: () -> Map<String, String>,
) {
    suspend fun step(call: ToolCall): ToolStep = when (call.tool) {
        TOOL_WEB_SEARCH -> {
            if (!webSearch && !agent) {
                done("Web search is off. The user can turn it on from the message box.")
            } else {
                done(search(call.query.orEmpty()))
            }
        }
        TOOL_READ_FILE -> when (val opened = openFile(call.name.orEmpty())) {
            is FileResult.Text -> done(opened.text)
            is FileResult.Missing -> done(opened.message)
        }
        TOOL_LIST_FILES -> {
            if (!agent) done("The agent is off. The user can turn it on from the message box.")
            else {
                val names = listFiles()
                done(if (names.isEmpty()) "No files yet." else names.joinToString("\n"))
            }
        }
        TOOL_WRITE_FILE -> {
            if (!agent) done("The agent is off. The user can turn it on from the message box.")
            else proposeWrite(call)
        }
        TOOL_EDIT_FILE -> {
            if (!agent) done("The agent is off. The user can turn it on from the message box.")
            else proposeEdit(call)
        }
        TOOL_RUN_CODE -> {
            if (!agent) done("The agent is off. The user can turn it on from the message box.")
            else done(runCode(call.code.orEmpty(), fileText()))
        }
        else -> done("Unknown tool ${call.tool}.")
    }

    private fun proposeWrite(call: ToolCall): ToolStep {
        val name = call.name.orEmpty()
        val content = call.content
        if (!validFileName(name) || content == null) return done("write_file needs a file name and content.")
        if (content.length > MAX_FILE_CHARS) return done("That file is too long to write.")
        val before = (openFile(name) as? FileResult.Text)?.text
        return ToolStep.NeedsConfirm(FileChange(name, before, content))
    }

    private fun proposeEdit(call: ToolCall): ToolStep {
        val name = call.name.orEmpty()
        val find = call.find.orEmpty()
        if (!validFileName(name) || find.isEmpty()) return done("edit_file needs a file name and the text to find.")
        val current = when (val opened = openFile(name)) {
            is FileResult.Text -> opened.text
            is FileResult.Missing -> return done(opened.message)
        }
        val times = countOf(current, find)
        if (times == 0) return done("That text was not found in $name.")
        if (times > 1) return done("That text appears $times times in $name. Quote a longer piece so it matches once.")
        val updated = current.replaceFirst(find, call.replace.orEmpty())
        if (updated.length > MAX_FILE_CHARS) return done("The edited file is too long.")
        return ToolStep.NeedsConfirm(FileChange(name, current, updated))
    }

    private fun done(text: String) = ToolStep.Done(text)
}

sealed interface ToolStep {
    data class Done(val text: String) : ToolStep
    data class NeedsConfirm(val change: FileChange) : ToolStep
}

sealed interface FileResult {
    data class Text(val text: String) : FileResult
    data class Missing(val message: String) : FileResult
}

private fun countOf(text: String, piece: String): Int {
    if (piece.isEmpty()) return 0
    var count = 0
    var from = 0
    while (true) {
        val at = text.indexOf(piece, from)
        if (at < 0) return count
        count++
        from = at + piece.length
    }
}
