package com.nuvio.tv.core.usenet

import java.nio.ByteBuffer
import java.security.MessageDigest

/** This proof applies to a single, named, directly posted video. Archive members need their own locator. */
internal fun NzbDocument.queueFileFingerprint(): String? {
    val file = files.singleOrNull() ?: return null
    if (file.name.substringAfterLast('.').lowercase() !in setOf("mp4", "mkv", "webm", "m4v", "avi", "mov", "ts") ||
        file.articles.isEmpty() || file.postedBytes <= 0) return null
    val digest = MessageDigest.getInstance("SHA-256")
    fun field(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    field(file.name)
    field(file.postedBytes.toString())
    file.articles.forEach(::field)
    return digest.digest().joinToString("") { "%02x".format(it) }
}
