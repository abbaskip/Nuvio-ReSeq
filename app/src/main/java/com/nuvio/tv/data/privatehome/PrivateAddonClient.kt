package com.nuvio.tv.data.privatehome

import com.nuvio.tv.data.mapper.toDomain
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.MetaPreviewDto
import com.nuvio.tv.data.remote.dto.StreamDto
import com.nuvio.tv.data.remote.dto.MetaDto
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.CancellationException
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

/** Per-dialog transport. No shared cache, interceptors, cookies, enrichment or event dispatcher.
 * Resource lookups stay with the selected source, including when it returns no results. */
internal class PrivateAddonClient : Closeable {
    val http = OkHttpClient.Builder().build()
    private val api = Retrofit.Builder()
        .baseUrl("https://unused.invalid/")
        .client(http)
        .addConverterFactory(MoshiConverterFactory.create())
        .build().create(AddonApi::class.java)

    private fun endpoint(base: String, vararg segments: String): String {
        val url = base.toHttpUrl().newBuilder()
        segments.forEachIndexed { i, segment ->
            require(segment.isNotBlank() && segment != "." && segment != "..")
            url.addPathSegment(if (i == segments.lastIndex) "$segment.json" else segment)
        }
        return url.build().toString()
    }

    private fun <T> Response<T>.content(): T = body() ?: run {
        errorBody()?.close()
        throw IOException()
    }

    suspend fun manifest(base: String) = api.getManifest(endpoint(base, "manifest")).content().toDomain(base)

    suspend fun page(addon: Addon, catalog: CatalogDescriptor, skip: Int): List<MetaPreviewDto> {
        val segments = mutableListOf("catalog", catalog.apiType, catalog.id)
        if (skip > 0) segments.add("skip=$skip")
        val url = endpoint(addon.baseUrl, *segments.toTypedArray())
        return api.getCatalog(url).content().metas.filterNotNull().filter { !it.id.isNullOrBlank() }
    }

    suspend fun details(addon: Addon, type: String, id: String): MetaDto? {
        if (addon.resources.none { it.name == "meta" }) return null
        return api.getMeta(endpoint(addon.baseUrl, "meta", type, id)).content().meta
    }

    suspend fun streams(addon: Addon, type: String, id: String): List<StreamDto> =
        api.getStreams(endpoint(addon.baseUrl, "stream", type, id)).content().streams.orEmpty()

    override fun close() {
        // Dialog disposal runs on Main. Even closing an idle TLS socket can write
        // a close_notify packet. Use the client's worker, which outlives the dialog.
        http.dispatcher.executorService.execute {
            http.dispatcher.cancelAll()
            http.connectionPool.evictAll()
        }
    }
}

internal class PrivateStream(val label: String, val url: String, val headers: Map<String, String>)

// File hints can still identify a scene when the stream itself needs an external player.
internal fun privateFilename(streams: List<StreamDto>): String? = streams.firstNotNullOfOrNull { stream ->
    (stream.behaviorHints?.filename ?: stream.clientResolve?.filename)
        ?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() && '?' !in it }
}

internal fun playableStreams(streams: List<StreamDto>): List<PrivateStream> = streams.mapNotNull { stream ->
    val url = stream.url?.toHttpUrlOrNull() ?: return@mapNotNull null
    val headers = stream.behaviorHints?.proxyHeaders?.request.orEmpty()
    // Malformed headers must not bring down the player or turn into a logged exception.
    if (runCatching { Headers.Builder().apply { headers.forEach { (k, v) -> add(k, v) } } }.isFailure)
        return@mapNotNull null
    val label = listOfNotNull(stream.name, stream.title ?: stream.description)
        .joinToString(" · ").lineSequence().first().take(120)
    PrivateStream(label, url.toString(), headers)
}

internal suspend fun <T> privateRequest(block: suspend () -> T): T? = try {
    block()
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) {
    // Errors from the transport or a decoder can contain URLs, credentials or titles.
    null
}
