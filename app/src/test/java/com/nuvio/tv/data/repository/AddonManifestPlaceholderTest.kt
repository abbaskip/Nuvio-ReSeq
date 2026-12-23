package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.sync.AddonSyncService
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.AddonManifestDto
import com.nuvio.tv.data.remote.dto.CatalogDescriptorDto
import com.nuvio.tv.livetv.data.AddonLiveChannels
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * An installed addon whose manifest cannot be fetched must still be emitted, so it stays visible
 * in the addon manager and can be removed. Before the placeholder fallback it resolved to null and
 * was dropped by filterNotNull(), leaving the URL installed but unreachable from the UI.
 *
 * The placeholder tests use runBlocking and Dispatchers.IO, matching production scheduling. The
 * refresh-clock test injects a test dispatcher and a settable clock instead, so the TTL policy is
 * asserted without waiting on real time or real IO threads.
 *
 * Each repository built here leaks its stateIn collector: syncScope is a SupervisorJob the class
 * never cancels, and there is no close/dispose. Harmless for a handful of instances in a unit-test
 * JVM.
 */
class AddonManifestPlaceholderTest {

    private val addonUrl = "https://addon.example"

    private companion object {
        const val REAL_NAME = "Test Addon"
        const val REAL_VERSION = "1.0.0"
        /** A placeholder carries no version; a resolved manifest does. */
        const val PLACEHOLDER_VERSION = ""
        /** Mirrors AddonRepositoryImpl.MANIFEST_CACHE_TTL_MS, which is private. */
        const val MANIFEST_CACHE_TTL_MS = 6 * 60 * 60 * 1000L
    }

    @Test
    fun `collection opened before manifests load can resolve its installed addon`() = runTest {
        val repository = newRepository(reachable = true, dispatcher = StandardTestDispatcher(testScheduler)).repository
        assertTrue(repository.getInstalledAddons().first().isEmpty())

        val lookup = async(start = CoroutineStart.UNDISPATCHED) {
            repository.awaitInstalledAddons(setOf("test-addon"))
        }

        assertEquals("test-addon", lookup.await().single().id)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `collection waits past an unrelated cached manifest but a cached source is usable immediately`() = runTest {
        val urls = MutableStateFlow(listOf(addonUrl))
        val gate = CompletableDeferred<Unit>()
        val repository = newRepository(
            reachable = true,
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            installedUrls = urls,
            secondManifestGate = gate
        ).repository
        urls.value = listOf(addonUrl, "https://second.example")
        val lookup = async(start = CoroutineStart.UNDISPATCHED) {
            repository.awaitInstalledAddons(setOf("second-addon"))
        }
        val fullList = async(start = CoroutineStart.UNDISPATCHED) { repository.awaitInstalledAddons() }
        assertFalse(lookup.isCompleted)
        assertFalse(fullList.isCompleted)
        assertEquals("test-addon", repository.awaitInstalledAddons(setOf("test-addon")).single().id)

        gate.complete(Unit)
        assertTrue(lookup.await().any { it.id == "second-addon" })
        assertEquals(setOf("test-addon", "second-addon"), fullList.await().map { it.id }.toSet())
    }

    @Test
    fun `collection lookup finishes when the profile has no installed addons`() = runTest {
        val repository = newRepository(
            installedUrls = flowOf(emptyList()),
            dispatcher = StandardTestDispatcher(testScheduler)
        ).repository
        assertTrue(repository.awaitInstalledAddons(setOf("missing")).isEmpty())
        assertTrue(repository.awaitInstalledAddons().isEmpty())
    }

    @Test
    fun `unreachable addon is emitted as a placeholder`() = runBlocking {
        val harness = newRepository()

        val addons = withTimeout(5_000) {
            harness.repository.getInstalledAddons().first { it.isNotEmpty() }
        }

        assertEquals(1, addons.size)
        val addon = addons.single()
        assertEquals(addonUrl, addon.baseUrl)
        assertTrue(addon.enabled)
        // placeholderAddon derives a name from the URL's last path segment, which is what the
        // addon manager renders until a real manifest arrives.
        assertEquals("addon.example", addon.displayName)
        assertEquals(null, addon.logo)
    }

    @Test
    fun `placeholder can be removed`() = runBlocking {
        val harness = newRepository()

        val addon = withTimeout(5_000) {
            harness.repository.getInstalledAddons().first { it.isNotEmpty() }
        }.single()

        // The addon manager drives removal from the emitted row's baseUrl, so this is the
        // property the placeholder exists to preserve: before the fix there was no row to
        // remove from.
        harness.repository.removeAddon(addon.baseUrl)

        coVerify(exactly = 1) { harness.preferences.removeAddon(addonUrl) }
    }

    /**
     * A failed manifest fetch is retried whenever the flow recomputes, because the placeholder is
     * never written to the cache, so the addon stays a cache miss. That is deliberate, and the TTL fix in the sibling commit does not
     * throttle it: an addon added while offline must be able to recover without waiting out a
     * six-hour window that only governs manifests already cached. Pinned so it is not mistaken
     * for a retry storm and optimised away.
     */
    @Test
    fun `failed manifest fetch is retried when the flow recomputes`() = runBlocking {
        val userSetNames = MutableStateFlow<Map<String, String>>(emptyMap())
        val harness = newRepository(userSetNames = userSetNames)

        withTimeout(5_000) {
            harness.repository.getInstalledAddons().first { it.isNotEmpty() }
        }
        val before = harness.manifestCalls.get()
        assertTrue(before >= 1)

        // Renaming the addon recomputes installedAddonsFlow. Comparing the call count across the
        // mutation ties the extra fetch to the recomputation, rather than merely asserting that
        // two fetches happened at some point.
        userSetNames.value = mapOf(addonUrl to "Renamed")
        withTimeout(5_000) {
            harness.repository.getInstalledAddons()
                .first { list -> list.singleOrNull()?.displayName == "Renamed" }
        }

        assertTrue(harness.manifestCalls.get() > before)
    }

    @Test
    fun `placeholder carries no resources or catalogs`() = runBlocking {
        val harness = newRepository()

        val addon = withTimeout(5_000) {
            harness.repository.getInstalledAddons().first { it.isNotEmpty() }
        }.single()

        // The placeholder has no resources and no catalogs, which supplies the inputs
        // StreamRepositoryImpl uses to exclude it from stream and catalog processing -
        // supportsStreamResource() reads resources, and catalog rows are built from catalogs.
        // That predicate is private to StreamRepositoryImpl, so this asserts its inputs rather
        // than the exclusion itself.
        assertTrue(addon.resources.isEmpty())
        assertTrue(addon.catalogs.isEmpty())
    }

    /**
     * The placeholder must be a temporary stand-in, not a sticky one: once the manifest becomes
     * reachable, the real addon has to replace it. The placeholder is never written to the cache,
     * so the next recomputation refetches and the resolved manifest wins.
     */
    @Test
    fun `placeholder is replaced once the manifest becomes available`() = runBlocking {
        val userSetNames = MutableStateFlow<Map<String, String>>(emptyMap())
        val harness = newRepository(userSetNames = userSetNames)

        val placeholder = withTimeout(5_000) {
            harness.repository.getInstalledAddons().first { it.isNotEmpty() }
        }.single()
        assertEquals(PLACEHOLDER_VERSION, placeholder.version)

        harness.reachable.set(true)
        // Names a different key, so the recomputation is triggered without renaming this addon.
        userSetNames.value = mapOf("https://other.example" to "Other")

        val resolved = withTimeout(5_000) {
            harness.repository.getInstalledAddons()
                .first { list -> list.singleOrNull()?.version == REAL_VERSION }
        }.single()
        assertEquals(REAL_NAME, resolved.name)
        assertEquals(addonUrl, resolved.baseUrl)
    }

    /**
     * The bug: the refresh timestamp was only advanced when a fetch succeeded, so a sweep that
     * failed for every addon left isCacheStale() true and the next recomputation of
     * installedAddonsFlow scheduled another full sweep. Any addon rename, enable or disable while
     * offline therefore re-armed it indefinitely.
     *
     * Deterministic because the dispatcher and the clock are injected: the unconfined test
     * dispatcher runs the disk load, the flow and the sweep to completion at their launch points,
     * so a manifest-call count sampled after an emission is stable.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `an all-failed sweep does not re-arm on the next recomputation`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val now = AtomicLong(0L)
        val names = MutableStateFlow(emptyMap<String, String>())
        val harness = newRepository(
            userSetNames = names,
            reachable = true,
            dispatcher = dispatcher,
            clock = { now.get() }
        )

        // Resolve the manifest once so it is cached. While it is not, every recomputation takes
        // the cache-miss branch, which never consults the clock.
        harness.repository.getInstalledAddons().first { list ->
            list.singleOrNull()?.version == REAL_VERSION
        }
        val afterCaching = harness.manifestCalls.get()

        // Server goes away, clock moves past the TTL. The cache is now stale with no cache miss,
        // so the next recomputation schedules a sweep, and every fetch in it fails.
        harness.reachable.set(false)
        now.set(MANIFEST_CACHE_TTL_MS + 1)
        names.value = mapOf(addonUrl to "renamed once")
        val afterFailedSweep = harness.manifestCalls.get()
        assertEquals(
            "the stale cache should have produced exactly one sweep",
            afterCaching + 1,
            afterFailedSweep
        )

        // The sweep failed, but it was still an attempt. Further recomputations must not re-arm it.
        names.value = mapOf(addonUrl to "renamed twice")
        names.value = mapOf(addonUrl to "renamed three times")
        assertEquals(
            "a failed sweep must not re-arm on later recomputations",
            afterFailedSweep,
            harness.manifestCalls.get()
        )

        // Once the TTL has elapsed again the sweep is eligible, which is what makes the assertion
        // above a throttle rather than a permanent stop.
        now.set(now.get() + MANIFEST_CACHE_TTL_MS + 1)
        names.value = mapOf(addonUrl to "renamed four times")
        assertEquals(
            "a new TTL window should allow one further sweep",
            afterFailedSweep + 1,
            harness.manifestCalls.get()
        )
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `manual refresh discovers TV catalogues at the same configured URL during the cache window`() = runTest {
        val url = "https://addon.example/%7B%22setting%22%3A%22AbC%22%7D"
        val disabled = "https://disabled.example"
        val harness = newRepository(
            reachable = true,
            installedUrls = flowOf(listOf(url, disabled)),
            enabledStates = mapOf(disabled to false),
            dispatcher = UnconfinedTestDispatcher(testScheduler)
        )
        val repo = harness.repository
        assertTrue(repo.awaitInstalledAddons().first().catalogs.isEmpty())
        val before = harness.manifestCalls.get()
        val rows = listOf("Channels", "American Football", "Soccer", "Upcoming", "Live Now", "Basketball")
            .mapIndexed { index, name -> CatalogDescriptorDto("tv", "tv-$index", "$name - TV") }
        coEvery { harness.api.getManifest("$url/manifest.json") } returns Response.success(
            AddonManifestDto("test-addon", REAL_NAME, REAL_VERSION, catalogs = rows, types = listOf("movie", "series", "tv"))
        )
        repo.reconcileWithRemoteAddonUrls(listOf(url, disabled))
        assertEquals(before, harness.manifestCalls.get())
        assertTrue(repo.awaitInstalledAddons().first().catalogs.isEmpty())
        assertTrue(repo.refreshEnabledManifests())
        val visible = repo.getInstalledAddons().first()
        assertEquals(rows.map { it.id }, visible.first().catalogs.map { it.id })
        val imports = AddonLiveChannels.channelCatalogs(visible).map { it.descriptor.name }
        assertTrue("Channels - TV" in imports)
        assertFalse("Upcoming - TV" in imports)
        assertFalse("Live Now - TV" in imports)
        coVerify(exactly = 0) { harness.api.getManifest("$disabled/manifest.json") }

        coEvery { harness.api.getManifest("$url/manifest.json") } throws IOException("offline")
        assertFalse(repo.refreshEnabledManifests())
        assertEquals(visible, repo.getInstalledAddons().first())
    }

    private fun newContext(): Context = mockk(relaxed = true)

    private data class Harness(
        val repository: AddonRepositoryImpl,
        val api: AddonApi,
        val preferences: AddonPreferences,
        val manifestCalls: AtomicInteger,
        val reachable: AtomicBoolean
    )

    private fun newRepository(
        userSetNames: kotlinx.coroutines.flow.Flow<Map<String, String>> = flowOf(emptyMap()),
        reachable: Boolean = false,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
        clock: () -> Long = System::currentTimeMillis,
        installedUrls: kotlinx.coroutines.flow.Flow<List<String>> = flowOf(listOf(addonUrl)),
        enabledStates: Map<String, Boolean> = emptyMap(),
        secondManifestGate: CompletableDeferred<Unit>? = null
    ): Harness {
        val manifestCalls = AtomicInteger()
        val isReachable = AtomicBoolean(reachable)
        val api = mockk<AddonApi>()
        coEvery { api.getManifest(any()) } coAnswers {
            manifestCalls.incrementAndGet()
            if (!isReachable.get()) throw IOException("offline")
            val id = if (firstArg<String>() == "https://second.example/manifest.json") {
                secondManifestGate?.await()
                "second-addon"
            } else "test-addon"
            Response.success(AddonManifestDto(id = id, name = REAL_NAME, version = REAL_VERSION))
        }

        val preferences = mockk<AddonPreferences>()
        every { preferences.installedAddonUrls } returns installedUrls
        every { preferences.userSetNames } returns userSetNames
        every { preferences.addonEnabledStates } returns flowOf(enabledStates)
        coEvery { preferences.removeAddon(any()) } returns true

        return Harness(
            api = api,
            repository = AddonRepositoryImpl(
                api = api,
                preferences = preferences,
                addonSyncService = mockk<AddonSyncService>(relaxed = true),
                authManager = mockk<AuthManager>(relaxed = true),
                context = newContext(),
                dispatcher = dispatcher,
                clock = clock
            ),
            preferences = preferences,
            manifestCalls = manifestCalls,
            reachable = isReachable
        )
    }
}
