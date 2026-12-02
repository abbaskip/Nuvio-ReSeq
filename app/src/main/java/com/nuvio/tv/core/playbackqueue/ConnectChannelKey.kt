package com.nuvio.tv.core.playbackqueue

import com.nuvio.tv.livetv.model.LiveChannel
import java.security.MessageDigest

internal fun connectChannelKey(key: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(("reseq-channel-v1:" + key).toByteArray())
    val digits = "0123456789abcdef"
    return buildString(digest.size * 2) {
        for (byte in digest) {
            val n = byte.toInt() and 255
            append(digits[n ushr 4])
            append(digits[n and 15])
        }
    }
}

/** The wire key never contains a playlist URL. Ambiguous channel keys cannot be tuned remotely. */
internal class ConnectChannelIndex {
    private var source: List<LiveChannel>? = null
    private var channels: Map<String, LiveChannel?> = emptyMap()

    @Synchronized fun prepare(current: List<LiveChannel>) {
        if (source === current) return
        val index = HashMap<String, LiveChannel?>(current.size)
        for (channel in current) {
            val key = connectChannelKey(channel.key)
            index[key] = if (index.containsKey(key)) null else channel
        }
        channels = index
        source = current
    }

    @Synchronized fun find(current: List<LiveChannel>, key: String): LiveChannel? {
        prepare(current)
        return channels[key]
    }
}
