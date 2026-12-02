package com.nuvio.tv.core.playbackqueue

import com.nuvio.tv.domain.model.Stream
import java.security.MessageDigest

/** Only content-addressed files can be selected again after a queue restart. */
internal fun sourcePin(stream: Stream): SourcePin? {
    if (stream.isDirectUsenet) return null // A release GUID alone does not identify its playable file.
    stream.serverTarget?.let { target ->
        val file = target.mediaSourceId?.takeIf(::safeQueueId) ?: return null
        if (!safeQueueId(target.item.connectionId) || !safeQueueId(target.item.itemId)) return null
        return SourcePin("server:" + digest(target.item.connectionId), digest(target.item.itemId, file))
    }
    val id = stream.queueProviderId?.takeIf(::safeQueueId) ?: return null
    val release = stream.queueReleaseId?.takeIf(::safeQueueId)
    if (release != null) return SourcePin("catalog:" + digest(id), release)
    val hash = stream.getEffectiveInfoHash()?.lowercase()?.takeIf { it.matches(HEX_INFO_HASH) } ?: return null
    val index = stream.getEffectiveFileIdx()?.takeIf { it >= 0 } ?: return null
    return SourcePin("torrent:" + digest(id), hash, index)
}

private fun usenetIdentity(stream: Stream): Pair<String, String>? {
    if (!stream.isDirectUsenet || stream.usenet == null) return null
    val provider = stream.queueProviderId?.takeIf(::safeQueueId) ?: return null
    val guid = stream.queueReleaseId?.takeIf(::safeQueueId) ?: return null
    return "nntp:" + digest(provider) to digest(guid)
}

internal fun hasPinCandidate(stream: Stream) = sourcePin(stream) != null || usenetIdentity(stream) != null

internal fun SourcePin.matchesCandidate(stream: Stream): Boolean {
    val identity = usenetIdentity(stream) ?: return sourcePin(stream) == this
    return manifestFile != null && provider == identity.first && release == identity.second
}

internal suspend fun verifiedSourcePin(stream: Stream): SourcePin? {
    sourcePin(stream)?.let { return it }
    val identity = usenetIdentity(stream) ?: return null
    val file = com.nuvio.tv.core.usenet.UsenetPlayback.inspectQueueFile(stream) ?: return null
    return SourcePin(identity.first, identity.second, manifestFile = file)
}

private fun digest(vararg ids: String) = MessageDigest.getInstance("SHA-256")
    .digest(ids.joinToString("") { "${it.length}:$it" }.toByteArray()).joinToString("") { "%02x".format(it) }

private val HEX_INFO_HASH = Regex("[0-9a-f]{40}|[0-9a-f]{64}")
