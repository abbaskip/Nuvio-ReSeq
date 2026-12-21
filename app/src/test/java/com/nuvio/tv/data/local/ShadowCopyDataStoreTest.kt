package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ShadowCopyDataStoreTest {
    private val key = intPreferencesKey("value")
    private val delegate = object : DataStore<Preferences> {
        override val data = MutableStateFlow(preferencesOf(key to 1))
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            transform(data.value).also { data.value = it }
    }

    @Test fun identicalEditsAfterSuccessfulBackupAvoidAnotherWrite() = runTest {
        var copies = 0
        val store = ShadowCopyDataStore(delegate, backgroundScope) { copies++; true }
        store.data.first()
        runCurrent()
        repeat(2) { store.edit { it[key] = 1 } }
        runCurrent()
        assertEquals(1, copies)
        store.edit { it[key] = 2 }
        runCurrent()
        assertEquals(2, copies)
    }

    @Test fun manyReadersAndRapidEditsCopyOnlyTheLatestCommittedState() = runTest {
        val copies = mutableListOf<Int?>()
        val store = ShadowCopyDataStore(delegate, backgroundScope) {
            copies.add(delegate.data.value[key])
            true
        }
        repeat(100) { assertEquals(1, store.data.first()[key]) }
        runCurrent()
        assertEquals(listOf(1), copies)
        for (i in 2..100) store.edit { it[key] = i }
        runCurrent()
        assertEquals(listOf(1, 100), copies)
        store.edit { it.clear() }
        runCurrent()
        assertEquals(listOf(1, 100, null), copies)
    }

    @Test fun failedCopyCanRetryOnNextReadWithoutDuplicatingSuccessfulCopies() = runTest {
        var attempts = 0
        val store = ShadowCopyDataStore(delegate, backgroundScope) { ++attempts > 1 }
        repeat(5) {
            store.data.first()
            runCurrent()
        }
        assertEquals(2, attempts)
    }
}
