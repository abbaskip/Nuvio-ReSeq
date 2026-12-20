package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class IdlePreferencesStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun coldReopenKeepsHistoryAndNeverClosesUnderReadersOrWriters() = runTest {
        val file = folder.root.resolve("archive.preferences_pb")
        var opens = 0
        val store = IdlePreferencesStore(backgroundScope, idleMs = 100) { scope ->
            opens++
            PreferenceDataStoreFactory.create(scope = scope) { file }
        }
        val key = stringPreferencesKey("watch_progress_map")
        val history = (1..5_000).joinToString { "episode-$it" }
        store.edit { it[key] = history }
        val observer = launch { store.data.collect {} }
        advanceTimeBy(500)
        assertEquals(history, store.data.first()[key])
        assertEquals(1, opens)
        observer.cancelAndJoin()
        advanceTimeBy(50)
        val write = CompletableDeferred<Unit>()
        val saving = launch {
            store.edit {
                write.await()
                it[key] = it[key] + ", latest"
            }
        }
        advanceTimeBy(500)
        assertEquals(1, opens)
        write.complete(Unit)
        saving.join()
        advanceTimeBy(101)
        runCurrent()
        assertEquals("$history, latest", store.data.first()[key])
        assertEquals(2, opens)
        repeat(20) { launch { assertEquals("$history, latest", store.data.first()[key]) } }
        advanceTimeBy(50)
        assertEquals(2, opens)
    }
}
