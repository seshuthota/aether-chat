package dev.aether.chatapp.core.agent

import java.io.File

/** A file the user attached to one message. The model asks for it by [name]. */
data class AttachedFile(val messageId: Long, val name: String, val path: String)

/** A file chosen in the composer, not saved onto a message yet. */
data class PendingFile(val name: String, val path: String)

/**
 * Copies attached files under [root] and remembers which message they
 * belong to. One line per file: `messageId\tname\trelative path`. The model
 * never receives a path, only the name.
 */
class AttachmentStore(private val root: File) {
    fun list(conversationId: Long): List<AttachedFile> = read(conversationId)

    /** Saves text the user accepted. Replaces a file of the same name. */
    fun putText(conversationId: Long, messageId: Long, name: String, text: String): AttachedFile {
        require(validFileName(name))
        val directory = conversationDir(conversationId)
        directory.mkdirs()
        val existing = read(conversationId).lastOrNull { it.name == name }
        val stored = if (existing != null) File(directory, existing.path) else numberedFile(directory, messageId, name)
        stored.parentFile?.mkdirs()
        stored.writeText(text)
        val relative = stored.relativeTo(directory).path
        val rows = read(conversationId).filterNot { it.name == name } + AttachedFile(messageId, name, relative)
        write(conversationId, rows)
        return AttachedFile(messageId, name, stored.path)
    }

    fun import(conversationId: Long, messageId: Long, pending: PendingFile): AttachedFile {
        val source = File(pending.path)
        val directory = conversationDir(conversationId)
        directory.mkdirs()
        val stored = numberedFile(directory, messageId, pending.name)
        source.copyTo(stored, overwrite = true)
        source.delete()
        val relative = stored.relativeTo(directory).path
        val rows = read(conversationId) + AttachedFile(messageId, pending.name, relative)
        write(conversationId, rows)
        return AttachedFile(messageId, pending.name, stored.path)
    }

    fun removeMessage(conversationId: Long, messageId: Long) {
        val rows = read(conversationId)
        val gone = rows.filter { it.messageId == messageId }
        if (gone.isEmpty()) return
        val directory = conversationDir(conversationId)
        gone.forEach { File(directory, it.path).delete() }
        write(conversationId, rows.filter { it.messageId != messageId })
    }

    fun removeConversation(conversationId: Long) {
        conversationDir(conversationId).deleteRecursively()
        index(conversationId).delete()
    }

    /** The file behind a name the model asked for, only inside this conversation. */
    fun find(conversationId: Long, name: String): File? {
        val row = read(conversationId).lastOrNull { it.name == name } ?: return null
        val directory = conversationDir(conversationId).canonicalFile
        val file = File(directory, row.path).canonicalFile
        if (!file.path.startsWith(directory.path + File.separator)) return null
        return file.takeIf { it.isFile }
    }

    /**
     * A path no other file uses. Two names can clean up to the same text
     * ("a/b.txt" and "a?b.txt" both become "a_b.txt"), so every file gets
     * its own number as well.
     */
    private fun numberedFile(directory: File, messageId: Long, name: String): File {
        val safe = safeName(name)
        var n = 1
        while (true) {
            val file = File(directory, "$messageId-$n-$safe")
            if (!file.exists()) return file
            n++
        }
    }

    private fun conversationDir(conversationId: Long) = File(root, conversationId.toString())

    private fun index(conversationId: Long) = File(conversationDir(conversationId), "files.txt")

    private fun read(conversationId: Long): List<AttachedFile> {
        val file = index(conversationId)
        if (!file.isFile) return emptyList()
        return file.readLines().mapNotNull { line ->
            val parts = line.split('\t', limit = 3)
            if (parts.size != 3) return@mapNotNull null
            val id = parts[0].toLongOrNull() ?: return@mapNotNull null
            AttachedFile(id, parts[1], parts[2])
        }
    }

    private fun write(conversationId: Long, rows: List<AttachedFile>) {
        val directory = conversationDir(conversationId)
        if (rows.isEmpty()) {
            index(conversationId).delete()
            return
        }
        directory.mkdirs()
        index(conversationId).writeText(rows.joinToString("\n") { "${it.messageId}\t${it.name}\t${it.path}" } + "\n")
    }
}

/** Reads an attached file as text, capped so it can fit a phone model's context. */
fun readAttachedText(file: File, maxChars: Int = 12_000): String {
    val bytes = file.readBytes()
    if (bytes.isEmpty()) return "The file is empty."
    if (bytes.any { it == 0.toByte() }) return "This file is not text, so it was not read."
    val text = bytes.toString(Charsets.UTF_8)
    if (text.length <= maxChars) return text
    return text.take(maxChars) + "\n…(truncated)"
}

fun safeName(name: String): String {
    val cleaned = name.trim().replace(UNSAFE, "_").trim('.', ' ').take(80)
    return cleaned.ifBlank { "file" }
}

/** A display name that does not collide with [taken]. */
fun uniqueName(name: String, taken: Set<String>): String {
    val base = name.trim().replace('\t', ' ').replace('\n', ' ').ifBlank { "file" }.take(80)
    if (base !in taken) return base
    val dot = base.lastIndexOf('.')
    val stem = if (dot > 0) base.substring(0, dot) else base
    val ext = if (dot > 0) base.substring(dot) else ""
    var n = 2
    while ("$stem ($n)$ext" in taken) n++
    return "$stem ($n)$ext"
}

private val UNSAFE = Regex("""[^\p{L}\p{N}._ -]""")
