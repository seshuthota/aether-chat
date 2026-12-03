package dev.aether.chatapp.core.agent

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume

/** The most attached-file text one script receives. */
internal const val MAX_SANDBOX_FILE_CHARS = 48_000

/** Keeps the files sent over the binder under the sandbox's own text budget. */
internal fun trimSandboxFiles(files: Map<String, String>): Map<String, String> {
    var budget = MAX_SANDBOX_FILE_CHARS
    val trimmed = LinkedHashMap<String, String>()
    for ((name, text) in files) {
        if (budget <= 0) break
        val slice = text.take(budget)
        trimmed[name] = slice
        budget -= slice.length
    }
    return trimmed
}

/** Sends one script to [CodeSandboxService] and waits for its text. */
class IsolatedScriptRunner(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun run(source: String, files: Map<String, String>): String = withContext(Dispatchers.IO) {
        withTimeoutOrNull(8_000) { bindAndRun(source, trimSandboxFiles(files)) } ?: "Script timed out."
    }

    private suspend fun bindAndRun(source: String, files: Map<String, String>): String =
        suspendCancellableCoroutine { cont ->
            val request = json.encodeToString(ScriptRequest.serializer(), ScriptRequest(source, files))
            lateinit var connection: ServiceConnection
            connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    val incoming = Messenger(Handler(Looper.getMainLooper()) { message ->
                        val text = message.data.getString("result").orEmpty()
                        if (cont.isActive) cont.resume(text.ifBlank { "(no output)" })
                        runCatching { context.unbindService(connection) }
                        true
                    })
                    val outgoing = Message.obtain()
                    outgoing.replyTo = incoming
                    outgoing.data = Bundle().apply { putString("request", request) }
                    runCatching { Messenger(service).send(outgoing) }.onFailure { error ->
                        if (cont.isActive) cont.resume("Script failed: ${error.message ?: "could not reach the sandbox"}")
                        runCatching { context.unbindService(connection) }
                    }
                }

                override fun onServiceDisconnected(name: ComponentName) {
                    if (cont.isActive) cont.resume("The code sandbox stopped.")
                }
            }
            val bound = runCatching {
                context.bindService(Intent(context, CodeSandboxService::class.java), connection, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            if (!bound) {
                // No connection was made, but a failed bind can still leave
                // a registration behind; drop it either way.
                runCatching { context.unbindService(connection) }
                if (cont.isActive) cont.resume("Could not start the code sandbox.")
            }
            cont.invokeOnCancellation { runCatching { context.unbindService(connection) } }
        }
}
