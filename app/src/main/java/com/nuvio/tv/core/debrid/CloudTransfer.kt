package com.nuvio.tv.core.debrid

import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.remote.api.PremiumizeApi
import com.nuvio.tv.data.remote.api.TorboxApi
import com.nuvio.tv.domain.model.Stream
import kotlin.io.encoding.Base64
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject

private val btih = Regex("(?i)(?:[a-f0-9]{40}|[a-z2-7]{32})")
private val magnetHash = Regex("(?i)[?&]xt=urn:btih:([a-z0-9]+)(?:&|$)")

/** Only share the torrent identity. Playback URLs, tracker passkeys and headers may be private. */
internal fun Stream.cloudMagnet(): String? {
    val hash = getEffectiveInfoHash()?.trim()?.takeIf(btih::matches)
        ?: sequenceOf(torrentMagnetUri(), clientResolve?.magnetUri)
            .filterNotNull().map(String::trim).filter { it.startsWith("magnet:?", true) }
            .mapNotNull { magnetHash.find(it)?.groupValues?.get(1) }.firstOrNull(btih::matches)
        ?: url?.aioStreamsTorrentHash()
        ?: return null
    return "magnet:?xt=urn:btih:$hash"
}

private const val AIO_PLAYBACK = "/api/v1/debrid/playback/"
private val fileInfoBase64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)

// AIOStreams omits infoHash on debrid results. Only inspect the inline fileInfo
// field, never the store credentials, fallback key, cache ID or filename.
private fun String.aioStreamsTorrentHash(): String? {
    if (!contains(AIO_PLAYBACK)) return null
    val path = toHttpUrlOrNull()?.encodedPath ?: return null
    val parts = path.substringAfter(AIO_PLAYBACK, "").split('/', limit = 6)
    val encoded = when (parts.size) {
        5 -> parts[2] // auth / fallback / fileInfo / metadata / filename
        4 -> parts[1] // older servers omit the fallback segment
        else -> return null
    }
    if (encoded.length !in 1..8192) return null
    val info = try {
        Json.parseToJsonElement(fileInfoBase64.decode(encoded).decodeToString()) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null
    } ?: return null
    if (info["type"] != JsonPrimitive("torrent") || info["private"] == JsonPrimitive(true)) return null
    return (info["hash"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(btih::matches)
}

class CloudTransfer @Inject constructor(
    private val settings: DebridSettingsDataStore,
    private val premiumize: PremiumizeApi,
    private val torbox: TorboxApi
) {
    private val supported = listOf(DebridProviders.Premiumize, DebridProviders.Torbox)

    fun destinations(profile: Int) = settings.providerKeysForProfile(profile).map { keys ->
        supported.filter { it.visibleInUi && !keys[it.id].isNullOrBlank() }
    }

    suspend fun submit(profile: Int, stream: Stream, provider: DebridProvider): Boolean {
        val magnet = stream.cloudMagnet() ?: return false
        if (provider !in supported || !provider.visibleInUi) return false
        val key = settings.providerKeysForProfile(profile).first()[provider.id]?.trim()?.ifEmpty { null } ?: return false
        val authorization = "Bearer $key"
        return when (provider) {
            DebridProviders.Premiumize -> {
                val result = premiumize.createTransfer(authorization, magnet)
                val body = result.body()
                result.isSuccessful && body?.status == "success" && !body.id.isNullOrBlank()
            }
            DebridProviders.Torbox -> {
                val text = "text/plain".toMediaType()
                val result = torbox.createTorrent(
                    authorization, magnet.toRequestBody(text),
                    addOnlyIfCached = "false".toRequestBody(text),
                    allowZip = "false".toRequestBody(text)
                )
                val body = result.body()
                result.isSuccessful && body?.success == true && body.data?.resolvedTorrentId() != null
            }
            else -> false
        }
    }
}
