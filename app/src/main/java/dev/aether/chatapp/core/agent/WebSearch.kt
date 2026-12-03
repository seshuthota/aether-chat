package dev.aether.chatapp.core.agent

import dev.aether.chatapp.BuildConfig
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume

data class SearchHit(val title: String, val url: String, val snippet: String)

/**
 * Tavily when the build has a key, public SearXNG instances when it does
 * not. With a key, a Tavily failure is reported: the query never falls
 * through to a public server. Every search has one deadline, and [cancel]
 * aborts the call in flight when the user taps Stop.
 */
class WebSearch(
    private val http: OkHttpClient,
    private val apiKey: () -> String? = { BuildConfig.TAVILY_API_KEY.takeIf { it.isNotBlank() } },
    private val fallback: SearxSearch,
    private val endpoint: String = "https://api.tavily.com/search",
    private val timeoutMs: Long = SEARCH_TIMEOUT_MS,
) {
    private val current = AtomicReference<Call?>(null)
    private val stopped = AtomicBoolean(false)

    /** Aborts the search in flight, if any. The next [search] starts fresh. */
    fun cancel() {
        stopped.set(true)
        current.get()?.cancel()
        fallback.cancel()
    }

    suspend fun search(query: String): String {
        val clean = query.trim().take(200)
        if (clean.isEmpty()) return "Web search needs a query."
        stopped.set(false)
        val key = apiKey()?.trim()?.takeIf { it.isNotEmpty() }
        val answer = withTimeoutOrNull(timeoutMs) {
            if (key == null) fallback.search(clean) else askTavilyOnly(key, clean)
        }
        return answer ?: "Web search took too long."
    }

    private suspend fun askTavilyOnly(key: String, query: String): String {
        val outcome = try {
            askTavily(key, query)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (stopped.get()) return SEARCH_STOPPED
            return "Web search failed: ${e.message ?: "Tavily did not answer."}"
        }
        return when (outcome) {
            is TavilyOutcome.Hits -> outcome.text
            is TavilyOutcome.Stop -> outcome.message
        }
    }

    private suspend fun askTavily(key: String, query: String): TavilyOutcome {
        val payload = searchJson.encodeToString(TavilyRequest.serializer(), TavilyRequest(query))
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $key")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        val response = http.await(request, current, stopped)
        if (response.code == 401) return TavilyOutcome.Stop("Tavily rejected the API key.")
        if (response.code == 429 || response.code == 432) {
            return TavilyOutcome.Stop("Tavily refused the search (${response.code}). Try again later.")
        }
        if (!response.isSuccessful) {
            return TavilyOutcome.Stop("Tavily refused the search (${response.code}). Try again later.")
        }
        val hits = parseTavilyJson(response.body)
            ?: return TavilyOutcome.Stop("Tavily sent an answer the app could not read.")
        if (hits.isEmpty()) return TavilyOutcome.Hits("No web results for that query.")
        return TavilyOutcome.Hits(
            hits.joinToString("\n\n") { hit ->
                listOf(hit.title, hit.url, hit.snippet).filter { it.isNotBlank() }.joinToString("\n")
            },
        )
    }

    private companion object {
        /** One whole search, Tavily or the public fallback, may take this long. */
        const val SEARCH_TIMEOUT_MS = 20_000L
    }
}

private sealed interface TavilyOutcome {
    data class Hits(val text: String) : TavilyOutcome
    data class Stop(val message: String) : TavilyOutcome
}

@kotlinx.serialization.Serializable
private data class TavilyRequest(
    val query: String,
    val search_depth: String = "basic",
    val max_results: Int = 5,
    val chunks_per_source: Int = 1,
    val include_answer: Boolean = false,
)

/** Up to five hits from a Tavily `/search` body. Null when it is not that body. */
fun parseTavilyJson(body: String): List<SearchHit>? {
    val root = runCatching { searchJson.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    val results = root["results"] as? JsonArray ?: return null
    return results.mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val title = item.text("title")
        val url = item.text("url")
        if (title.isBlank() || !url.startsWith("http")) return@mapNotNull null
        SearchHit(title, url, item.text("content").take(700))
    }.take(5)
}

/**
 * Web search through public SearXNG instances. The query leaves the phone.
 * One instance is tried, then the next, until one returns hits. The list of
 * instances comes from searx.space when that feed answers, with a short
 * baked-in list behind it. A failed feed is not fetched again for ten
 * minutes, so a broken searx.space does not delay every search.
 */
class SearxSearch(
    private val http: OkHttpClient,
    private val instances: List<String> = DEFAULT_INSTANCES,
    private val directoryUrl: String? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val quick = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
    private val current = AtomicReference<Call?>(null)
    private val stopped = AtomicBoolean(false)
    private val lock = Any()
    private var preferred: String? = null
    private var directory: List<String>? = null
    private var directoryRetryAt = 0L

    /**
     * Aborts the search in flight, if any, and keeps it from trying the next
     * instance. The next [search] starts fresh.
     */
    fun cancel() {
        stopped.set(true)
        current.get()?.cancel()
    }

    suspend fun search(query: String): String {
        val clean = query.trim().take(200)
        if (clean.isEmpty()) return "Web search needs a query."
        stopped.set(false)
        val errors = mutableListOf<String>()
        for (base in candidates()) {
            if (stopped.get()) return SEARCH_STOPPED
            val hits = try {
                queryInstance(base, clean)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A cancelled call fails like any other; do not read it as a
                // dead instance and move on to the next one.
                if (stopped.get()) return SEARCH_STOPPED
                errors += e.message ?: e.javaClass.simpleName
                emptyList()
            }
            if (hits.isNotEmpty()) {
                synchronized(lock) { preferred = base }
                return hits.joinToString("\n\n") { hit ->
                    listOf(hit.title, hit.url, hit.snippet).filter { it.isNotBlank() }.joinToString("\n")
                }
            }
        }
        val detail = errors.firstOrNull()?.let { " ($it)" }.orEmpty()
        return "No web results for that query. Public search did not answer$detail."
    }

    private suspend fun candidates(): List<String> {
        val known = synchronized(lock) { directory }
        val fresh = known ?: fetchDirectory()
        val first = synchronized(lock) { preferred }
        return (listOfNotNull(first) + fresh + instances).map { it.trimEnd('/') }.distinct().take(4)
    }

    private suspend fun fetchDirectory(): List<String> {
        val url = directoryUrl ?: return emptyList()
        val started = clock()
        if (synchronized(lock) { started < directoryRetryAt }) return emptyList()
        val found = try {
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Accept", "application/json").build()
            val response = quick.await(request, current, stopped)
            if (response.isSuccessful) selectSearxInstances(response.body) else emptyList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        // A Stop says nothing about searx.space: try the feed again next time.
        if (stopped.get()) return found
        synchronized(lock) {
            if (found.isNotEmpty()) {
                directory = found
                directoryRetryAt = 0L
            } else {
                directoryRetryAt = started + DIRECTORY_RETRY_MS
            }
        }
        return found
    }

    private suspend fun queryInstance(base: String, query: String): List<SearchHit> {
        val encoded = URLEncoder.encode(query, Charsets.UTF_8)
        val json = get("$base/search?q=$encoded&format=json&categories=general", "application/json")
        if (json != null && json.code == 200) {
            val hits = runCatching { parseSearxJson(json.body) }.getOrNull()
            if (hits != null) return hits
        }
        val html = get("$base/search?q=$encoded&categories=general", "text/html") ?: return emptyList()
        if (html.code != 200) return emptyList()
        return parseSearxHtml(html.body)
    }

    private suspend fun get(url: String, accept: String): Reply? {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Accept", accept).build()
        val response = quick.await(request, current, stopped)
        return Reply(response.code, response.body)
    }

    private data class Reply(val code: Int, val body: String)

    private companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        const val DIRECTORY_RETRY_MS = 10 * 60_000L
        val DEFAULT_INSTANCES = listOf(
            "https://searx.tiekoetter.com",
            "https://priv.au",
            "https://sx.catgirl.cloud",
            "https://search.inetol.net",
            "https://searx.ononoki.org",
            "https://search.utilibre.org",
            "https://search.zina.dev",
            "https://searx.sev.monster",
        )
    }
}

private const val SEARCH_STOPPED = "Web search was stopped."

private data class HttpReply(val code: Int, val body: String, val isSuccessful: Boolean)

/**
 * OkHttp's async call, awaited by a coroutine. Cancelling the coroutine (a
 * Stop, or a finished turn) cancels the request.
 */
private suspend fun OkHttpClient.await(
    request: Request,
    holder: AtomicReference<Call?>,
    stopped: AtomicBoolean,
): HttpReply =
    suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        holder.set(call)
        // cancel() sets the flag, then cancels the call in the holder. This
        // sets the holder, then reads the flag, so a Stop that lands between
        // two requests still cancels the second one.
        if (stopped.get()) call.cancel()
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    holder.compareAndSet(call, null)
                    if (cont.isActive) cont.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    // The body is read here, so a Stop or a read timeout
                    // during it throws in this callback. OkHttp would swallow
                    // that and leave the search waiting for its deadline.
                    val reply = runCatching {
                        response.use { HttpReply(it.code, it.body?.string().orEmpty(), it.isSuccessful) }
                    }
                    holder.compareAndSet(call, null)
                    if (cont.isActive) cont.resumeWith(reply)
                }
            },
        )
    }

private val searchJson = Json { ignoreUnknownKeys = true }

/** Up to eight https instances from the searx.space feed, soonest search first. */
internal fun selectSearxInstances(directoryJson: String, limit: Int = 8): List<String> {
    val root = runCatching { searchJson.parseToJsonElement(directoryJson).jsonObject }.getOrNull() ?: return emptyList()
    val instances = root["instances"] as? JsonObject ?: return emptyList()
    return instances.mapNotNull { (url, value) ->
        val base = url.trim().trimEnd('/')
        if (!base.startsWith("https://")) return@mapNotNull null
        val record = value as? JsonObject ?: return@mapNotNull null
        if (record.failed("error")) return@mapNotNull null
        val timing = record["timing"] as? JsonObject
        val search = timing?.get("search") as? JsonObject
        if (search?.failed("error") == true) return@mapNotNull null
        val median = ((search?.get("all") as? JsonObject)?.get("median") as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
        base to (median ?: 99.0)
    }.sortedBy { it.second }.take(limit).map { it.first }
}

private fun JsonObject.failed(key: String): Boolean {
    val value = this[key] ?: return false
    if (value is JsonNull) return false
    val text = (value as? JsonPrimitive)?.contentOrNull ?: return true
    return text.isNotBlank() && text != "null"
}

/** Up to five hits from a SearXNG `format=json` body. Null when it is not that body. */
fun parseSearxJson(body: String): List<SearchHit>? {
    val root = runCatching { searchJson.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    val results = root["results"] as? JsonArray ?: return null
    return results.mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val title = item.text("title")
        val url = item.text("url")
        if (title.isBlank() || !url.startsWith("http")) return@mapNotNull null
        SearchHit(title, url, item.text("content").take(400))
    }.take(5)
}

/** Up to five hits from a SearXNG HTML results page. */
fun parseSearxHtml(html: String): List<SearchHit> {
    val hits = mutableListOf<SearchHit>()
    var from = 0
    while (hits.size < 5) {
        val start = html.indexOf("<article", from, ignoreCase = true)
        if (start < 0) break
        val end = html.indexOf("</article>", start, ignoreCase = true).takeIf { it > start } ?: break
        val block = html.substring(start, end)
        val link = if ("result" in block) firstLink(block) else null
        if (link != null && link.title.isNotBlank()) hits += SearchHit(link.title, link.url, paragraph(block, "content").take(400))
        from = end + 10
    }
    return hits
}

private fun JsonObject.text(key: String): String {
    val value = this[key] as? JsonPrimitive ?: return ""
    return htmlText(value.contentOrNull.orEmpty())
}

private data class Link(val url: String, val title: String)

private fun firstLink(block: String): Link? {
    var from = 0
    while (true) {
        val href = block.indexOf("href=\"", from)
        if (href < 0) return null
        val start = href + 6
        val end = block.indexOf('"', start).takeIf { it > start } ?: return null
        val url = htmlText(block.substring(start, end))
        val close = block.indexOf("</a>", end)
        if (url.startsWith("http") && close > end) {
            val open = block.indexOf('>', end).takeIf { it in end until close } ?: end
            return Link(url, htmlText(block.substring(open + 1, close)))
        }
        from = end + 1
    }
}

private fun paragraph(block: String, className: String): String {
    val marker = block.indexOf("class=\"$className\"")
    if (marker < 0) return ""
    val open = block.indexOf('>', marker)
    val close = if (open >= 0) block.indexOf("</p>", open) else -1
    if (open < 0 || close < 0) return ""
    return htmlText(block.substring(open + 1, close))
}

private fun htmlText(value: String): String {
    val noTags = TAG.replace(value, "")
    return noTags
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
        .replace(WHITESPACE, " ")
        .trim()
}

private val TAG = Regex("<[^>]+>")
private val WHITESPACE = Regex("\\s+")
