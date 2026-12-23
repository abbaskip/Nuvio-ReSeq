package com.nuvio.tv.ui.screens.home

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Shared by the Home pipelines. Acquire the narrower limit first so queued
 * resume work cannot occupy all the slots needed for the first visible cards. */
internal class HomeRefreshBudget {
    private val requests = Semaphore(3)
    private val automatic = Semaphore(1)
    private val metadataSlots = Semaphore(2)
    private val pending = ConcurrentHashMap.newKeySet<Pair<Long, String>>()
    val ratings = Semaphore(16)

    fun reserve(generation: Long, key: String) = pending.add(generation to key)
    fun release(generation: Long, key: String) = pending.remove(generation to key)

    suspend fun catalog(background: Boolean, load: suspend () -> Unit) {
        if (background) automatic.withPermit { requests.withPermit { load() } }
        else requests.withPermit { load() }
    }

    suspend fun <T> metadata(load: suspend () -> T): T =
        metadataSlots.withPermit { requests.withPermit { load() } }
}

/** Publish the first answer immediately. While a commit is in progress, allow
 * only one small batch to accumulate. No slow lookup can block a ready card. */
internal suspend fun <T : Any> enrichInBatches(
    items: List<T>,
    enrich: suspend (T) -> T,
    publish: suspend (List<T>) -> Unit
): List<T> = coroutineScope {
    val next = AtomicInteger()
    val answers = Channel<Pair<Int, T>>(8)
    val result = items.toMutableList()
    repeat(minOf(2, items.size)) {
        launch(Dispatchers.IO) {
            try {
                while (true) {
                    val index = next.getAndIncrement()
                    if (index >= items.size) break
                    answers.send(index to enrich(items[index]))
                }
            } catch (error: Throwable) {
                answers.close(error)
                throw error
            }
        }
    }
    var remaining = items.size
    while (remaining > 0) {
        val batch = mutableListOf(answers.receive())
        while (batch.size < 8) batch.add(answers.tryReceive().getOrNull() ?: break)
        for ((index, item) in batch) result[index] = item
        remaining -= batch.size
        publish(batch.map { it.second })
    }
    result
}
