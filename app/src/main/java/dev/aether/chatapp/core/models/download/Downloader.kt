package dev.aether.chatapp.core.models.download

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

class DownloadException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Resumable HTTP download with a SHA-256 check (PLAN.md 7.5). The target is
 * only renamed into place after the digest matches; a `.part` survives a
 * pause, a kill or a bad connection and is resumed with `Range`.
 */
class Downloader(
    private val client: OkHttpClient,
    private val tokenHost: String = "huggingface.co",
) {
    suspend fun download(
        url: String,
        target: File,
        sha256: String? = null,
        expectedSize: Long? = null,
        token: String? = null,
        freeBytes: () -> Long = { Long.MAX_VALUE },
        onProgress: (downloaded: Long, total: Long?) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): File = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")

        if (expectedSize != null && expectedSize > 0) {
            val need = expectedSize + expectedSize / 10
            val free = freeBytes()
            if (free < need) {
                throw DownloadException(
                    "Not enough free space: the model needs ${mib(need)} MB, ${mib(free)} MB available.",
                )
            }
        }

        var start = part.length()
        if (expectedSize != null && start > expectedSize) {
            part.delete()
            start = 0
        }

        val digest = MessageDigest.getInstance("SHA-256")
        if (start > 0) {
            hashInto(part, digest)
            onProgress(start, expectedSize)
        }

        if (expectedSize != null && start == expectedSize) {
            finish(part, target, digest, sha256, expectedSize, onProgress)
            return@withContext target
        }

        val parsed = url.toHttpUrlOrNull() ?: throw DownloadException("bad download URL: $url")
        val request = Request.Builder()
            .url(parsed)
            .header("Accept-Encoding", "identity")
            .apply {
                if (start > 0) header("Range", "bytes=$start-")
                if (!token.isNullOrBlank() && parsed.host == tokenHost) {
                    header("Authorization", "Bearer $token")
                }
            }
            .build()

        val call = client.newCall(request)
        coroutineScope {
            // A stopped worker cancels this coroutine, but a read blocked on
            // a socket the system cut off would only notice at its timeout:
            // cancel the call so the read throws now.
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                call.execute().use { response ->
                    if (response.code == 401 || response.code == 403) {
                        throw DownloadException(
                            "This model needs you to accept its license on huggingface.co and add a token.",
                        )
                    }
                    if (response.code == 416) {
                        if (expectedSize != null && start == expectedSize) {
                            finish(part, target, digest, sha256, expectedSize, onProgress)
                            return@coroutineScope
                        }
                        throw DownloadException("The server rejected the resume range (HTTP 416).")
                    }
                    if (response.code != 200 && response.code != 206) {
                        throw DownloadException("Download failed with HTTP ${response.code}.")
                    }

                    if (response.code == 200 && start > 0) {
                        // The server ignored Range: start over.
                        part.delete()
                        start = 0
                        digest.reset()
                    }
                    if (response.code == 206) {
                        val header = response.header("Content-Range")
                        val from = header?.let { CONTENT_RANGE.find(it)?.groupValues?.get(1)?.toLongOrNull() }
                        if (from != start) {
                            throw DownloadException("The server resumed at the wrong offset (${from ?: "?"}, wanted $start).")
                        }
                    }

                    val body = response.body ?: throw DownloadException("The download response has no body.")
                    val total = expectedSize ?: run {
                        val length = body.contentLength()
                        if (length >= 0) start + length else null
                    }
                    var done = start
                    var lastReport = 0L
                    FileOutputStream(part, start > 0).use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (isCancelled()) throw CancellationException("download paused")
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                done += read
                                val now = System.currentTimeMillis()
                                if (now - lastReport > 250) {
                                    onProgress(done, total)
                                    lastReport = now
                                }
                            }
                        }
                        output.fd.sync()
                    }
                    finish(part, target, digest, sha256, total ?: done, onProgress)
                }
            } catch (e: IOException) {
                // The watcher closed the socket: report the cancellation,
                // not the read it broke.
                ensureActive()
                throw e
            } finally {
                watcher.cancel()
            }
        }
        return@withContext target
    }

    private fun finish(
        part: File,
        target: File,
        digest: MessageDigest,
        expectedSha: String?,
        total: Long,
        onProgress: (Long, Long?) -> Unit,
    ) {
        if (expectedSha != null) {
            val actual = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
            if (!actual.equals(expectedSha, ignoreCase = true)) {
                part.delete()
                throw DownloadException("The SHA-256 does not match (got $actual).")
            }
        }
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
        onProgress(total, total)
    }

    private fun hashInto(file: File, digest: MessageDigest) {
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
    }

    private fun mib(bytes: Long): Long = bytes / (1024 * 1024)

    companion object {
        private val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""")
    }
}
