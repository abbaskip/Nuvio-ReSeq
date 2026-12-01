package com.nuvio.tv.data.simkl

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.Buffer

@Serializable
class SimklDeviceTokens(
    val clientId: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long,
    val scopes: Set<String>
)

internal class SimklDeviceChallenge(val session: SimklPinSession, val privateCode: String)

/** The device code and refresh token travel only in form bodies and encrypted profile storage. */
internal class SimklDeviceGrant(
    private val engine: SimklHttpEngine,
    private val config: SimklApiConfiguration,
    private val now: () -> Long = System::currentTimeMillis
) {
    suspend fun start(): SimklDeviceChallenge {
        val reply = post("/oauth2/device", config.v2ClientId, mapOf("scope" to "media:read media:write"))
        val publicCode = reply.required("user_code")
        val uri = (reply.string("verification_uri_complete") ?: reply.required("verification_uri")).toHttpUrlOrNull()
        if (uri == null || !uri.isHttps || uri.host != "simkl.com") invalid()
        val session = SimklPinSession(publicCode, uri.toString(), expiresAt(reply),
            reply.string("interval")?.toIntOrNull()?.coerceAtLeast(1) ?: 5, usesDeviceGrant = true)
        return SimklDeviceChallenge(session, reply.required("device_code"))
    }

    suspend fun poll(privateCode: String): SimklDeviceTokens {
        val response = post("/oauth2/token", config.v2ClientId, mapOf(
            "grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "device_code" to privateCode))
        return tokens(response, config.v2ClientId)
    }

    suspend fun refresh(current: SimklDeviceTokens): SimklDeviceTokens {
        val response = post("/oauth2/token", current.clientId, mapOf(
            "grant_type" to "refresh_token", "refresh_token" to current.refreshToken))
        return tokens(response, current.clientId)
    }

    suspend fun accountId(tokens: SimklDeviceTokens): Long? {
        val client = config.forDeviceClient(tokens.clientId)
        val result = engine.execute("GET", buildSimklApiUrl(client, "/users/settings"),
            simklRequestHeaders(client, tokens.accessToken), "")
        if (result.status !in 200..299) throw SimklApiException(result.status, null, "Simkl account verification failed")
        return Json.parseToJsonElement(result.body).jsonObject["account"]?.jsonObject
            ?.string("id")?.toLongOrNull()?.takeIf { it > 0 }
    }

    private suspend fun post(path: String, clientId: String, fields: Map<String, String>): JsonObject {
        if (clientId.isBlank()) throw SimklAuthException(SimklAuthError.MISSING_CLIENT_ID)
        val form = FormBody.Builder().add("client_id", clientId)
        fields.forEach { (key, value) -> form.add(key, value) }
        val body = Buffer().also { form.build().writeTo(it) }.readUtf8()
        val headers = simklRequestHeaders(config.forDeviceClient(clientId)) + ("Content-Type" to "application/x-www-form-urlencoded")
        val result = engine.execute("POST", config.baseUrl + path, headers, body)
        val payload = runCatching { Json.parseToJsonElement(result.body).jsonObject }.getOrNull()
        if (result.status !in 200..299) {
            throw SimklApiException(result.status, payload?.string("error"), "Simkl device authorization failed")
        }
        return payload ?: invalid()
    }

    private fun tokens(reply: JsonObject, clientId: String): SimklDeviceTokens {
        val scopes = reply.required("scope").split(' ').filter(String::isNotBlank).toSet()
        if (!reply.required("token_type").equals("bearer", ignoreCase = true) || "media:write" !in scopes) invalid()
        return SimklDeviceTokens(clientId, reply.required("access_token"), reply.required("refresh_token"),
            expiresAt(reply), scopes)
    }

    private fun expiresAt(reply: JsonObject): Long {
        val seconds = reply.required("expires_in").toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() } ?: invalid()
        return now() + seconds * 1000L
    }

    private fun JsonObject.string(key: String) = get(key)?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
    private fun JsonObject.required(key: String) = string(key) ?: invalid()
    private fun invalid(): Nothing = throw SimklAuthException(SimklAuthError.INVALID_PIN_RESPONSE)
}
