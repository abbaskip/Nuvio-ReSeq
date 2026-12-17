package com.nuvio.tv.data.repository

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class TraktWatchedPagesTest {
    @org.junit.Test fun historyPrefetchSkipsOnlyFullyWatchedShowsAndDeduplicatesTheRest() {
        val shows = listOf("complete", "rewatched", "current", "current", "")
        org.junit.Assert.assertEquals(listOf("rewatched", "current"), traktHistoryMappingPrefetchIds(shows, setOf("complete")))
        org.junit.Assert.assertEquals(listOf("complete", "rewatched", "current"), traktHistoryMappingPrefetchIds(shows, emptySet()))
    }

    @Test fun parallelPagesRetainHistoryOrderAndBoundConcurrentRequests() = runTest {
        var active = 0
        var peak = 0
        val result = fetchTraktWatchedPages(10) { page ->
            active++
            peak = maxOf(peak, active)
            delay((9 - page) * 10L)
            active--
            listOf(page) to 8
        }
        assertEquals((1..8).toList(), result)
        assertEquals(4, peak)
    }

    @Test fun aFailedOrChangingPageKeepsTheOldSnapshot() = runTest {
        assertNull(fetchTraktWatchedPages(5) { if (it == 2) null else listOf(it) to 3 })
        assertNull(fetchTraktWatchedPages(5) { listOf(it) to if (it == 1) 3 else 4 })
        assertNull(fetchTraktWatchedPages(5) { listOf(it) to 6 })
    }

    @Test fun headerlessHistoryReadsEvenAfterAShortPage() = runTest {
        val result = fetchTraktWatchedPages(5) { (if (it < 4) listOf(it) else emptyList()) to null }
        assertEquals(listOf(1, 2, 3), result)
    }
}
