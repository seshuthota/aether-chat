package dev.aether.chatapp.core.models.hf

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

open class HfException(message: String) : IOException(message)

/** 401/403: the model needs a license accepted on huggingface.co plus a token. */
class HfAuthException(message: String) : HfException(message)

/** What the Hub reads from a repository's GGUF (`expand[]=gguf`): enough to judge it before a download. */
@Serializable
data class HfGguf(
    val total: Long? = null,
    val architecture: String? = null,
    @SerialName("context_length") val contextLength: Int? = null,
    @SerialName("chat_template") val chatTemplate: String? = null,
)

@Serializable
data class HfCardData(
    @SerialName("base_model") val baseModel: JsonElement = JsonNull,
) {
    /** The model this one was converted from; a list names the first. */
    val base: String?
        get() = when (val b = baseModel) {
            is JsonPrimitive -> b.contentOrNull
            is JsonArray -> (b.firstOrNull() as? JsonPrimitive)?.contentOrNull
            else -> null
        }
}

@Serializable
data class HfModel(
    val id: String,
    val downloads: Long = 0,
    val likes: Long = 0,
    val gated: JsonElement = JsonNull,
    val sha: String? = null,
    val gguf: HfGguf? = null,
    /** ISO-8601, as the Hub sends it. */
    val lastModified: String? = null,
) {
    val isGated: Boolean
        get() = gated !is JsonNull && (gated !is JsonPrimitive || gated.content != "false")

    /** "unsloth" of "unsloth/gemma-4-E4B-it-GGUF". */
    val author: String get() = id.substringBefore('/', "")

    /** "gemma-4-E4B-it-GGUF" of "unsloth/gemma-4-E4B-it-GGUF". */
    val name: String get() = id.substringAfter('/')
}

/** How search results are ordered. [RELEVANCE] leaves it to the Hub (trending first). */
enum class HfSort(val label: String, internal val param: String?) {
    RELEVANCE("Relevant", null),
    DOWNLOADS("Downloads", "downloads"),
    LIKES("Likes", "likes"),
    UPDATED("Recent", "lastModified"),
}

/** One page of search results; [next] fetches the page after it, null at the end. */
data class HfSearchPage(val models: List<HfModel>, val next: HttpUrl?)

@Serializable
data class HfRepo(
    val id: String,
    val sha: String,
    val gated: JsonElement = JsonNull,
    val private: Boolean = false,
    val downloads: Long = 0,
    val likes: Long = 0,
    val gguf: HfGguf? = null,
    val cardData: HfCardData? = null,
) {
    val isGated: Boolean
        get() = gated !is JsonNull && (gated !is JsonPrimitive || gated.content != "false")
}

@Serializable
data class HfLfs(val oid: String, val size: Long = 0)

@Serializable
data class HfTreeEntry(
    val type: String,
    val path: String,
    val size: Long = 0,
    val oid: String? = null,
    val lfs: HfLfs? = null,
)

/** One downloadable GGUF file. [sha256] is the LFS oid when the file is LFS. */
data class HfFile(
    val path: String,
    val sizeBytes: Long,
    val sha256: String?,
) {
    val fileName: String get() = path.substringAfterLast('/')
    val isMultipart: Boolean get() = MULTIPART.containsMatchIn(fileName)
    val quantization: String?
        get() = QUANT.find(fileName)?.groupValues?.get(1)?.uppercase()

    companion object {
        private val MULTIPART = Regex("""-\d{5}-of-\d{5}\.gguf$""")
        private val QUANT = Regex("""-(q\d(?:_[a-z0-9]+)*|f16|f32|bf16)\.gguf$""", RegexOption.IGNORE_CASE)

        /**
         * The main text GGUFs: no split files, no multimodal projector and no
         * multi-token-prediction heads. The engine loads one file and is text
         * only (PLAN.md 7.3).
         */
        fun fromTree(entries: List<HfTreeEntry>): List<HfFile> =
            entries.asSequence()
                .filter { it.type == "file" }
                .filter { it.path.endsWith(".gguf", ignoreCase = true) }
                .map { HfFile(it.path, it.size, it.lfs?.oid) }
                .filter { !it.isMultipart }
                .filter { file ->
                    val name = file.fileName.lowercase()
                    !name.startsWith("mmproj") && !name.startsWith("mtp-") && "-mmproj" !in name
                }
                .sortedBy { it.sizeBytes }
                .toList()
    }
}

/**
 * The public Hugging Face API. No SDK: a few GETs and a resolve URL (PLAN.md
 * 7.3). [token] is called for every request and only sent to [baseUrl]'s
 * host; OkHttp drops it when the resolve URL redirects to the CDN.
 */
class HuggingFaceClient(
    private val client: OkHttpClient,
    private val baseUrl: HttpUrl = "https://huggingface.co".toHttpUrl(),
    private val token: () -> String? = { null },
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Searches chat GGUF repositories, a page at a time. An empty [query]
     * lists them all, which in [HfSort.RELEVANCE] order is what is trending.
     */
    suspend fun search(query: String, sort: HfSort = HfSort.RELEVANCE, limit: Int = 30): HfSearchPage =
        withContext(Dispatchers.IO) {
            val url = baseUrl.newBuilder()
                .addPathSegment("api")
                .addPathSegment("models")
                .apply { if (query.isNotBlank()) addQueryParameter("search", query.trim()) }
                .addQueryParameter("filter", "gguf,conversational")
                .apply {
                    sort.param?.let {
                        addQueryParameter("sort", it)
                        addQueryParameter("direction", "-1")
                    }
                }
                .addQueryParameter("limit", limit.toString())
                // With expand the Hub returns only the fields named.
                .apply { SEARCH_FIELDS.forEach { addQueryParameter("expand[]", it) } }
                .build()
            searchPage(url)
        }

    /** The page after one [search] returned: [HfSearchPage.next]. */
    suspend fun searchPage(url: HttpUrl): HfSearchPage = withContext(Dispatchers.IO) {
        require(url.host == baseUrl.host) { "Not a Hugging Face URL: $url" }
        val (body, link) = getWithLink(url)
        HfSearchPage(json.decodeFromString(body), nextLink(link))
    }

    suspend fun repoInfo(repo: String): HfRepo = withContext(Dispatchers.IO) {
        val url = repoBuilder(repo)
            .apply {
                listOf("sha", "gated", "private", "downloads", "likes", "gguf", "cardData")
                    .forEach { addQueryParameter("expand[]", it) }
            }
            .build()
        json.decodeFromString(get(url))
    }

    suspend fun tree(repo: String, revision: String = "main"): List<HfTreeEntry> = withContext(Dispatchers.IO) {
        val url = repoBuilder(repo)
            .addPathSegment("tree")
            .addPathSegment(revision)
            .addQueryParameter("recursive", "true")
            .build()
        json.decodeFromString(get(url))
    }

    suspend fun ggufFiles(repo: String, revision: String? = null): List<HfFile> = withContext(Dispatchers.IO) {
        val rev = revision ?: repoInfo(repo).sha
        HfFile.fromTree(tree(repo, rev))
    }

    /** Every GGUF variant of a repository, split ones included (shown, not offered). */
    suspend fun variants(repo: String, revision: String): List<GgufVariant> = withContext(Dispatchers.IO) {
        GgufVariant.fromTree(tree(repo, revision))
    }

    fun downloadUrl(repo: String, revision: String, path: String): HttpUrl {
        val builder = baseUrl.newBuilder()
        repo.split('/').forEach { builder.addPathSegment(it) }
        builder
            .addPathSegment("resolve")
            .addPathSegment(revision)
        path.split('/').forEach { builder.addPathSegment(it) }
        return builder.build()
    }

    private fun repoBuilder(repo: String): HttpUrl.Builder {
        val builder = baseUrl.newBuilder().addPathSegment("api").addPathSegment("models")
        repo.split('/').forEach { builder.addPathSegment(it) }
        return builder
    }

    private fun get(url: HttpUrl): String = getWithLink(url).first

    /** The body and the `Link` header, which carries the next page of a listing. */
    private fun getWithLink(url: HttpUrl): Pair<String, String?> {
        val request = Request.Builder()
            .url(url)
            .apply {
                val current = token()
                if (!current.isNullOrBlank() && url.host == baseUrl.host) {
                    header("Authorization", "Bearer $current")
                }
            }
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.code == 401 || response.code == 403) {
                throw HfAuthException(
                    "This model needs you to accept its license on huggingface.co and add a token.",
                )
            }
            if (!response.isSuccessful) {
                throw HfException("Hugging Face returned HTTP ${response.code}${body.take(200).let { if (it.isBlank()) "" else ": $it" }}")
            }
            return body to response.header("Link")
        }
    }

    /** `<https://…&cursor=…>; rel="next"` → that URL, kept on the Hub's host. */
    private fun nextLink(header: String?): HttpUrl? {
        val part = header?.split(',')?.firstOrNull { "rel=\"next\"" in it } ?: return null
        val raw = part.substringAfter('<', "").substringBefore('>', "")
        val url = raw.toHttpUrlOrNull() ?: return null
        // The Hub names its public host; keep tests and mirrors on the configured one.
        return url.newBuilder().scheme(baseUrl.scheme).host(baseUrl.host).port(baseUrl.port).build()
    }

    private companion object {
        val SEARCH_FIELDS = listOf("downloads", "likes", "gated", "gguf", "lastModified")
    }
}
