package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.streams.streamSourceKey
import com.nuvio.tv.domain.model.UserProfile
import io.mockk.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class StreamSourcePreferencesTest {
    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(data.value).also { data.value = it }
    }
    private val stores = mutableMapOf<Pair<Int, String>, MemoryStore>()
    private val active = MutableStateFlow(1)
    private val profiles = MutableStateFlow(listOf(UserProfile(1, "Primary", "#000000"), UserProfile(2, "Other", "#000000")))
    private val manager = mockk<ProfileManager>()
    init {
        every { manager.activeProfileId } returns active
        every { manager.profiles } returns profiles
        every { manager.activeProfile } answers { profiles.value.firstOrNull { it.id == active.value } }
    }
    private val factory = mockk<ProfileDataStoreFactory> { every { get(any(), any()) } answers { stores.getOrPut(firstArg<Int>() to secondArg<String>(), ::MemoryStore) } }
    private fun store() = AddonPreferences(factory, manager)

    @Test fun cloudMixedOrderSurvivesPartialAndReversedRefreshWithoutInstallingPlaceholders() = runTest {
        val prefs = store()
        val a = "https://addons.example.test/one?token=fixture"
        val b = "https://addons.example.test/two"
        val iptv = "iptv-playlist:one"
        val apps = com.nuvio.tv.launcher.WatchHub.KEY
        val expected = listOf(iptv, b, com.nuvio.tv.core.usenet.BuiltInUsenetService.SOURCE_KEY,
            "iptv-playlist:two", com.nuvio.tv.core.usenet.NzbIndex.SOURCE_KEY, a, apps)
        prefs.setAddonOrder(listOf(a, b))
        prefs.setStreamSourceOrder(expected)
        val order = prefs.exportStreamSourceSelections(1, false).getValue("order")
        assertFalse(order.contains("fixture"))
        active.value = 2
        prefs.setPlaylistStreamEnabled(iptv, false)
        prefs.restoreCloudOrder(2, null, order)
        for (refresh in listOf(listOf(a), emptyList(), listOf(a, b), listOf(b, a))) {
            prefs.setAddonOrder(refresh, fromAccountSync = true)
            assertEquals(listOf(b, a).filter { it in refresh }, prefs.installedAddonUrls.first())
            assertEquals(expected.map(::streamSourceKey), prefs.mixedStreamSources.first().first)
            assertEquals(setOf(iptv), prefs.mixedStreamSources.first().second)
        }
        assertTrue(prefs.deviceOrders(2).first().pending)
        prefs.setStreamSourceOrder(expected.reversed())
        assertTrue(runCatching { prefs.restoreCloudOrder(2, order, order) }.isFailure)
        assertEquals(expected.reversed().map(::streamSourceKey), prefs.mixedStreamSources.first().first)
    }

    @Test fun metadataOnlyAddonKeepsItsInstalledSlotThroughLegacyRestoreAndAccountRefresh() = runTest {
        val prefs = store()
        val meta = "https://bingecat.example.test"
        val stream = "https://streams.example.test"
        val second = "https://other.example.test"
        val playlist = "iptv-playlist:main"
        prefs.setAddonOrder(listOf(meta, stream, second))
        val legacy = listOf(stream, playlist, second).map(::streamSourceKey)
        prefs.importStreamSourceSelections(1, mapOf("order" to org.json.JSONArray(legacy).toString()))
        val expected = listOf(meta, stream, playlist, second).map(::streamSourceKey)
        repeat(2) { prefs.setAddonOrder(listOf(stream, second, meta), fromAccountSync = true) }
        assertEquals(listOf(meta, stream, second), store().installedAddonUrls.first())
        prefs.setStreamSourceOrder(listOf(stream, playlist, second))
        assertEquals(expected, store().deviceOrders(1).first().keys)
    }

    @Test fun movingAnUnrankedMetadataAddonUpInWebManagerSurvivesRestart() = runTest {
        val prefs = store()
        val meta = "https://bingecat.example.test"
        val stream = "https://streams.example.test"
        val playlist = "iptv-playlist:main"
        prefs.setAddonOrder(listOf(stream, meta))
        prefs.importStreamSourceSelections(1, mapOf("order" to org.json.JSONArray(listOf(streamSourceKey(stream), playlist)).toString()))
        prefs.setAddonOrder(listOf(meta, stream))
        assertEquals(listOf(meta, stream, playlist).map(::streamSourceKey), store().deviceOrders(1).first().keys)
    }

    @Test fun installedOnlyOrderTriggersDriveAndRestoresAfterAccountSync() = runTest {
        val prefs = store()
        val first = "https://aio.example.test/first?key=private"
        val second = "https://aio.example.test/second"
        val extra = "https://local.example.test"
        prefs.ensureMigrated()
        assertTrue(prefs.exportStreamSourceSelections(1).isEmpty())
        prefs.setAddonOrder(listOf(second, first))
        val changed = async(start = CoroutineStart.UNDISPATCHED) { prefs.streamSourceSelectionChanges(1).drop(1).first() }
        prefs.setAddonOrder(listOf(first, second))
        changed.await()
        val backup = prefs.exportStreamSourceSelections(1)
        assertEquals(org.json.JSONArray(listOf(first, second).map(::streamSourceKey)).toString(), backup["order"])
        assertFalse(backup.toString().contains("private"))
        assertTrue(prefs.exportStreamSourceSelections(1, includeInstalledFallback = false).isEmpty())
        active.value = 2
        prefs.importStreamSourceSelections(2, backup)
        assertFalse(first in prefs.installedAddonUrls.first())
        prefs.setAddonOrder(listOf(second, extra, first), fromAccountSync = true)
        assertEquals(listOf(first, extra, second), store().installedAddonUrls.first())
        assertEquals(backup, store().exportStreamSourceSelections(2))
        prefs.setAddonOrder(listOf(second, extra, first), fromAccountSync = true)
        assertEquals(listOf(first, extra, second), store().installedAddonUrls.first())
    }

    @Test fun installedOrderUpdatesMixedBackupWithoutMovingBuiltInsOrUnavailableSlots() = runTest {
        val prefs = store()
        val a = "https://aio.example.test/a"
        val b = "https://aio.example.test/b"
        val c = "https://aio.example.test/c"
        val missing = "https://aio.example.test/missing"
        val usenet = com.nuvio.tv.core.usenet.BuiltInUsenetService.SOURCE_KEY
        prefs.setAddonOrder(listOf(a,b,c))
        prefs.setStreamSourceOrder(listOf(a,missing,b,usenet,c,"iptv-playlist:p1"))
        val changed = async(start = CoroutineStart.UNDISPATCHED) { prefs.streamSourceSelectionChanges(1).drop(1).first() }
        prefs.setAddonOrder(listOf(c,b,a))
        changed.await()
        val expected = listOf(b,missing,a,usenet,c,"iptv-playlist:p1").map(::streamSourceKey)
        val backup = prefs.exportStreamSourceSelections(1)
        assertEquals(org.json.JSONArray(expected).toString(), backup["order"])
        active.value = 2
        prefs.setAddonOrder(listOf(a,b,c))
        prefs.importStreamSourceSelections(2, backup)
        assertEquals(listOf(b,a,c), store().installedAddonUrls.first())
        assertEquals(expected, store().mixedStreamSources.first().first)
        assertEquals(backup, store().exportStreamSourceSelections(2))
    }

    @Test fun partialEditorAndRepeatedAccountRefreshKeepHiddenSlotsAndInstalledUrls() = runTest {
        val a = "https://aio.test/a?key=First"
        val b = "https://aio.test/b"
        val iptv = "iptv-playlist:main"
        val usenet = com.nuvio.tv.core.usenet.BuiltInUsenetService.SOURCE_KEY
        val prefs = store()
        prefs.setAddonOrder(listOf(b,a))
        prefs.setStreamSourceOrder(listOf(a.replace("?", "/manifest.json?"), b, usenet, iptv))
        val before = prefs.deviceOrders(1).first()
        prefs.setStreamSourceOrder(listOf(iptv, usenet))
        prefs.acceptDeviceOrder(1, before, listOf(usenet, iptv))
        assertTrue(prefs.deviceOrders(1).first().pending)
        assertEquals(listOf(a,b), store().installedAddonUrls.first())
        prefs.setAddonOrder(emptyList(), fromAccountSync = true)
        repeat(2) { prefs.setAddonOrder(listOf(b,a), fromAccountSync = true) }
        prefs.importStreamSourceSelections(1, mapOf("order" to "[\"iptv-playlist:other\"]"), preserveOrder = true)
        assertEquals(listOf(a,b), store().installedAddonUrls.first())
        assertEquals(listOf(a,b,iptv,usenet).map(::streamSourceKey), store().mixedStreamSources.first().first)
    }

    @Test fun manualInstallsCanArriveAfterDriveInReverseOrder() = runTest {
        val prefs = store()
        val a = "https://addons.example.test/one"
        val b = "https://addons.example.test/two"
        prefs.setStreamSourceOrder(listOf(b,a))
        val backup = prefs.exportStreamSourceSelections(1)
        active.value = 2
        prefs.importStreamSourceSelections(2, backup)
        prefs.addAddon(a)
        prefs.addAddon(b)
        assertEquals(listOf(b,a), prefs.installedAddonUrls.first().filter { it == a || it == b })
        val extra = "https://addons.example.test/three"
        prefs.addAddon(extra)
        assertTrue(prefs.exportStreamSourceSelections(2).getValue("order").contains(streamSourceKey(extra)))
    }

    // Substitute an opaque token for the Android KeyStore in local JVM tests.
    private val cipher = mockk<com.nuvio.tv.core.profile.ProfileCipher> {
        val values = mutableMapOf<Pair<Int, String>, String>()
        every { encrypt(any(), any()) } answers {
            val token = "protected-${values.size}"
            values[firstArg<Int>() to token] = secondArg()
            token
        }
        every { decrypt(any(), any()) } answers { values.getValue(firstArg<Int>() to secondArg<String>()) }
    }

    @Test fun `private move excludes all public lists and survives stale sync and recreation`() = runTest {
        val regular = "https://regular.example.test"
        val hidden = "https://other.example.test/Config?key=secret"
        val manifest = hidden.replace("?", "/manifest.json?")
        val prefs = store()
        prefs.setAddonOrder(listOf(regular, hidden))
        prefs.setUserSetNames(mapOf(hidden to "hidden label"))
        prefs.setStreamSourceOrder(listOf(regular, hidden))
        val stale = prefs.exportStreamSourceSelections(1)
        val home = PrivateHomeStore(prefs, cipher)
        assertEquals(listOf(hidden), home.access(1, "1234", true, PrivateChange.ADD, manifest))
        assertFalse(prefs.addAddon(manifest))
        prefs.setAddonOrder(listOf(manifest, regular))
        prefs.setUserSetNames(mapOf(hidden to "hidden label"))
        prefs.setAddonEnabledStates(mapOf(hidden to true))
        prefs.importStreamSourceSelections(1, stale)
        assertEquals(listOf(regular), store().installedAddonUrls.first())
        assertTrue(store().addonEnabledStates.first().isEmpty())
        assertTrue(store().userSetNames.first().isEmpty())
        assertEquals(listOf(com.nuvio.tv.core.streams.streamSourceKey(regular)), store().mixedStreamSources.first().first)
        val raw = stores.values.single().data.value.asMap().values.toString()
        assertFalse(raw.contains("secret"))
        assertFalse(raw.contains("hidden label"))
        assertEquals(listOf(hidden), PrivateHomeStore(store(), cipher).access(1, "1234"))
        assertTrue(home.access(1, "1234", change = PrivateChange.RESTORE, url = hidden).isEmpty())
        assertEquals(listOf(regular, hidden), store().installedAddonUrls.first())
    }

    @Test fun `wrong PIN setup bypass and sharing profiles cannot read or republish private sources`() = runTest {
        val prefs = store()
        val home = PrivateHomeStore(prefs, cipher)
        val url = "https://hidden.example.test"
        home.access(1, "4521", true, PrivateChange.ADD, url)
        assertTrue(runCatching { home.access(1, "1111", setup = true) }.isFailure)
        repeat(5) {
            val result = runCatching { home.access(1, "9999", change = PrivateChange.RESTORE, url = url) }
            assertTrue(result.exceptionOrNull() is WrongPrivatePin)
        }
        assertTrue(runCatching { home.access(1, "4521") }.exceptionOrNull() is PrivatePinLocked)
        active.value = 2
        assertFalse(home.configured(2))
        profiles.value = profiles.value.map { if (it.id == 2) it.copy(usesPrimaryAddons = true) else it }
        assertTrue(runCatching { home.access(1, "4521") }.isFailure)
        assertTrue(runCatching { home.configured(2) }.isFailure)
        assertFalse(url in prefs.installedAddonUrls.first())
    }

    @Test fun `failed encryption rolls back and private removal cannot republish the URL`() = runTest {
        val prefs = store()
        val home = PrivateHomeStore(prefs, cipher)
        val url = "https://example.test/source"
        prefs.addAddon(url)
        val broken = mockk<com.nuvio.tv.core.profile.ProfileCipher> {
            every { encrypt(any(), any()) } throws java.io.IOException()
        }
        assertTrue(runCatching {
            PrivateHomeStore(prefs, broken).access(1, "3210", true, PrivateChange.ADD, url)
        }.isFailure)
        assertTrue(url in prefs.installedAddonUrls.first())
        assertFalse(home.configured(1))
        home.access(1, "3210", true, PrivateChange.ADD, url)
        assertTrue(home.access(1, "3210", change = PrivateChange.REMOVE, url = url).isEmpty())
        prefs.setAddonOrder(listOf(url))
        assertFalse(url in prefs.installedAddonUrls.first())
    }

    @Test fun `source backup contains opaque addon identities rather than configured URLs`() = runTest {
        val prefs = store()
        prefs.setStreamSourceOrder(listOf("https://addons.example.test/config?key=synthetic-private-setting", "iptv-playlist:p1"))
        val backup = prefs.exportStreamSourceSelections(1).getValue("order")
        assertFalse(backup.contains("https://")); assertFalse(backup.contains("synthetic-private-setting"))
        assertTrue(backup.contains("addon:")); assertTrue(backup.contains("iptv-playlist:p1"))
    }
    @Test fun `private backup restores the PIN and removes matching public URLs for the destination profile`() = runTest {
        val prefs = store()
        val home = PrivateHomeStore(prefs, cipher)
        val hidden = "https://hidden.example.test/config?key=fixture"
        val removed = "https://removed.example.test"
        home.access(1, "1234", true, PrivateChange.ADD, hidden)
        home.access(1, "1234", change = PrivateChange.ADD, url = removed)
        home.access(1, "1234", change = PrivateChange.REMOVE, url = removed)
        val backup = home.exportBackup(1)
        active.value = 2
        prefs.setAddonOrder(listOf(hidden, removed))
        assertEquals(setOf(hidden, removed), home.restoreBackup(2, null, backup).toSet())
        assertTrue(prefs.installedAddonUrls.first().isEmpty())
        assertTrue(runCatching { home.access(2, "0000") }.exceptionOrNull() is WrongPrivatePin)
        assertEquals(listOf(hidden), home.access(2, "1234"))
        assertFalse(prefs.addAddon(removed))
        assertFalse(stores.getValue(2 to "addon_preferences").data.value.asMap().values.toString().contains("key=fixture"))
    }
    @Test fun `mixed order and disabled source survive recreation without changing real addon URLs`() = runTest {
        val preferences = store()
        preferences.setAddonOrder(listOf("https://one.example.test", "https://two.example.test"))
        preferences.setStreamSourceOrder(listOf("https://one.example.test", "iptv-playlist:p1", "https://two.example.test", "iptv-playlist:p2"))
        preferences.setPlaylistStreamEnabled("iptv-playlist:p1", false)
        assertEquals(listOf("https://one.example.test", "https://two.example.test"), store().installedAddonUrls.first())
        assertEquals("iptv-playlist:p1", store().mixedStreamSources.first().first[1])
        assertEquals(setOf("iptv-playlist:p1"), store().mixedStreamSources.first().second)
    }
    @Test fun `Drive round trip keeps stable unavailable playlist ids and per profile choices`() = runTest {
        val preferences = store()
        preferences.setStreamSourceOrder(listOf("iptv-playlist:temporarily-unavailable", "https://one.example.test"))
        preferences.setPlaylistStreamEnabled("iptv-playlist:temporarily-unavailable", false)
        val saved = preferences.exportStreamSourceSelections(1)
        preferences.importStreamSourceSelections(2, saved)
        assertEquals(saved, store().exportStreamSourceSelections(2))
        preferences.importStreamSourceSelections(1, emptyMap())
        assertTrue(preferences.exportStreamSourceSelections(1).isEmpty())
        assertEquals(saved, preferences.exportStreamSourceSelections(2))
    }
    @Test fun `Drive restores app priority between providers without installing or removing addons`() = runTest {
        val preferences = store()
        val first = "https://first.example.test"
        val second = "https://second.example.test"
        val other = "https://local.example.test"
        val apps = com.nuvio.tv.launcher.WatchHub.KEY
        val keys = listOf(first, second, apps, "iptv-playlist:p1",
            com.nuvio.tv.core.usenet.BuiltInUsenetService.SOURCE_KEY, "https://missing.example.test")
        preferences.setStreamSourceOrder(keys)
        preferences.setPlaylistStreamEnabled(apps,false)
        preferences.setPlaylistStreamEnabled("iptv-playlist:p1",false)
        val backup = preferences.exportStreamSourceSelections(1)
        assertFalse(backup.toString().contains("https://"))
        preferences.setAddonOrder(listOf(second,other,first))
        preferences.importStreamSourceSelections(1,emptyMap())
        preferences.importStreamSourceSelections(1,backup)
        assertEquals(listOf(first,other,second),store().installedAddonUrls.first())
        assertEquals(keys.map { com.nuvio.tv.core.streams.streamSourceKey(it) },store().mixedStreamSources.first().first)
        assertEquals(setOf(apps,"iptv-playlist:p1"),store().mixedStreamSources.first().second)
        assertEquals(backup,store().exportStreamSourceSelections(1))
        assertTrue(store().exportStreamSourceSelections(2).isEmpty())
    }

    @Test fun `invalid source backup is rejected before any preferences change`() = runTest {
        val preferences = store()
        preferences.setStreamSourceOrder(listOf("iptv-playlist:p1"))
        val before = preferences.exportStreamSourceSelections(1)
        assertTrue(runCatching { preferences.importStreamSourceSelections(1, mapOf("order" to "[\"iptv-playlist:p2\"]", "disabled" to "[\"https://not-a-playlist.example.test\"]")) }.isFailure)
        assertEquals(before, preferences.exportStreamSourceSelections(1))
    }
    @Test fun `fresh profile does not export implicit removals`() = runTest {
        assertTrue(store().exportStreamSourceSelections(2).isEmpty())
    }
}
