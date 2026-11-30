package com.nuvio.tv.core.tracking

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One compound file can complete several native episodes in the same player session. */
internal class PlaybackCompletions {
    private data class Target(val series: String, val episode: String?)
    private val mutex = Mutex()
    private val recent = LinkedHashMap<Long, MutableSet<Target>>()

    suspend fun record(event: TrackingScrobbleEvent, write: suspend () -> Boolean) {
        if (event.playbackId == 0L) {
            write()
            return
        }
        val episode = event.media.episode
        val target = Target(event.media.stableKey, episode?.let {
            it.tvdbId?.let { id -> "tvdb:$id" } ?: "${it.season}:${it.number}"
        })
        mutex.withLock {
            if (recent[event.playbackId]?.contains(target) == true || !write()) return
            recent.getOrPut(event.playbackId) { mutableSetOf() }.add(target)
            if (recent.size > 4) recent.remove(recent.keys.first())
        }
    }
}
