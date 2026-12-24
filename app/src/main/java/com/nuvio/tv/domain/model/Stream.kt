package com.nuvio.tv.domain.model

import androidx.compose.runtime.Immutable
import com.nuvio.tv.core.usenet.UsenetReleaseLabels
import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/**
 * Represents a stream source from a Stremio addon
 */
@Immutable
data class Stream(
    val name: String?,
    val title: String?,
    val description: String?,
    val url: String?,
    val ytId: String?,
    val infoHash: String?,
    val fileIdx: Int?,
    val externalUrl: String?,
    val behaviorHints: StreamBehaviorHints?,
    val addonName: String,
    val addonLogo: String?,
    val sources: List<String>? = null,
    val quality: String? = null,
    val qualityValue: Int = -1,
    val clientResolve: StreamClientResolve? = null,
    val debridCacheStatus: StreamDebridCacheStatus? = null,
    val badges: List<StreamBadge> = emptyList(),
    val subtitles: List<Subtitle> = emptyList(),
    val serverTarget: ServerPlaybackTarget? = null,
    val pluginSourceName: String? = null,
    val iptvPlaylistId: String? = null,
    @Transient val usenet: UsenetSource? = null,
    /** True when [url] was produced by Nuvio's own debrid resolver, not returned by the add-on. */
    val debridResolved: Boolean = false,
    val isDirectUsenet: Boolean = false,
    val declaredType: String? = null,
    val queueProviderId: String? = null,
    val queueReleaseId: String? = null,
    val sourceAppPackage: String? = null,
    @Transient val addonMetadata: AddonStreamMetadata? = null,
    @Transient val originalText: OriginalStreamText? = null
) {
    /** Raw search hits require a deliberate choice, including when Direct Usenet autoplay is enabled. */
    val isNzbIndex: Boolean get() = isDirectUsenet && queueProviderId == com.nuvio.tv.core.usenet.NzbIndex.SOURCE_KEY

    /**
     * Returns the primary stream source URL
     */
    fun getStreamUrl(): String? =
        listOfNotNull(url, externalUrl)
            .firstOrNull { !it.isMagnetLink() && !it.isTorrentUrl() }

    fun torrentMagnetUri(): String? =
        listOfNotNull(url, externalUrl)
            .firstOrNull { it.isMagnetLink() }

    /**
     * Returns true if this is a torrent-only stream (no HTTP URL available).
     * When both infoHash and url are present (e.g. debrid cached torrents),
     * the HTTP url is preferred and this returns false.
     */
    fun isTorrent(): Boolean =
        !isDirectDebrid() &&
            getStreamUrl().isNullOrBlank() &&
            (!infoHash.isNullOrBlank() || !torrentMagnetUri().isNullOrBlank() || hasTorrentUrl())

    fun needsLocalDebridResolve(): Boolean =
        isTorrent() && getStreamUrl().isNullOrBlank()

    fun getEffectiveInfoHash(): String? =
        infoHash?.takeIf { it.isNotBlank() }
            ?: clientResolve?.infoHash?.takeIf { it.isNotBlank() }
            ?: url?.let { extractInfoHashFromTorrentUrl(it) ?: extractInfoHashFromMagnetLink(it) }
            ?: externalUrl?.let { extractInfoHashFromTorrentUrl(it) ?: extractInfoHashFromMagnetLink(it) }

    fun getEffectiveFileIdx(): Int? =
        fileIdx ?: clientResolve?.fileIdx
            ?: url?.let { extractFileIdxFromTorrentUrl(it) } ?: externalUrl?.let { extractFileIdxFromTorrentUrl(it) }

    private fun String.isTorrentUrl(): Boolean =
        this.trimStart().startsWith("torrent:", ignoreCase = true)

    private fun hasTorrentUrl(): Boolean =
        url?.isTorrentUrl() == true || externalUrl?.isTorrentUrl() == true

    private fun extractInfoHashFromTorrentUrl(url: String): String? {
        if (!url.startsWith("torrent:", ignoreCase = true)) return null
        val clean = url.substringAfter("torrent://").substringAfter("torrent:")
            .substringBefore('?')
            .trimEnd('/')
        val hash = clean.substringBefore('/')
        return hash.takeIf { it.length == 40 || it.length == 32 }
    }

    private fun extractInfoHashFromMagnetLink(url: String): String? {
        if (!url.startsWith("magnet:", ignoreCase = true)) return null
        val btih = url.substringAfter("urn:btih:", "")
        if (btih.isBlank()) return null
        val hash = btih.substringBefore('&').substringBefore('?')
        return hash.takeIf { it.length == 40 || it.length == 32 }
    }

    private fun extractFileIdxFromTorrentUrl(url: String): Int? {
        if (!url.startsWith("torrent:", ignoreCase = true)) return null
        val clean = url.substringAfter("torrent://").substringAfter("torrent:")
            .substringBefore('?')
            .trimEnd('/')
        val idxStr = clean.substringAfter('/', "").substringBefore('/')
        return idxStr.toIntOrNull()
    }

    fun isDirectDebrid(): Boolean {
        val resolve = clientResolve ?: return false
        return resolve.type.equals("debrid", ignoreCase = true) &&
            DebridProviders.isSupported(resolve.service) &&
            resolve.isCached == true
    }

    /**
     * Returns true if this is a YouTube stream
     */
    fun isYouTube(): Boolean = ytId != null

    /**
     * Returns the YouTube video id when [ytId] is the only way to play this stream,
     * so the video has to be resolved on the device before playback.
     */
    fun youTubeIdToResolve(): String? =
        ytId?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.takeIf { getStreamUrl() == null && !isTorrent() && !isDirectDebrid() }

    /**
     * Returns true if this is an external URL (opens in browser)
     */
    fun isExternal(): Boolean = externalUrl != null && url == null && !externalUrl.isMagnetLink()

    /**
     * Returns a display name for the stream, or null when no field is usable.
     * UI call sites should substitute a localized fallback (R.string.stream_unknown).
     */
    fun getDisplayNameOrNull(): String? = name ?: title ?: description

    /**
     * Returns a display name for the stream
     */
    fun getDisplayName(): String = getDisplayNameOrNull() ?: "Unknown Stream"

    /**
     * Returns a display description for the stream
     */
    fun getDisplayDescription(): String? = description ?: title ?: usenetFilenameDescription()

    /** Add-on supplied labels take precedence. Only parse the filename supplied for display. */
    internal fun usenetFilenameDescription(): String? {
        if (usenet == null || !description.isNullOrBlank() || !title.isNullOrBlank()) return null
        val filename = behaviorHints?.filename?.takeIf { it.isNotBlank() } ?: return null
        return UsenetReleaseLabels.parse(filename).description()
    }

    /**
     * Returns a stable key for use in LazyColumn/LazyRow.
     * Incorporates all content-identifying fields so the key doesn't change
     * when the list recomposes or items shift position. The [occurrence] parameter
     * disambiguates genuine duplicates (same addon+url+name+title).
     */
    fun stableKey(occurrence: Int = 0): String = buildString {
        append(addonName)
        append('\u0000')
        append(url ?: infoHash ?: clientResolve?.infoHash ?: ytId ?: externalUrl ?: serverTarget?.key() ?: usenet?.identity ?: "")
        append('\u0000')
        append(getEffectiveFileIdx() ?: "")
        append('\u0000')
        append(name ?: "")
        append('\u0000')
        append(title ?: "")
        append('\u0000')
        append(description ?: "")
        append('\u0000')
        append(quality ?: "")
        append('\u0000')
        append(sources.orEmpty().joinToString("|"))
        append('\u0000')
        append(occurrence)
    }
}

/** Provider URLs can contain credentials. Keep only the digest in UI keys and diagnostics. */
data class UsenetSource(val nzbUrl: String, val servers: List<String>, val filters: List<String>,
    val season: Int? = null, val episode: Int? = null,
    val publishedAt: Long? = null, val allowPrivateNetwork: Boolean? = null) {
    val identity by lazy {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        for (field in listOf(nzbUrl) + servers + filters) {
            digest.update(field.toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }
    override fun toString() = "UsenetSource(redacted)"
}

@Immutable
@Serializable
data class StreamBadge(
    val name: String,
    val imageURL: String = "",
    val tagColor: String = "",
    val tagStyle: String = "",
    val textColor: String = "",
    val borderColor: String = ""
)

@Immutable
data class OriginalStreamText(val name: String?, val description: String?)

/** Display fields only. Add-on metadata must never select a resolver or assert a cache hit. */
@Immutable
data class AddonStreamMetadata(
    val addon: String?,
    val filename: String?,
    val folderName: String?,
    val size: Long?,
    val folderSize: Long?,
    val indexer: String?,
    val bitrate: Long?,
    val parsed: StreamClientResolveParsed
)

@Immutable
data class StreamDebridCacheStatus(
    val providerId: String,
    val providerName: String,
    val state: StreamDebridCacheState,
    val cachedName: String? = null,
    val cachedSize: Long? = null,
    /** Snapshot per provider so playback can skip misses and try both hits without rechecking. */
    val providerStates: Map<String, StreamDebridCacheState> = emptyMap()
)

enum class StreamDebridCacheState {
    CHECKING,
    CACHED,
    NOT_CACHED,
    UNKNOWN
}

const val AUDIO_DELAY_MIN_MS = -60000
const val AUDIO_DELAY_MAX_MS = 60000

/** Normalizes a `behaviorHints.audioDelayMs` value: whole ms, NaN/Infinity dropped, clamped to ±60 s. */
fun Number?.toStreamAudioDelayMs(): Int? =
    this?.toDouble()
        ?.takeIf { it.isFinite() }
        ?.roundToInt()
        ?.coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS)

/** Normalizes a `behaviorHints.audioDelayLanguage` value: trimmed language code, blank or oversized values dropped. */
fun String?.toStreamAudioDelayLanguage(): String? =
    this?.trim()?.takeIf { it.isNotEmpty() && it.length <= 35 }

/**
 * Normalizes `behaviorHints.clearKeys` to `kid:key,kid:key` in lowercase hex. Accepts a `{kid: key}`
 * object, a `[{kid, k}]` array or a `kid:key,kid:key` string; each side is hex (UUID dashes allowed)
 * or base64/base64url and must be 16 bytes. Invalid pairs are dropped, null when none is left.
 */
fun Any?.toStreamClearKeys(): String? {
    val pairs: List<Pair<Any?, Any?>> = when (this) {
        is String -> split(',', ';').map { it.substringBefore(':', "") to it.substringAfter(':', "") }
        is Map<*, *> -> entries.map { it.key to it.value }
        is Iterable<*> -> mapNotNull { entry -> (entry as? Map<*, *>)?.let { it["kid"] to it["k"] } }
        else -> return null
    }
    return pairs
        .mapNotNull { (kid, key) -> clearKeyHex(kid)?.let { k -> clearKeyHex(key)?.let { v -> "$k:$v" } } }
        .distinct()
        .joinToString(",")
        .ifEmpty { null }
}

private val clearKeyBase64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)

private fun clearKeyHex(value: Any?): String? {
    val text = (value as? String)?.trim().orEmpty()
    val hex = text.replace("-", "")
    if (hex.length == 32 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return hex.lowercase()
    val bytes = runCatching { clearKeyBase64.decode(text.replace('+', '-').replace('/', '_')) }.getOrNull()
    return bytes?.takeIf { it.size == 16 }?.joinToString("") { "%02x".format(it) }
}

@Immutable
data class StreamBehaviorHints(
    val notWebReady: Boolean?,
    val bingeGroup: String?,
    val countryWhitelist: List<String>?,
    val proxyHeaders: ProxyHeaders?,
    val videoHash: String? = null,
    val videoSize: Long? = null,
    val filename: String? = null,
    // Extra audio delay for this stream (ms, >0 = audio later), added on top of the user's/device delay.
    val audioDelayMs: Int? = null,
    // When set, audioDelayMs only applies to audio and embedded subtitle tracks in this language.
    val audioDelayLanguage: String? = null,
    // ClearKey DRM pairs as `kid:key,kid:key` (hex), see [toStreamClearKeys]. Secret: never log them.
    val clearKeys: String? = null
)

@Immutable
data class StreamClientResolve(
    val type: String?,
    val infoHash: String?,
    val fileIdx: Int?,
    val magnetUri: String?,
    val sources: List<String>?,
    val torrentName: String?,
    val filename: String?,
    val mediaType: String?,
    val mediaId: String?,
    val mediaOnlyId: String?,
    val title: String?,
    val season: Int?,
    val episode: Int?,
    val service: String?,
    val serviceIndex: Int?,
    val serviceExtension: String?,
    val isCached: Boolean?,
    val stream: StreamClientResolveStream? = null
)

@Immutable
data class StreamClientResolveStream(
    val raw: StreamClientResolveRaw?
)

@Immutable
data class StreamClientResolveRaw(
    val torrentName: String?,
    val filename: String?,
    val size: Long?,
    val folderSize: Long?,
    val tracker: String?,
    val indexer: String?,
    val network: String?,
    val parsed: StreamClientResolveParsed?
)

@Immutable
data class StreamClientResolveParsed(
    val rawTitle: String?,
    val parsedTitle: String?,
    val year: Int?,
    val resolution: String?,
    val seasons: List<Int>?,
    val episodes: List<Int>?,
    val quality: String?,
    val hdr: List<String>?,
    val codec: String?,
    val audio: List<String>?,
    val channels: List<String>?,
    val languages: List<String>?,
    val group: String?,
    val network: String?,
    val edition: String?,
    val duration: Long?,
    val bitDepth: String?,
    val extended: Boolean?,
    val theatrical: Boolean?,
    val remastered: Boolean?,
    val unrated: Boolean?
)

@Immutable
data class ProxyHeaders(
    val request: Map<String, String>?,
    val response: Map<String, String>?
)

/**
 * Represents streams grouped by addon source
 */
@Immutable
data class AddonStreams(
    val addonName: String,
    val addonLogo: String?,
    val streams: List<Stream>
)

private fun String?.isMagnetLink(): Boolean =
    this?.trimStart()?.startsWith("magnet:", ignoreCase = true) == true
