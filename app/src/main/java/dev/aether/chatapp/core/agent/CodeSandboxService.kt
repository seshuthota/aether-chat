package dev.aether.chatapp.core.agent

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import java.util.concurrent.Executors
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Runs [ScriptSandbox] in an isolated process: no app permissions, and the
 * chat can only send a script and a snapshot of file text.
 */
class CodeSandboxService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val json = Json { ignoreUnknownKeys = true }
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
        val request = message.data.getString("request").orEmpty()
        val replyTo = message.replyTo
        worker.execute {
            val result = runCatching {
                val body = json.decodeFromString<ScriptRequest>(request)
                ScriptSandbox.run(body.source, body.files)
            }.getOrElse { error -> "Script failed: ${error.message ?: error.javaClass.simpleName}" }
            val reply = Message.obtain()
            reply.data = Bundle().apply { putString("result", result) }
            runCatching { replyTo?.send(reply) }
        }
        true
    })

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}

@Serializable
data class ScriptRequest(val source: String, val files: Map<String, String> = emptyMap())
