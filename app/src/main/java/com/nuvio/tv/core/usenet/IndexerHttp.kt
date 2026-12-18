package com.nuvio.tv.core.usenet

import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024

internal fun retryAfterMs(value: String?): Long? {
    val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    text.toLongOrNull()?.let { return if (it > 0) it * 1000 else null }
    return runCatching {
        ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - System.currentTimeMillis()
    }.getOrNull()?.takeIf { it > 0 }
}

internal class IndexerResponse(val code: Int, val headers: Headers, val body: String)

internal suspend fun OkHttpClient.indexerGet(url: HttpUrl, agent: String): IndexerResponse = suspendCancellableCoroutine { continuation ->
    val call = newCall(Request.Builder().url(url).header(USER_AGENT, agent)
        .header("Cache-Control", "no-store").build())
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(IOException("Could not reach indexer"))
        }
        override fun onResponse(call: Call, response: Response) {
            try {
                val result = response.use {
                    val source = it.body?.source() ?: error("Empty indexer response")
                    source.request(MAX_RESPONSE_BYTES + 1)
                    check(source.buffer.size <= MAX_RESPONSE_BYTES) { "Indexer response is too large" }
                    IndexerResponse(it.code, it.headers, source.readByteArray().toString(Charsets.UTF_8))
                }
                if (continuation.isActive) continuation.resume(result)
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
        }
    })
}
