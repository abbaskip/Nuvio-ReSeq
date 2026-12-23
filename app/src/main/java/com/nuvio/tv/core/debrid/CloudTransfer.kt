package com.nuvio.tv.core.debrid

import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.remote.api.PremiumizeApi
import com.nuvio.tv.data.remote.api.TorboxApi
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
        ?: return null
    return "magnet:?xt=urn:btih:$hash"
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
