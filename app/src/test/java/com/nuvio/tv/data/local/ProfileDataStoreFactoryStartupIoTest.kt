package com.nuvio.tv.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import io.mockk.every
import io.mockk.mockk
import io.mockk.verifySequence
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProfileDataStoreFactoryStartupIoTest {
    @get:Rule val folder = TemporaryFolder()

    private fun withFactory(block: suspend (ProfileDataStoreFactory) -> Unit) = runBlocking {
        val context = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } returns folder.root
        }
        val factory = ProfileDataStoreFactory(context)
        try {
            block(factory)
        } finally {
            factory.clearProfile(2)
        }
    }

    @Test
    fun `get defers datastore directory and file creation until first IO access`() = withFactory { factory ->
        val store = factory.get(2, "startup")
        val dir = File(folder.root, "datastore")
        val target = File(dir, "startup_p2.preferences_pb")
        assertFalse(dir.exists())

        dir.mkdirs()
        assertTrue(store.data.first().asMap().isEmpty())

        val key = stringPreferencesKey("theme")
        store.edit { it[key] = "amoled" }
        assertTrue(target.exists())
        assertEquals("amoled", store.data.first()[key])
    }

}
