package com.nuvio.tv.core.sync

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.usenet.*
import com.nuvio.tv.data.local.*
import com.nuvio.tv.data.tvdb.TvdbCredentialStore
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.tv.livetv.sports.SportsGeminiCredentials
import com.nuvio.tv.livetv.sync.DriveProviderKeys
import com.nuvio.tv.livetv.sync.DriveSetupSettings
import com.nuvio.tv.livetv.tvheadend.TvheadendServerStore
import io.mockk.*
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder

class ReSeqCloudRestoreTest {
    private val temp = TemporaryFolder()
    @get:Rule val files = RuleChain.outerRule(WindowsFileSharingRule()).around(temp)

    @Test fun captureAndRestoreSourcesWithoutReplacingUnrelatedLocalPreferences() = runBlocking {
        val root = temp.newFolder()
        val dir = File(root, "datastore").apply { mkdirs() }
        for (name in listOf("live_tv", "live_tv_device")) File(dir, "$name.preferences_pb").createNewFile()
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.filesDir } returns root
        val manager = mockk<ProfileManager>()
        every { manager.activeProfileId } returns MutableStateFlow(1)
        val live = LiveTvPreferences(context, manager)
        val users = listOf(UserProfile(1, "Main", "#ffffff"))
        val profiles = mockk<ProfileDataStore>()
        every { profiles.profilesList } returns flowOf(users)
        val repo = mockk<LiveTvRepository>(relaxUnitFun = true)
        val tvdb = mockk<TvdbCredentialStore>()
        var key: String? = "example-tvdb"
        every { tvdb.read(1) } answers { key }
        every { tvdb.replaceIfUnchanged(1, any(), any()) } answers { key = arg(2) }
        val keys = mockk<DriveProviderKeys>()
        every { keys.observe(1) } returns flowOf(mapOf("mdblist" to "excluded"))
        val sources = mockk<UsenetSourceSettings>()
        val original = UsenetSourceConfiguration(
            providers = listOf(UsenetProvider(name = "News", host = "news.example.test", username = "test", password = "fixture")),
            indexers = listOf(UsenetIndexer(name = "Index", apiUrl = "https://index.example.test", apiKey = "fixture-key"))
        ).normalized()
        var config = original
        every { sources.read(1) } answers { config }
        every { sources.update(any(), 1) } answers { config = firstArg() }
        val playback = mockk<UsenetSettings>()
        every { playback.settings } returns MutableStateFlow(UsenetConfiguration())
        val player = mockk<PlayerSettingsDataStore>()
        coEvery { player.exportUsenetAutoplay(1) } returns emptyMap()
        val tvheadend = mockk<TvheadendServerStore>()
        every { tvheadend.read(1) } returns null
        val ai = mockk<SportsGeminiCredentials>()
        every { ai.backupSettings(1) } returns emptyMap()
        val debrid = mockk<DebridSettingsDataStore>()
        coEvery { debrid.exportDriveSettings(1) } returns emptyMap()
        val addons = mockk<AddonPreferences>()
        val order = """["iptv-playlist:id","builtin:watchhub"]"""
        var savedOrder: String? = order
        coEvery { addons.exportStreamSourceSelections(1, false) } answers {
            savedOrder?.let { mapOf("order" to it) }.orEmpty()
        }
        coEvery { addons.restoreCloudOrder(1, null, order) } answers { savedOrder = order }
        val setup = ReSeqCloudSetup(profiles, live, { repo },
            DriveSetupSettings(sources, playback, player, tvheadend, ai, debrid), tvdb, keys, addons)
        val playlist = PlaylistSource("id", "demo", "", xtreamServer = "https://example.test",
            xtreamUsername = "test", xtreamPassword = "fixture-xtream")
        live.updatePlaylists { listOf(playlist) }
        val saved = cloudFields(cloudDocument(setup.capture(users)))
        assertEquals(order, saved["source_order:1"])
        savedOrder = null
        assertFalse(saved.values.contains("excluded"))
        live.updatePlaylists { emptyList() }
        live.setChannelName("unrelated", "Local name")
        val preferences = live.exportForSync().toString()
        assertTrue(preferences.contains("Local name"))
        key = null
        config = UsenetSourceConfiguration()
        val fresh = setup.capture(users)
        val restore = setup.prepare(users, fresh, reconcileCloud(fresh, saved, emptyMap(), CloudChoice.MERGE))
        assertNull(key)
        restore()
        assertEquals(original, config)
        assertEquals(order, savedOrder)
        assertEquals("example-tvdb", key)
        assertEquals("fixture-xtream", live.currentPlaylists().single().xtreamPassword)
        assertTrue(live.exportForSync().toString().contains("Local name"))
        assertEquals(saved, setup.capture(users))
        verify(exactly = 1) { repo.reloadAfterSync(any()) }
    }
}
