package com.nuvio.tv.data.repository

import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.repository.AddonRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class AddonEventDispatcherTest {

    @Test
    fun `event url encodes ids and extras and keeps the base query`() {
        val url = buildAddonEventUrl(
            baseUrl = "https://addon.example/token?lang=pl",
            resource = ADDON_LIBRARY_RESOURCE,
            type = "series",
            id = "tt0898266",
            extra = listOf("action" to "watched", "videoId" to "tt0898266:1:1,tt0898266:1:2")
        )

        assertEquals(
            "https://addon.example/token/library/series/tt0898266/" +
                "action=watched&videoId=tt0898266%3A1%3A1%2Ctt0898266%3A1%3A2.json?lang=pl",
            url
        )
    }

    @Test
    fun `player event url encodes the video id`() {
        val url = buildAddonEventUrl(
            baseUrl = "https://addon.example/",
            resource = ADDON_PLAYER_RESOURCE,
            type = "series",
            id = "kitsu:48239:1",
            extra = listOf("action" to "start", "currentTime" to "0", "duration" to "1465319")
        )

        assertEquals(
            "https://addon.example/player/series/kitsu%3A48239%3A1/action=start&currentTime=0&duration=1465319.json",
            url
        )
    }

    @Test
    fun `video ids are deduplicated and chunked by 100`() {
        val ids = (1..250).map { "tt1:1:$it" } + listOf("tt1:1:1", "", " ")

        val chunks = libraryVideoIdChunks(ids)

        assertEquals(listOf(100, 100, 50), chunks.map { it.size })
        assertEquals("tt1:1:1", chunks.first().first())
        assertEquals("tt1:1:250", chunks.last().last())
    }

    @Test
    fun `events go only to enabled addons declaring the resource and matching the id`() = runBlocking {
        val delivered = Collections.synchronizedList(mutableListOf<String>())
        val api = recordingApi(delivered)
        val dispatcher = consentedDispatcher(
            api,
            repositoryWith(
                trackingAddon("https://all.example"),
                trackingAddon("https://tt-only.example", idPrefixes = listOf("tt")),
                trackingAddon("https://disabled.example", enabled = false),
                trackingAddon("https://player-only.example", resources = listOf(ADDON_PLAYER_RESOURCE))
            )
        )

        dispatcher.library("series", "kitsu:48239", AddonLibraryAction.LIBRARY_ADD)
        dispatcher.library("series", "srv1:conn:item", AddonLibraryAction.LIBRARY_ADD)

        coVerify(timeout = 2_000) { api.sendEvent(match { it.startsWith("https://all.example/") }) }
        Thread.sleep(200)
        assertEquals(listOf("https://all.example/library/series/kitsu%3A48239/action=libraryAdd.json"), delivered)
    }

    @Test
    fun `a slow addon does not delay events for other addons`() = runBlocking {
        val fastDelivered = CompletableDeferred<Unit>()
        val api = mockk<AddonApi>()
        coEvery { api.sendEvent(match { it.startsWith("https://slow.example/") }) } coAnswers { awaitCancellation() }
        coEvery { api.sendEvent(match { it.startsWith("https://fast.example/") }) } coAnswers {
            fastDelivered.complete(Unit)
            Response.success(ResponseBody.create(null, "{}"))
        }
        val dispatcher = consentedDispatcher(
            api,
            repositoryWith(trackingAddon("https://slow.example"), trackingAddon("https://fast.example"))
        )

        dispatcher.player(
            AddonPlayerEventTarget("movie", "tt1254207"),
            AddonPlayerAction.START,
            currentTimeMs = 0L,
            durationMs = 1_000L
        )
        dispatcher.player(
            AddonPlayerEventTarget("movie", "tt1254207"),
            AddonPlayerAction.PAUSE,
            currentTimeMs = 500L,
            durationMs = 1_000L
        )

        withTimeout(2_000) { fastDelivered.await() }
        coVerify(timeout = 2_000) { api.sendEvent(match { it.startsWith("https://fast.example/") && it.contains("action=pause") }) }
    }

    @Test
    fun `events for one addon keep their order`() = runBlocking {
        val delivered = Collections.synchronizedList(mutableListOf<String>())
        val api = recordingApi(delivered)
        val dispatcher = consentedDispatcher(api, repositoryWith(trackingAddon("https://addon.example")))
        val target = AddonPlayerEventTarget("series", "tt1:1:7")

        listOf(AddonPlayerAction.START, AddonPlayerAction.PAUSE, AddonPlayerAction.START, AddonPlayerAction.STOP)
            .forEachIndexed { index, action ->
                dispatcher.player(target, action, currentTimeMs = index * 1_000L, durationMs = 10_000L)
            }

        coVerify(timeout = 2_000, exactly = 4) { api.sendEvent(any()) }
        assertEquals(
            listOf("start", "pause", "start", "stop"),
            delivered.map { it.substringAfter("action=").substringBefore('&') }
        )
    }

    @Test
    fun `hasEnabledAddonFor only counts enabled addons declaring the resource`() = runBlocking {
        val dispatcher = consentedDispatcher(
            mockk(relaxed = true),
            repositoryWith(
                trackingAddon("https://player.example", resources = listOf(ADDON_PLAYER_RESOURCE)),
                trackingAddon("https://library-off.example", resources = listOf(ADDON_LIBRARY_RESOURCE), enabled = false)
            )
        )

        assertTrue(dispatcher.hasEnabledAddonFor(ADDON_PLAYER_RESOURCE))
        assertFalse(dispatcher.hasEnabledAddonFor(ADDON_LIBRARY_RESOURCE))
    }

    private fun recordingApi(delivered: MutableList<String>): AddonApi = mockk<AddonApi>().also { api ->
        coEvery { api.sendEvent(any()) } coAnswers {
            delivered += firstArg<String>()
            Response.success(ResponseBody.create(null, "{}"))
        }
    }

    @Test
    fun `grant survives recreation and stays with its profile endpoint and approved resources`() = runBlocking {
        val active = MutableStateFlow(1)
        val profiles = mockk<ProfileManager> { every { activeProfileId } returns active }
        val stores = mapOf(1 to TestPreferencesStore(), 2 to TestPreferencesStore())
        val factory = mockk<ProfileDataStoreFactory> {
            every { get(any(), "tracking_addon_permissions") } answers { stores.getValue(firstArg()) }
        }
        val addon = trackingAddon("https://addon.example/cfg?key=A", resources = listOf("library"))
        val permissions = TrackingAddonPermissions(factory, profiles)
        assertTrue(permissions.grantedKeys(1).isEmpty())
        permissions.grant(1, addon)
        val restored = TrackingAddonPermissions(factory, profiles)
        assertEquals(setOf(trackingPermissionKey(addon, "library")), restored.grantedKeys(1))
        active.value = 2
        permissions.grant(1, addon.copy(resources = listOf(AddonResource("player", emptyList(), null))))
        assertTrue(restored.grantedKeys(2).isEmpty())
        assertTrue(restored.grantedKeys(1).isEmpty())
        active.value = 1
        assertFalse(trackingPermissionKey(addon, "player") in restored.grantedKeys(1))
        restored.revoke(1, "https://addon.example/cfg/manifest.json?key=A")
        assertTrue(permissions.grantedKeys(1).isEmpty())
    }

    @Test
    fun `confirming an old prompt cannot grant a replacement install or another profile`() = runBlocking {
        val permissions = mockk<TrackingAddonPermissions>(relaxed = true)
        var profile = 1
        every { permissions.activeProfile() } answers { profile }
        val repo = mockk<AddonRepository>(relaxed = true)
        val controller = TrackingAddonConsentController(repo, permissions)
        val addon = trackingAddon("https://addon.example/")
        val old = controller.request(addon.baseUrl, addon)
        val stale = controller.pending.value!!
        val replacement = controller.request(addon.baseUrl, addon)
        assertFalse(old.await())
        val current = controller.pending.value!!
        assertTrue(current !== stale)
        controller.dismiss(stale)
        assertTrue(controller.pending.value === current)
        assertEquals(null, controller.install(stale))
        profile = 2
        assertEquals(null, controller.install(current))
        assertFalse(replacement.await())
        coVerify(exactly = 0) { repo.addAddon(any()) }
        coVerify(exactly = 0) { permissions.grant(any(), any()) }
    }

    @Test
    fun `install alone never grants tracking and another profile cannot send library updates`() = runBlocking {
        val addon = trackingAddon("https://tracker.example/private?key=X")
        val repository = repositoryWith(addon)
        val api = mockk<AddonApi>()
        val permissions = mockk<TrackingAddonPermissions>()
        every { permissions.activeProfile() } returns 2
        coEvery { permissions.grantedKeys(2) } returns emptySet()
        val dispatcher = AddonEventDispatcher(api, repository, permissions)
        assertFalse(dispatcher.hasEnabledAddonFor(ADDON_LIBRARY_RESOURCE))
        dispatcher.library("movie", "tt123", AddonLibraryAction.WATCHED, profileId = 1)
        coVerify(exactly = 0) { api.sendEvent(any()) }
        assertFalse(trackingPermissionKey(addon, "library") == trackingPermissionKey(addon.copy(baseUrl = "https://tracker.example/private?key=x"), "library"))
        assertFalse(trackingPermissionKey(addon, "player") == trackingPermissionKey(addon, "library"))
    }

    private fun consentedDispatcher(api: AddonApi, repo: AddonRepository): AddonEventDispatcher {
        val permissions = mockk<TrackingAddonPermissions>()
        every { permissions.activeProfile() } returns 1
        coEvery { permissions.grantedKeys(1) } coAnswers {
            repo.getInstalledAddons().first().flatMap { addon -> addon.resources.map { trackingPermissionKey(addon, it.name) } }.toSet()
        }
        return AddonEventDispatcher(api, repo, permissions)
    }

    private fun repositoryWith(vararg addons: Addon): AddonRepository = mockk<AddonRepository>().also { repository ->
        every { repository.getInstalledAddons() } returns flowOf(addons.toList())
    }

    private fun trackingAddon(
        baseUrl: String,
        resources: List<String> = listOf(ADDON_PLAYER_RESOURCE, ADDON_LIBRARY_RESOURCE),
        idPrefixes: List<String> = emptyList(),
        enabled: Boolean = true
    ) = Addon(
        id = baseUrl,
        name = baseUrl,
        version = "1.0.0",
        description = null,
        logo = null,
        baseUrl = baseUrl,
        catalogs = emptyList(),
        types = listOf(ContentType.MOVIE, ContentType.SERIES),
        rawTypes = listOf("movie", "series"),
        resources = resources.map { AddonResource(name = it, types = listOf("movie", "series"), idPrefixes = null) },
        idPrefixes = idPrefixes,
        enabled = enabled
    )
}
