package com.nuvio.tv.core.gemini

import com.nuvio.tv.core.network.consumeCancellableResponse
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal const val GEMINI_MODEL = "gemini-3.5-flash-lite"

@Singleton
class GeminiTransport @Inject constructor() {
    private val http = OkHttpClient.Builder().callTimeout(45, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false).build()

    internal suspend fun request(payload: JsonObject, key: String, onQuota: (GeminiQuota) -> Unit = {}): String {
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent")
            .header("x-goog-api-key", key).post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        return http.newCall(request).consumeCancellableResponse { response ->
            if (response.code == 429) {
                val details = response.peekBody(16_384).use { it.string() }
                val quota = GeminiQuota.parse(response.header("Retry-After"), System.currentTimeMillis(), details)
                onQuota(quota)
                throw IOException(quota.message)
            }
            if (!response.isSuccessful) throw IOException(when (response.code) {
                400, 401, 403 -> "Gemini rejected this key or account access. Check Google AI Studio."
                404 -> "Google AI Studio reports that $GEMINI_MODEL is unavailable for this project (HTTP 404)."
                503 -> "Gemini is temporarily unavailable (HTTP 503). Try again shortly."
                else -> "Gemini lookup failed (HTTP ${response.code})."
            })
            response.body?.string() ?: throw IOException("Gemini returned no answer.")
        }
    }
}
