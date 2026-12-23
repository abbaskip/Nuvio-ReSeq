package com.nuvio.tv.data.cache

import java.util.Collections

/** A series may have thousands of episodes. Limit both title count and the sum
 * of their episode counts. Keep the most recent title usable even if it alone
 * exceeds the budget, since callers probe the cache immediately after resolution. */
internal fun <V> episodeCatalogueCache(
    titles: Int,
    episodes: Int = 2048,
    episodeCount: (V) -> Int
): MutableMap<String, V> {
    val lru = object : LinkedHashMap<String, V>(titles, 0.75f, true) {
        override fun put(key: String, value: V): V? {
            val old = super.put(key, value)
            // At most 64 titles. Recount so view removals and replacements stay correct.
            var total = values.sumOf(episodeCount)
            val iterator = values.iterator()
            while (size > 1 && (size > titles || total > episodes)) {
                total -= episodeCount(iterator.next())
                iterator.remove()
            }
            return old
        }
    }
    return Collections.synchronizedMap(lru)
}
