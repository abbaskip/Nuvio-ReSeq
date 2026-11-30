package com.nuvio.tv.core.tracking

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackCompletionsTest {
    private fun event(part: Long, playback: Long = 1) = TrackingScrobbleEvent(
        media = TrackingMediaReference(kind = TrackingMediaKind.SHOW, title = "Fixture",
            ids = TrackingExternalIds(imdb = "tt1234567"), episode = TrackingEpisode(1, 2, tvdbId = part)),
        progressPercent = 95.0, playbackId = playback
    )

    @Test fun `concurrent stop events write once per canonical episode and playback`() = runTest {
        val completions = PlaybackCompletions()
        val writes = mutableListOf<Long>()
        coroutineScope {
            for (part in listOf(10L, 10L, 11L, 10L)) launch {
                completions.record(event(part)) { yield(); writes.add(part); true }
            }
        }
        assertEquals(listOf(10L, 11L), writes.sorted())
        completions.record(event(10, playback = 2)) { writes.add(10); true }
        assertEquals(3, writes.size)
    }

    @Test fun `a failed write may retry and unknown playback IDs do not merge separate watches`() = runTest {
        val completions = PlaybackCompletions()
        var calls = 0
        completions.record(event(10)) { calls++; false }
        completions.record(event(10)) { calls++; true }
        completions.record(event(10)) { calls++; true }
        repeat(2) { completions.record(event(10, playback = 0)) { calls++; true } }
        assertEquals(4, calls)
    }
}
