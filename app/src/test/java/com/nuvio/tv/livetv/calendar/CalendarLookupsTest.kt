package com.nuvio.tv.livetv.calendar

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CalendarLookupsTest {
    private val titles = (1..7).map { CalendarTitle("tt" + it, "Show " + it, false, null, null, it.toLong()) }

    @Test fun readyMoviesReachTheScreenWhileEpisodesAndFirstMovieAreStillLoading() = runTest {
        val episodes = CompletableDeferred<List<CalendarItem>>()
        val slow = CompletableDeferred<Unit>()
        val results = mutableListOf<CalendarLookup>()
        var active = 0
        var peak = 0
        val job = launch {
            calendarLookups({ episodes.await() }, { titles }) { title ->
                active++
                peak = maxOf(peak, active)
                try { if (title == titles.first()) slow.await(); emptyList() } finally { active-- }
            }.collect(results::add)
        }
        runCurrent()
        assertEquals(titles.drop(1), results.filterIsInstance<CalendarLookup.Release>().map { it.title })
        assertEquals(2, peak)
        episodes.complete(emptyList())
        runCurrent()
        assertEquals(CalendarLookup.Episodes(emptyList()), results.last())
        slow.complete(Unit)
        job.join()
        assertEquals(titles.first(), (results.last() as CalendarLookup.Release).title)
    }

    @Test fun readyResultsShareACheckpointAndAnOutstandingLookupDoesNotDelayThem() = runTest {
        val episodeGate = CompletableDeferred<List<CalendarItem>>()
        val batches = mutableListOf<List<CalendarLookup>>()
        val job = launch {
            calendarLookups({ episodeGate.await() }, { titles }, { emptyList() })
                .collectReadyLookups(batches::add)
        }
        runCurrent()
        assertEquals(titles, batches.flatten().filterIsInstance<CalendarLookup.Release>().map { it.title })
        assertTrue(batches.size < titles.size)
        episodeGate.complete(emptyList())
        job.join()
        assertEquals(listOf(CalendarLookup.Episodes(emptyList())), batches.last())
    }

    @Test fun leavingCancelsEpisodesAndBothMovieRequestsWithoutStartingTheRest() = runTest {
        var started = 0
        var stopped = 0
        suspend fun block(): Nothing {
            started++
            try { awaitCancellation() } finally { stopped++ }
        }
        val job = launch { calendarLookups({ block() }, { titles }, { block() }).collect() }
        runCurrent()
        assertEquals(3, started)
        job.cancelAndJoin()
        assertEquals(3, stopped)
        assertEquals(3, started)
    }
}
