package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * DataStore retains its last complete Preferences object as long as its scope lives.
 * For large stores let the file go cold between visits. Keep a stable facade for callers
 * and the shadow writer. Readers and edits lease the same delegate until they finish.
 */
internal class IdlePreferencesStore(
    private val owner: CoroutineScope,
    private val idleMs: Long = 15_000,
    private val open: (CoroutineScope) -> DataStore<Preferences>
) : DataStore<Preferences> {
    private val mutex = Mutex()
    private var delegate: DataStore<Preferences>? = null
    private var worker: Job? = null
    private var timeout: Job? = null
    private var users = 0

    override val data = flow {
        useStore { emitAll(it.data) }
    }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
        useStore { it.updateData(transform) }

    private suspend fun <T> useStore(block: suspend (DataStore<Preferences>) -> T): T {
        val store = mutex.withLock {
            owner.ensureActive()
            timeout?.cancel()
            timeout = null
            val active = delegate ?: run {
                val job = SupervisorJob(owner.coroutineContext[Job])
                try {
                    open(CoroutineScope(owner.coroutineContext + job)).also {
                        delegate = it
                        worker = job
                    }
                } catch (failure: Throwable) {
                    job.cancel()
                    throw failure
                }
            }
            users++
            active
        }
        try {
            return block(store)
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    if (--users == 0) timeout = owner.launch {
                        delay(idleMs)
                        mutex.withLock {
                            ensureActive()
                            if (users == 0) withContext(NonCancellable) {
                                // The path must leave DataStore's active-file registry before reopening.
                                worker?.cancelAndJoin()
                                worker = null
                                delegate = null
                                timeout = null
                            }
                        }
                    }
                }
            }
        }
    }
}
