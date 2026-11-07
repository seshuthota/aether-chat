package dev.aether.chatapp.core.models.gguf

import java.io.InputStream
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A GGUF source over HTTP Range requests, for checking a file before it is
 * downloaded (PLAN.md 7.4). It fetches 1 MB windows and never downloads
 * tensor data; the parser skips the tokenizer arrays by offset, so a few
 * windows are enough for the header.
 */
class HttpGgufSource(
    private val client: OkHttpClient,
    private val url: HttpUrl,
    override val size: Long,
    private val token: String? = null,
    private val tokenHost: String = "huggingface.co",
    private val maxBytes: Long = 32L * 1024 * 1024,
) : GgufSource {
    private var cachedStart = -1L
    private var cached = ByteArray(0)
    private var fetched = 0L

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || length.toLong() > size - offset) {
            throw GgufParseException("header read outside the file")
        }
        if (offset >= cachedStart && offset + length <= cachedStart + cached.size) {
            return cached.copyOfRange((offset - cachedStart).toInt(), (offset - cachedStart).toInt() + length)
        }

        val chunk = maxOf(length, WINDOW).toLong().coerceAtMost(size - offset).toInt()
        if (fetched + chunk > maxBytes) {
            throw GgufParseException("the header is larger than ${maxBytes / (1024 * 1024)} MB")
        }
        val request = Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=$offset-${offset + chunk - 1}")
            .apply {
                if (!token.isNullOrBlank() && url.host == tokenHost) {
                    header("Authorization", "Bearer $token")
                }
            }
            .build()

        client.newCall(request).execute().use { response ->
            if (response.code == 401 || response.code == 403) {
                throw GgufParseException(
                    "This model needs you to accept its license on huggingface.co and add a token.",
                )
            }
            if (response.code != 200 && response.code != 206) {
                throw GgufParseException("The header request failed with HTTP ${response.code}.")
            }
            if (response.code == 200 && offset > 0) {
                throw GgufParseException("The server does not support partial downloads.")
            }
            val body = response.body ?: throw GgufParseException("The header response has no body.")
            val bytes = if (response.code == 206) {
                body.bytes()
            } else {
                body.byteStream().readAtMost(chunk)
            }
            if (bytes.size < length) throw GgufParseException("The header response was shorter than requested.")
            cached = bytes
            cachedStart = offset
            fetched += bytes.size
            return bytes.copyOf(length)
        }
    }

    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val out = ByteArray(limit)
        var read = 0
        while (read < limit) {
            val n = read(out, read, limit - read)
            if (n < 0) break
            read += n
        }
        return out.copyOf(read)
    }

    private companion object {
        const val WINDOW = 1024 * 1024
    }
}

fun previewGguf(
    client: OkHttpClient,
    url: HttpUrl,
    size: Long,
    token: String? = null,
    tokenHost: String = "huggingface.co",
): GgufInfo = GgufReader(HttpGgufSource(client, url, size, token, tokenHost)).read()
