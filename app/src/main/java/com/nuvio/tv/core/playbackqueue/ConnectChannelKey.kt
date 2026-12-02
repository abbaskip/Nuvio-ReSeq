package com.nuvio.tv.core.playbackqueue

import java.security.MessageDigest

internal fun connectChannelKey(key: String) = MessageDigest.getInstance("SHA-256")
    .digest(("reseq-channel-v1:" + key).toByteArray()).joinToString("") { "%02x".format(it) }
