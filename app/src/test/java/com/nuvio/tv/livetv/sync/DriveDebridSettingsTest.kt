package com.nuvio.tv.livetv.sync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.domain.model.DebridStreamCodecFilter
import com.nuvio.tv.domain.model.DebridStreamFeatureFilter
import com.nuvio.tv.domain.model.DebridStreamMinimumQuality
import com.nuvio.tv.domain.model.DebridStreamSortMode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DriveDebridSettingsTest {
    private val active = MutableStateFlow(1)
    private val stores = mutableMapOf<Int, MemoryStore>()
    private val manager = mockk<ProfileManager> { every { activeProfileId } returns active }
    private val factory = mockk<ProfileDataStoreFactory> {
        every { get(any(), "debrid_settings") } answers { stores.getOrPut(firstArg(), ::MemoryStore) }
    }
    private val debrid = DebridSettingsDataStore(factory, manager)

    @Test fun everyStoredSettingHasAnExplicitBackupRoute() {
        val credentials = setOf("torbox_api_key", "premiumize_api_key", "real_debrid_api_key")
        val declared = DebridSettingsDataStore::class.java.declaredFields
            .filter { it.type == Preferences.Key::class.java }
            .map { (it.apply { isAccessible = true }.get(debrid) as Preferences.Key<*>).name }.toSet()
        assertTrue(debrid.drivePreferenceKeys.keys.intersect(credentials).isEmpty())
        assertEquals(declared, debrid.drivePreferenceKeys.keys + credentials)
    }

    @Test fun singleProviderAndLegacyFiltersSurviveAnInactiveProfileRestore() = runTest {
        assertTrue(debrid.exportDriveSettings(1).isEmpty())
        debrid.setPremiumizeApiKey("private")
        debrid.setEnabled(true)
        debrid.setStreamMaxResults(27)
        debrid.setStreamSortMode(DebridStreamSortMode.SIZE_DESC)
        debrid.setStreamMinimumQuality(DebridStreamMinimumQuality.P1080)
        debrid.setStreamDolbyVisionFilter(DebridStreamFeatureFilter.EXCLUDE)
        debrid.setStreamHdrFilter(DebridStreamFeatureFilter.ONLY)
        debrid.setStreamCodecFilter(DebridStreamCodecFilter.HEVC)
        val source = debrid.settings.first()
        val fields = debrid.exportDriveSettings(1)
        assertFalse(fields.toString().contains("private"))
        debrid.prepareDriveRestore(2, fields).invoke()
        assertEquals(source, debrid.settings.first())
        active.value = 2
        assertFalse(debrid.settings.first().canResolvePlayableLinks)
        debrid.setProviderApiKey("torbox", "other", 2, expected = "")
        debrid.setProviderApiKey("premiumize", "another", 2, expected = "")
        val restored = debrid.settings.first()
        assertTrue(restored.canResolvePlayableLinks)
        assertEquals(listOf("premiumize"), restored.activeResolverServices.map { it.provider.id })
        assertEquals(source.streamPreferences, restored.streamPreferences)
        assertEquals(fields, debrid.exportDriveSettings(2))
    }

    @Test fun missingFieldsPreserveLocalValuesAndExplicitClearsOnlyRemoveTheTarget() = runTest {
        debrid.setTorboxApiKey("local-only")
        debrid.setStreamTemplates("name", "description")
        debrid.setResolverPriority(listOf("premiumize", "torbox"))
        debrid.setEnabled(true)
        val before = debrid.settings.first()
        debrid.prepareDriveRestore(1, emptyMap()).invoke()
        assertEquals(before, debrid.settings.first())
        debrid.prepareDriveRestore(1, mapOf("resolver_priority" to "", "debrid_stream_name_template" to "\"\"")).invoke()
        assertEquals(before.copy(resolverPriority = emptyList(), streamNameTemplate = ""), debrid.settings.first())
        val fields = debrid.exportDriveSettings(1)
        assertFalse("resolver_priority" in fields)
        assertFalse(fields.toString().contains("local-only"))
    }

    @Test fun rejectedInputCannotPartiallyWriteSettingsCredentialsOrP2P() = runTest {
        debrid.setTorboxApiKey("unchanged")
        val before = debrid.settings.first()
        val invalid = listOf(
            "resolver_priority" to "\"torbox,torbox\"",
            "resolver_priority" to "\"unknown\"",
            "torbox_api_key" to "\"replacement\"",
            "p2p_enabled" to "true",
            "cloud_library_enabled" to "\"true\"",
            "instant_playback_preparation_limit" to "99",
            "stream_max_results" to "-1",
            "stream_preferences" to "\"{\\\"sortCriteria\\\":[{\\\"key\\\":\\\"INVALID\\\"}]}\"",
            "stream_codec_filter" to "\"INVALID\"",
            "debrid_stream_name_template" to "null"
        )
        for (field in invalid) {
            val result = runCatching { debrid.prepareDriveRestore(1, mapOf("debrid_enabled" to "true", field)).invoke() }
            assertTrue(field.first, result.isFailure)
            assertEquals(before, debrid.settings.first())
        }
        stores.getValue(1).edit { it[stringPreferencesKey("unclassified_key")] = "secret" }
        assertFalse(debrid.exportDriveSettings(1).toString().contains("secret"))
    }

    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            transform(data.value).also { data.value = it }
    }
}
