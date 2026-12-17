package com.nuvio.tv.data.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogPageRequestsTest {
    private val key = CatalogPageKey(1, "catalog/movies", null)

    @Test fun overlappingReadsShareOnlyTheSameProfileAndTypeFallback() = runTest {
        val requests = CatalogPageRequests<Int>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            requests.load(key) { calls++; release.await(); 1 }
        }
        val same = async(start = CoroutineStart.UNDISPATCHED) { requests.load(key) { ++calls } }
        assertEquals(2, requests.load(key.copy(profile = 2)) { ++calls })
        assertEquals(3, requests.load(key.copy(savedSourceType = "Movie")) { ++calls })
        release.complete(Unit)
        assertEquals(1, first.await())
        assertEquals(1, same.await())
        assertEquals(4, requests.load(key) { ++calls })
    }

    @Test fun cancellingTheFirstScreenLeavesAnotherScreenAbleToFetch() = runTest {
        val requests = CatalogPageRequests<Int>()
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            requests.load(key) { kotlinx.coroutines.awaitCancellation() }
        }
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { requests.load(key) { 7 } }
        owner.cancelAndJoin()
        assertEquals(7, waiting.await())
    }
}
