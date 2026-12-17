package com.nuvio.tv.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class CatalogPageKey(val profile: Int, val url: String, val savedSourceType: String?)

/** Shares only overlapping reads. Each consumer still projects its own posters, labels and paging. */
internal class CatalogPageRequests<T> {
    private val pending = mutableMapOf<CatalogPageKey, CompletableDeferred<T>>()

    suspend fun load(key: CatalogPageKey, request: suspend () -> T): T {
        while (true) {
            val mine = CompletableDeferred<T>()
            val existing = synchronized(pending) { pending.getOrPut(key) { mine } }
            if (existing !== mine) {
                try {
                    return existing.await()
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    // The owner left its screen; this screen can issue its own request.
                    continue
                }
            }
            try {
                return request().also { mine.complete(it) }
            } catch (e: Throwable) {
                synchronized(pending) { if (pending[key] === mine) pending.remove(key) }
                mine.completeExceptionally(e)
                throw e
            } finally {
                synchronized(pending) { if (pending[key] === mine) pending.remove(key) }
            }
        }
    }
}
