package com.nuvio.tv.core.usenet

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

@Serializable
internal data class NzbIndexFile(val name: String? = null, val subject: String? = null, val filename: String? = null)

@Serializable
internal data class NzbIndexCollection(
    val id: String,
    val name: String? = null,
    val subject: String? = null,
    val title: String? = null,
    val posted: Long? = null,
    val size: Long? = null,
    val fileCount: Int? = null,
    val complete: Boolean? = null,
    val files: List<NzbIndexFile>? = null
)

@Serializable
internal data class NzbIndexPage(val content: List<NzbIndexCollection>, val page: Pagination? = null) {
    @Serializable
    data class Pagination(val number: Int, val totalPages: Int)
}

@Serializable
private data class Envelope<T>(val data: T? = null, val error: Boolean = false)

/**
 * NZBIndex accepts anonymous requests at the public API. Never forward Newznab keys or
 * provider credentials. One request at a time across all searches, including enrichment.
 */
internal class NzbIndexClient(
    private val base: HttpUrl = "https://api.nzbindex.com/api/".toHttpUrl(),
    private val spacingMs: Long = 1000,
    private val agent: () -> String = { NUVIO_USER_AGENT }
) {
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(7, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS).retryOnConnectionFailure(false).followRedirects(false).build()
    }
    private val json = Json { ignoreUnknownKeys = true }
    private class RateLimit {
        val gate = Mutex()
        var nextRequest = 0L
        var blockedUntil = 0L
    }
    private companion object {
        // Private Home shares only timing, never the query or response cache.
        val publicLimit = RateLimit()
    }
    private val limit = if (base.host == "api.nzbindex.com") publicLimit else RateLimit()
    private data class Cached(val at: Long, val body: String)
    private val cache = LinkedHashMap<HttpUrl, Cached>(16, .75f, true)
    private var cachedChars = 0

    suspend fun search(query: String, number: Int, limit: Int): NzbIndexPage =
        read(base.newBuilder().addPathSegment("search").addQueryParameter("q", query)
            .addQueryParameter("max", limit.toString()).addQueryParameter("page", number.toString()).build())

    suspend fun details(id: String): NzbIndexCollection =
        read<NzbIndexCollection>(base.newBuilder().addPathSegment("collection").addPathSegment(id).build())
            .also { check(it.id == id) }

    fun downloadUrl(id: String): String =
        base.newBuilder().addPathSegment("download").addPathSegment("$id.nzb").build().toString()

    private suspend inline fun <reified T : Any> read(url: HttpUrl): T = limit.gate.withLock {
        val cached = cache[url]
        val body = cached?.takeIf { System.currentTimeMillis() - it.at in 0L..300_000L }?.body ?: fetch(url)
        val response = json.decodeFromString<Envelope<T>>(body)
        check(!response.error)
        val data = checkNotNull(response.data)
        if (body !== cached?.body && body.length <= 512_000) {
            cachedChars -= cache.put(url, Cached(System.currentTimeMillis(), body))?.body?.length ?: 0
            cachedChars += body.length
            while (cachedChars > 2_000_000 || cache.size > 128) {
                cachedChars -= cache.remove(cache.keys.first())!!.body.length
            }
        }
        data
    }

    private suspend fun fetch(url: HttpUrl): String {
        if (limit.blockedUntil > System.currentTimeMillis()) throw IndexerCooldownException(limit.blockedUntil)
        for (attempt in 0..1) {
            delay(limit.nextRequest - System.currentTimeMillis())
            currentCoroutineContext().ensureActive()
            limit.nextRequest = System.currentTimeMillis() + spacingMs
            val response = try { http.indexerGet(url, agent()) } catch (e: IOException) {
                if (attempt == 1) throw e
                continue
            }
            val retry = retryAfterMs(response.headers["Retry-After"])
            if (response.code == 429 || (response.code >= 400 && retry != null)) {
                limit.blockedUntil = System.currentTimeMillis() + (retry ?: 60_000L)
                throw IndexerCooldownException(limit.blockedUntil)
            }
            if (response.code in 200..299) return response.body
            if (attempt == 1 || response.code !in listOf(408, 500, 502, 503, 504)) throw IndexerHttpException(response.code)
        }
        error("NZBIndex unavailable")
    }
}
