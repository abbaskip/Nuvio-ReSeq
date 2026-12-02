package com.nuvio.tv.core.playbackqueue

import com.nuvio.tv.domain.model.Stream
import java.security.MessageDigest

/** Only content-addressed files can be selected again after a queue restart. */
internal fun sourcePin(stream: Stream): SourcePin? {
    val hash = stream.getEffectiveInfoHash()?.lowercase()?.takeIf { it.matches(HEX_INFO_HASH) } ?: return null
    val index = stream.getEffectiveFileIdx()?.takeIf { it >= 0 } ?: return null
    val names = listOf(stream.addonName, stream.pluginSourceName.orEmpty())
    val provider = MessageDigest.getInstance("SHA-256").digest(names.joinToString("") { "${it.length}:$it" }.toByteArray())
        .joinToString("") { "%02x".format(it) }
    return SourcePin(provider, hash, index)
}

private val HEX_INFO_HASH = Regex("[0-9a-f]{40}|[0-9a-f]{64}")
