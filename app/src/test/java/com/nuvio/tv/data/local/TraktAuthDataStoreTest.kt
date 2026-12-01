package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceCodeResponseDto
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TraktAuthDataStoreTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun `starting a new device flow cannot restore credentials from the previous client`() = runTest {
        val prefs = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(files.root, "trakt.preferences_pb")
        }
        prefs.edit {
            it[stringPreferencesKey("access_token")] = "old-access"
            it[stringPreferencesKey("refresh_token")] = "old-refresh"
            it[stringPreferencesKey("device_code")] = "old-device"
        }
        val factory = mockk<ProfileDataStoreFactory> { every { get(1, "trakt_auth_store") } returns prefs }
        val profiles = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        val store = TraktAuthDataStore(factory, profiles)
        assertEquals(true, store.hadPreviousRegistration(1))
        assertEquals(TraktAuthState(), store.state.first())
        assertEquals(TraktAuthState(), store.getCurrentState())

        store.saveDeviceFlow(TraktDeviceCodeResponseDto("new-device", "CODE", "https://auth.trakt.tv/activate", 600, 5))
        assertEquals(false, store.hadPreviousRegistration(1))
        val pending = store.getCurrentState()
        assertEquals("new-device", pending.deviceCode)
        assertNull(pending.accessToken)
        assertNull(pending.refreshToken)
    }

    @Test
    fun `legacy forced daily lifetime migrates to documented lifetime`() {
        assertEquals(604_800, normalizeTraktTokenLifetimeSeconds(86_400))
    }

    @Test
    fun `returned token lifetime is preserved`() {
        assertEquals(604_800, normalizeTraktTokenLifetimeSeconds(604_800))
        assertEquals(3_600, normalizeTraktTokenLifetimeSeconds(3_600))
    }

    @Test
    fun `invalid token lifetime is preserved for immediate refresh`() {
        assertEquals(0, normalizeTraktTokenLifetimeSeconds(0))
        assertEquals(-1, normalizeTraktTokenLifetimeSeconds(-1))
    }
}
