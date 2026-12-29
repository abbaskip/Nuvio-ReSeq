package com.nuvio.tv.core.streams

import java.security.MessageDigest

/** Ordering must identify a configured addon without copying its potentially credentialed URL. */
fun streamSourceKey(value: String): String = if (value.startsWith("https://") || value.startsWith("http://")) {
    "addon:" + MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
} else value

// Older and partial source lists may only rank the add-ons that returned streams.
// Place an omitted installed add-on before its next ranked neighbour. Already ranked
// add-ons, IPTV rows and temporarily unavailable sources keep their relative order.
internal fun withInstalledSlots(saved: List<String>, installedKeys: List<String>): List<String> {
    if (saved.isEmpty()) return saved
    val ranked = saved.toHashSet()
    if (installedKeys.none { it in ranked } || installedKeys.all { it in ranked }) return saved
    val before = mutableMapOf<String, List<String>>()
    val waiting = mutableListOf<String>()
    for (key in installedKeys.distinct()) {
        if (key !in ranked) {
            waiting.add(key)
        } else if (waiting.isNotEmpty()) {
            before[key] = waiting.toList()
            waiting.clear()
        }
    }
    return buildList {
        for (key in saved) {
            before[key]?.let(::addAll)
            add(key)
        }
        addAll(waiting)
    }
}
