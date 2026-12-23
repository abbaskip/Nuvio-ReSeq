package com.nuvio.tv.livetv.data

import java.util.concurrent.ConcurrentHashMap

internal class GuideTitleCache(private val classify: (String) -> Boolean) {
    @Volatile private var entries = ConcurrentHashMap<String, Boolean>()

    fun matches(title: String): Boolean {
        val current = entries
        current[title]?.let { return it }
        if (current.size >= 50_000) current.clear()
        return current.getOrPut(title) { classify(title) }
    }

    fun release(): Int {
        // An in-flight classification can finish against the old table without refilling this one.
        val previous = entries
        entries = ConcurrentHashMap()
        return previous.size
    }
}
