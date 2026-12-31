package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.ui.screens.search.SaveResultsViewModel
import com.nuvio.tv.core.sync.HomeCatalogSettingsSyncService
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.gemini.AiHttpException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.SyncClientIdentity
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.CustomCatalog
import com.nuvio.tv.domain.model.isAiCatalogKey
import com.nuvio.tv.domain.model.CatalogInterval
import com.nuvio.tv.domain.model.LiveCatalog
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.TvMix
import com.nuvio.tv.domain.model.TvMixShow
import com.nuvio.tv.domain.model.TvMixPlayMode
import com.nuvio.tv.domain.model.DiscoveryQuery
import com.nuvio.tv.domain.model.SavedDiscovery
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.http.Headers
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import kotlinx.coroutines.test.advanceUntilIdle

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CustomCatalogStoreTest {
    @get:Rule val main = MainDispatcherRule()
    private class Memory : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            transform(data.value).also { data.value = it }
    }

    private val active = MutableStateFlow(2)
    private val authState = MutableStateFlow<AuthState>(AuthState.FullAccount("user", "test@example.org"))
    private val auth = mockk<AuthManager> {
        every { currentUserId } answers { (this@CustomCatalogStoreTest.authState.value as? AuthState.FullAccount)?.userId }
        every { authState } returns this@CustomCatalogStoreTest.authState
    }
    private val profiles = mockk<ProfileManager> { every { activeProfileId } returns active }
    private val identity = mockk<SyncClientIdentity> { every { currentClientId() } returns "reseq-test-device" }
    private val api = mockk<Postgrest>()
    private var remote: JsonObject? = null
    private var pushes = 0
    private val list = CustomCatalog("abc", "Comedy", true, 1)

    private val factory = mockk<ProfileDataStoreFactory> {
        every { get(any(), any()) } returns Memory()
    }
    private fun device(loader: LiveCatalogRefresh = mockk()): CustomCatalogStore {
        val stores = mutableMapOf<Pair<Int, String>, Memory>()
        val factory = mockk<ProfileDataStoreFactory> {
            every { get(any(), any()) } answers { stores.getOrPut(firstArg<Int>() to secondArg<String>(), ::Memory) }
        }
        return CustomCatalogStore(factory, profiles, auth, api, identity) { loader }
    }

    init {
        every { api.serializer } returns KotlinXSerializer()
        coEvery { api.rpc(any(), any<JsonObject>()) } coAnswers {
            val params = secondArg<JsonObject>()
            assertEquals("reseq_custom_catalogs_v1", params.getValue("p_platform").jsonPrimitive.content)
            assertEquals(2, params.getValue("p_profile_id").jsonPrimitive.int)
            val result = when (firstArg<String>()) {
                "sync_pull_home_catalog_settings" ->
                    remote?.let { """[{"profile_id":2,"settings_json":$it}]""" } ?: "[]"
                "sync_push_home_catalog_settings" -> {
                    pushes++
                    remote = params.getValue("p_settings_json").jsonObject
                    "[]"
                }
                else -> error("Unexpected call")
            }
            PostgrestResult(result, Headers.Empty, api)
        }
    }

    @Test fun saveActionsUseSelectedTitlesAndKeepProfileAndVisibility() = runTest {
        val store = device()
        val layout = mockk<LayoutPreferenceDataStore>(relaxed = true)
        val mixes = TvMixStore(factory, profiles, store)
        val vm = SaveResultsViewModel(store, layout, mockk<HomeCatalogSettingsSyncService>(relaxed = true), mixes)
        val owner = store.owner()
        val selection = (1..2).map {
            TvMix("example", "Test").preview().copy(id = "tmdb:$it", name = "Show $it",
                type = com.nuvio.tv.domain.model.ContentType.SERIES, rawType = "series", poster = null)
        }
        var message = ""
        vm.saveList(owner, null, "My list", selection.take(1), emptyMap(), false) { message = it }
        advanceUntilIdle()
        assertFalse(vm.failed)
        val created = store.catalogs.first().single()
        assertFalse(isAiCatalogKey(created.key))
        assertEquals(1, created.active.size)
        coVerify { layout.setCustomCatalogVisible(2, created.key, false) }
        vm.saveList(owner, created.id, "Ignored", selection, emptyMap(), true) { message = it }
        advanceUntilIdle()
        assertEquals("Added 1 to My list", message)
        assertEquals(selection.map { it.id }, store.catalogs.first().single().active.map { it.id })
        var opened = ""
        vm.saveMix(owner, "Test", selection, TvMixPlayMode.IN_ORDER) { opened = it }
        advanceUntilIdle()
        assertTrue(opened.startsWith(DISCOVERY_MIX))
        assertEquals(opened, mixes.mixes.first().single().id)
        assertEquals(TvMixPlayMode.IN_ORDER, mixes.mixes.first().single().effectiveDefault)
    }

    private fun show(id: Int) = TvMix("example", "Test").preview().copy(id = "tmdb:$id",
        name = "Show $id", type = ContentType.SERIES, rawType = "series", poster = null)
    private val rule = LiveCatalog("Recent mysteries", DiscoveryQuery(television = true), CatalogInterval.DAILY, 1)
    private val original = list.append(listOf(show(1)), emptyMap(), 1).copy(live = rule)

    @Test fun staticAiListsKeepSectionPlacementAfterSyncWithoutSavingThePrompt() = runTest {
        val phone = device()
        val tv = device()
        val vm = SaveResultsViewModel(phone, mockk(relaxed = true), mockk(relaxed = true), TvMixStore(factory, profiles, phone))
        val owner = phone.owner()
        vm.saveList(owner, null, "New comedies", listOf(show(1)), mapOf(show(1).id to "Funny"), false) {}
        advanceUntilIdle()
        phone.reconcile(owner)
        tv.reconcile(owner)
        val saved = tv.library.first()!!.second.single()
        assertTrue(isAiCatalogKey(saved.key))
        assertTrue(saved.series)
        assertNull(saved.live)
        assertEquals(saved.key, phone.catalogs.first().single().key)
    }

    @Test fun savesLiveCatalogAndSyncsOneFreshBatchWithoutReplayingThePrompt() = runTest {
        val loader = mockk<LiveCatalogRefresh>()
        every { loader.configured(2) } returns true
        val phone = device(loader)
        val tv = device(loader)
        val owner = phone.owner()
        val vm = SaveResultsViewModel(phone, mockk(relaxed = true), mockk(relaxed = true), TvMixStore(factory, profiles, phone))
        vm.saveList(owner, null, "My mysteries", listOf(show(1)), emptyMap(), true, rule, listOf(show(2))) {}
        advanceUntilIdle()
        val saved = phone.library.first()!!.second.single()
        assertTrue(isAiCatalogKey(saved.key))
        val schedule = requireNotNull(saved.live)
        assertEquals(rule.prompt, schedule.prompt)
        assertEquals(listOf(show(1).id), saved.active.map { it.id })
        phone.edit(owner) { it[0] = it[0].append(listOf(show(3)), emptyMap(), schedule.refreshed + 1) }
        phone.reconcile(owner)
        tv.reconcile(owner)
        assertEquals(schedule, tv.library.first()!!.second.single().live)
        val due = schedule.refreshed + 86_400_000
        tv.refreshDue(owner) { due - 1 }
        coVerify(exactly = 0) { loader.load(any(), any()) }
        coEvery { loader.load(2, schedule) } returns CatalogMatches(listOf(show(2), show(4)), mapOf("tmdb:4" to "Fresh"))
        tv.refreshDue(owner) { due }
        tv.reconcile(owner)
        phone.reconcile(owner)
        phone.refreshDue(owner)
        val refreshed = phone.catalogs.first().single()
        assertEquals(saved.key, refreshed.key)
        assertEquals("My mysteries", refreshed.name)
        assertEquals(listOf("tmdb:4", "tmdb:3"), refreshed.active.map { it.id })
        assertEquals("Fresh", refreshed.active.first().reason)
        assertEquals(refreshed, tv.catalogs.first().single())
        coVerify(exactly = 1) { loader.load(any(), any()) }
        phone.edit(owner) { it[0] = it[0].copy(deleted = true, titles = emptyList()) }
        phone.reconcile(owner)
        tv.reconcile(owner)
        assertTrue(tv.catalogs.first().isEmpty())
        assertFalse(remote.toString().contains(rule.prompt))
    }

    @Test fun failuresAndEmptyResponsesKeepLastGoodTitlesAndBackOff() = runTest {
        val loader = mockk<LiveCatalogRefresh>()
        every { loader.configured(any()) } returns true
        coEvery { loader.load(any(), any()) } throws java.io.IOException() andThen CatalogMatches(emptyList(), emptyMap())
        val tv = device(loader)
        val owner = tv.owner()
        tv.edit(owner) { it.add(original) }
        val now = 90_000_000L
        tv.refreshDue(owner) { now }
        tv.refreshDue(owner) { now + 4_999 }
        coVerify(exactly = 1) { loader.load(any(), any()) }
        tv.refreshDue(owner) { now + 5_000 }
        coVerify(exactly = 2) { loader.load(any(), any()) }
        val current = tv.library.first()!!.second.single()
        assertEquals(original.active, current.active)
        assertEquals(rule.refreshed, current.live?.refreshed)
    }

    @Test fun visibleSessionRetries503AtFiveSecondsThenTenMinutesEvenAfterReopening() = runTest {
        authState.value = AuthState.SignedOut
        val loader = mockk<LiveCatalogRefresh>()
        every { loader.configured(any()) } returns true
        val calls = mutableListOf<Long>()
        val time = testScheduler
        coEvery { loader.load(2, any()) } coAnswers {
            calls += time.currentTime
            if (calls.size <= 2) throw AiHttpException(503, 0, "Unavailable")
            CatalogMatches(listOf(show(4)), emptyMap())
        }
        val guest = device(loader)
        val owner = guest.owner()
        guest.edit(owner) { it.add(original) }
        fun open() = backgroundScope.launch { guest.syncVisibleOwner(owner) { 90_000_000L + time.currentTime } }
        val session = open()
        advanceTimeBy(4_999)
        assertEquals(listOf(0L), calls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(0L, 5_000L), calls)
        session.cancelAndJoin()
        assertEquals(original.active, guest.catalogs.first().single().active)
        advanceTimeBy(60_000)
        val resumed = open()
        advanceTimeBy(539_999)
        assertEquals(2, calls.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(0L, 5_000L, 605_000L), calls)
        advanceTimeBy(3_600_000L)
        resumed.cancelAndJoin()
        assertEquals(3, calls.size)
        val saved = guest.library.first()!!.second.single()
        assertEquals(show(4).id, saved.active.single().id)
        val current = requireNotNull(saved.live)
        assertEquals(0, current.failures)
        assertEquals(0L, current.nextRetry)
        assertFalse(current.due(current.refreshed + 86_399_999L))
    }

    @Test fun secondDeviceRespectsProviderDelayAndCanTakeOverAfterDeadline() = runTest {
        val loader = mockk<LiveCatalogRefresh>()
        every { loader.configured(2) } returns true
        coEvery { loader.load(2, any()) } throws AiHttpException(503, 45_000L, "Try later") andThen
            CatalogMatches(listOf(show(5)), emptyMap())
        val tv = device(loader)
        val phone = device(loader)
        val owner = tv.owner()
        tv.edit(owner) { it.add(original) }
        val now = 90_000_000L
        tv.refreshDue(owner) { now }
        tv.reconcile(owner)
        phone.reconcile(owner)
        phone.refreshDue(owner) { now + 44_999L }
        coVerify(exactly = 1) { loader.load(any(), any()) }
        phone.refreshDue(owner) { now + 45_000L }
        coVerify(exactly = 2) { loader.load(any(), any()) }
        assertEquals(show(5).id, phone.catalogs.first().single().active.single().id)
    }

    @Test fun temporaryFailuresBackOffAndManualRefreshOrPauseClearsTheDeadline() {
        var current = rule
        var now = 90_000_000L
        for (wait in listOf(5_000L, 600_000L, 1_800_000L, 3_600_000L, 21_600_000L, 21_600_000L)) {
            current = current.copy(claim = "device", attempt = now).afterFailure(now, 0)
            assertFalse(current.due(now + wait - 1))
            assertTrue(current.due(now + wait))
            assertFalse(current.resetAttempts().copy(paused = true).due(now + wait))
            assertTrue(current.resetAttempts().copy(requested = true).due(now))
            now += wait
        }
        val interrupted = rule.copy(claim = "device", attempt = now)
        assertFalse(interrupted.due(now + 299_999))
        assertTrue(interrupted.due(now + 300_000))
        assertEquals(0L, minimumRetryWait(AiHttpException(503, 0, "")))
        assertEquals(600_000L, minimumRetryWait(AiHttpException(429, 0, "")))
        assertEquals(86_400_000L, minimumRetryWait(AiHttpException(429, 86_400_000, "")))
        assertEquals(21_600_000L, minimumRetryWait(AiHttpException(403, 0, "")))
    }

    @Test fun concurrentDeviceSeesTheClaimAndCanPauseBeforeTheAiReturns() = runTest {
        val loader = mockk<LiveCatalogRefresh>()
        every { loader.configured(any()) } returns true
        val tv = device(loader)
        val phone = device(loader)
        val owner = tv.owner()
        tv.edit(owner) { it.add(original) }
        tv.reconcile(owner)
        var pauseSent = false
        coEvery { loader.load(2, rule) } coAnswers {
            phone.reconcile(owner)
            phone.refreshDue(owner)
            phone.edit(owner) { lists ->
                val claimed = requireNotNull(lists.single().live)
                assertNotNull(claimed.claim)
                lists[0] = lists[0].copy(live = claimed.copy(paused = true))
            }
            phone.reconcile(owner)
            pauseSent = true
            CatalogMatches(listOf(show(4)), emptyMap())
        }
        tv.refreshDue(owner)
        assertTrue("Phone did not publish its pause", pauseSent)
        assertTrue("TV ignored the pause", tv.library.first()!!.second.single().live!!.paused)
        assertEquals(original.active, tv.catalogs.first().single().active)
        coVerify(exactly = 1) { loader.load(any(), any()) }
    }

    @Test fun staticListsNeverRequestAiAndMissingKeysDoNotClaimRefresh() = runTest {
        val loader = mockk<LiveCatalogRefresh>()
        val tv = device(loader)
        val owner = tv.owner()
        tv.edit(owner) { it.add(original.copy(live = null)) }
        tv.refreshDue(owner)
        verify(exactly = 0) { loader.configured(any()) }
        tv.edit(owner) { it[0] = original }
        every { loader.configured(any()) } returns false
        tv.refreshDue(owner)
        assertEquals(rule, tv.library.first()!!.second.single().live)
        coVerify(exactly = 0) { loader.load(any(), any()) }
    }

    @Test fun guestRefreshHonoursPauseOnAnotherScreenAndNeverUsesCloud() = runTest {
        authState.value = AuthState.SignedOut
        val loader = mockk<LiveCatalogRefresh>()
        every { loader.configured(any()) } returns true
        val guest = device(loader)
        val owner = guest.owner()
        guest.edit(owner) { it.add(original) }
        coEvery { loader.load(2, rule) } coAnswers {
            guest.edit(owner) { it[0] = it[0].copy(live = rule.copy(paused = true)) }
            CatalogMatches(listOf(show(4)), emptyMap())
        }
        guest.refreshDue(owner)
        guest.refreshDue(owner)
        assertEquals(original.active, guest.catalogs.first().single().active)
        coVerify(exactly = 1) { loader.load(any(), any()) }
        coVerify(exactly = 0) { api.rpc(any(), any<JsonObject>()) }
    }

    @Test fun twoDevicesReconcileIndependentChangesAndDeletions() = runTest {
        val phone = device()
        val tv = device()
        val owner = phone.owner()
        phone.edit(owner) { it.add(list) }
        phone.reconcile(owner)
        tv.reconcile(owner)
        assertEquals(list, tv.catalogs.first().single())
        assertEquals(1, pushes)
        tv.edit(owner) { it.add(list.copy(id = "other", created = 2)) }
        phone.edit(owner) { it[0] = list.copy(deleted = true) }
        phone.reconcile(owner)
        tv.reconcile(owner)
        phone.reconcile(owner)
        assertEquals("other", phone.catalogs.first().single().id)
        assertEquals(phone.catalogs.first(), tv.catalogs.first())
        assertEquals(3, pushes)
    }

    @Test fun scopedMixAndOptedInSearchRoundTripThroughTheirNormalStores() = runTest {
        val phone = device()
        val tv = device()
        val owner = phone.owner()
        val source = TvMixStore(factory, profiles, phone)
        val destination = TvMixStore(factory, profiles, tv)
        val search = SavedDiscovery(SYNCED_SEARCH + "new", "Mystery", DiscoveryQuery())
        val fromPhone = SavedDiscoveriesDataStore(factory, profiles, phone)
        val onTv = SavedDiscoveriesDataStore(factory, profiles, tv)
        val mix = TvMix(DISCOVERY_MIX + "mine", "My shows", listOf(TvMixShow("tt123", "Test", addonBaseUrl = "private-source")))
        source.save(2, mix)
        fromPhone.save(search, 2)
        phone.reconcile(owner)
        assertFalse(remote.toString().contains("private-source"))
        tv.reconcile(owner)
        assertEquals(search, onTv.discoveries.first().single())
        assertEquals(mix.id, destination.mixes.first().single().id)
        destination.updateDefault(2, mix.id, TvMixPlayMode.IN_ORDER)
        onTv.delete(search.id, 2)
        tv.reconcile(owner)
        phone.reconcile(owner)
        assertTrue(fromPhone.discoveries.first().isEmpty())
        assertEquals(TvMixPlayMode.IN_ORDER, source.mixes.first().single().effectiveDefault)
        source.delete(2, mix.id)
        phone.reconcile(owner)
        tv.reconcile(owner)
        assertTrue(destination.mixes.first().isEmpty())
    }

    @Test fun badResponseAndSwitchingAccountsNeverReplaceRemoteData() = runTest {
        val phone = device()
        val owner = phone.owner()
        phone.edit(owner) { it.add(list) }
        remote = buildJsonObject { put("unknown", 1) }
        assertTrue(runCatching { phone.reconcile(owner) }.isFailure)
        assertEquals(list, phone.catalogs.first().single())
        active.value = 1
        assertTrue(phone.catalogs.first().isEmpty())
        active.value = 2
        authState.value = AuthState.FullAccount("other", "other@example.org")
        assertTrue(phone.catalogs.first().isEmpty())
        assertTrue(runCatching { phone.reconcile(owner) }.isFailure)
        assertTrue(runCatching { phone.edit(owner) { it.clear() } }.isFailure)
        assertEquals(0, pushes)
    }
}
