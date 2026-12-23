package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class HomeRefreshBudgetTest {
    @Test fun sharedSlotsAndGenerations() = runBlocking {
        val budget = HomeRefreshBudget()
        assertTrue(budget.reserve(1, "row"))
        assertFalse(budget.reserve(1, "row"))
        assertTrue(budget.reserve(2, "row"))
        budget.release(1, "row")
        assertFalse(budget.reserve(2, "row"))
        val release = CompletableDeferred<Unit>()
        var catalogs = 0
        var metadata = 0
        coroutineScope {
            repeat(5) { launch { budget.catalog(true) { catalogs++; release.await() } } }
            repeat(5) { launch { budget.metadata { metadata++; release.await() } } }
            yield()
            assertEquals(1, catalogs)
            assertEquals(2, metadata)
            launch { budget.catalog(false) { catalogs++ } }
            yield()
            assertEquals(1, catalogs)
            release.complete(Unit)
        }
        assertEquals(6, catalogs)
        assertEquals(5, metadata)
    }

    @Test fun readyCardsDoNotWaitForSlowCardsAndOutputStaysOrdered() {
        runBlocking {
            withTimeout(5000) {
                val release = CompletableDeferred<Unit>()
                val batches = mutableListOf<List<Int>>()
                val input = (0..186).toList()
                val values = enrichInBatches(input, enrich = {
                    if (it == 0) release.await()
                    it + 1
                }, publish = { cards ->
                    batches.add(cards)
                    release.complete(Unit)
                })
                assertFalse(1 in batches.first())
                assertTrue(batches.all { it.size in 1..8 })
                assertEquals(input.map { it + 1 }, values)
                assertEquals(values, batches.flatten().sorted())
            }
        }
    }
}
