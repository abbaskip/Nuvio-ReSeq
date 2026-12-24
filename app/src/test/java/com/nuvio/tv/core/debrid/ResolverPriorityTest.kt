package com.nuvio.tv.core.debrid

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.mapper.toDomain
import com.nuvio.tv.data.remote.dto.StreamClientResolveDto
import com.nuvio.tv.data.remote.dto.StreamDto
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ResolverPriorityTest {
    private val tb = DebridProviders.TORBOX_ID
    private val pm = DebridProviders.PREMIUMIZE_ID
    private val settings = MutableStateFlow(DebridSettings(
        enabled = true, torboxApiKey = "tb-key", premiumizeApiKey = "pm-key",
        resolverPriority = listOf(tb, pm), streamNameTemplate = "{service.shortName}"
    ))
    private val store = mockk<DebridSettingsDataStore>().also { every { it.settings } returns settings }
    private val local = mockk<LocalDebridService>()
    private val torbox = mockk<TorboxDirectDebridResolver>()
    private val premiumize = mockk<PremiumizeDirectDebridResolver>()
    private val resolver = DirectDebridResolver(store, torbox, mockk(), premiumize, local)
    private val availability = LocalDebridAvailabilityService(store, local)
    private val presentation = DebridStreamPresentation(store, mockk(), DebridStreamFormatter(DebridStreamTemplateEngine()))
    private val hash = "a".repeat(40)
    private val torrent = StreamDto(name = "2160p", infoHash = hash, fileIdx = 3).toDomain("AIOStreams", null)
    private val success = DirectDebridResolveResult.Success("https://example.test/movie", "movie.mkv", 123L)
    private val both = mapOf(hash to LocalDebridCachedItem("movie.mkv", 123L))

    private fun groups(vararg rows: Stream) = listOf(AddonStreams("AIOStreams", null, rows.toList()))
    private fun present(groups: List<AddonStreams>) =
        presentation.apply(groups, settings.value, includeBadgeMatches = false).single().streams

    @Test fun priorityPersistsPerProfileAndLegacySelectionRemainsSingle() = runTest {
        val active = MutableStateFlow(1)
        val manager = mockk<ProfileManager> { every { activeProfileId } returns active }
        val profiles = mutableMapOf<Int, MemoryStore>()
        val factory = mockk<ProfileDataStoreFactory> {
            every { get(any(), "debrid_settings") } answers { profiles.getOrPut(firstArg(), ::MemoryStore) }
        }
        fun data() = DebridSettingsDataStore(factory, manager)
        suspend fun order() = data().settings.first().activeResolverServices.map { it.provider.id }
        data().setPremiumizeApiKey("pm")
        data().setTorboxApiKey("tb")
        assertEquals(listOf(pm), order())
        data().setResolverPriority(listOf(tb, pm, tb, "unsupported"))
        assertEquals(listOf(tb, pm), order())
        active.value = 2
        assertTrue(order().isEmpty())
        active.value = 1
        data().setTorboxApiKey("")
        assertEquals(listOf(pm), order())
        data().setTorboxApiKey("reconnected")
        assertEquals(listOf(tb, pm), order())
        data().setResolverPriority(listOf(pm))
        assertEquals(listOf(pm), order())
    }

    @Test fun concurrentBatchesChooseByPriorityAndKeepDistinctPackFiles() = runTest {
        val firstStarted = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        coEvery { local.checkCached(any(), listOf(hash)) } coAnswers {
            val id = firstArg<DebridServiceCredential>().provider.id
            if (id == tb) {
                firstStarted.complete(Unit)
                secondStarted.await()
            } else {
                secondStarted.complete(Unit)
                firstStarted.await()
            }
            mapOf(hash to LocalDebridCachedItem(id, 100))
        }
        val checked = withTimeout(5000) {
            availability.annotateCachedAvailability(groups(torrent, torrent.copy(infoHash = hash.uppercase()), torrent.copy(fileIdx = 4)))
        }
        val rows = present(checked)
        assertEquals(listOf(3, 4), rows.map { it.fileIdx })
        assertEquals(listOf("TB", "TB"), rows.map { it.name })
        assertEquals(tb, rows.first().debridCacheStatus?.cachedName)
        coVerify(exactly = 2) { local.checkCached(any(), any()) }
        settings.value = settings.value.copy(resolverPriority = listOf(pm, tb))
        val reversed = present(availability.annotateCachedAvailability(checked))
        assertEquals("PM", reversed.first().name)
        assertEquals(pm, reversed.first().debridCacheStatus?.cachedName)
    }

    @Test fun secondaryHitSurvivesPrimaryOutageAndBothMissIsHidden() = runTest {
        coEvery { local.checkCached(any(), any()) } coAnswers {
            if (firstArg<DebridServiceCredential>().provider.id == tb) throw java.io.IOException()
            both
        }
        val row = present(availability.annotateCachedAvailability(groups(torrent))).single()
        assertEquals("PM", row.name)
        coEvery { premiumize.resolve(any(), null, null) } returns success
        assertTrue(resolver.resolve(row, null, null) is DirectDebridResolveResult.Success)
        coVerify(exactly = 0) { torbox.resolve(any(), any(), any()) }
        coEvery { local.checkCached(any(), any()) } returns emptyMap()
        val missed = availability.annotateCachedAvailability(groups(torrent))
        assertTrue(present(missed).isEmpty())
        assertEquals(DirectDebridResolveResult.NotCached, resolver.resolve(missed.single().streams.single(), null, null))
        coVerify(exactly = 1) { premiumize.resolve(any(), any(), any()) }
    }

    @Test fun cacheMissAndOutageStayUnknownAndSingleChecksUseBothProviders() = runTest {
        coEvery { local.checkCached(any(), any()) } coAnswers {
            if (firstArg<DebridServiceCredential>().provider.id == tb) emptyMap() else null
        }
        val row = availability.annotateCachedAvailability(groups(torrent)).single().streams.single()
        assertEquals(StreamDebridCacheState.UNKNOWN, row.debridCacheStatus?.state)
        coEvery { local.isCached(any(), hash) } coAnswers {
            if (firstArg<DebridServiceCredential>().provider.id == tb) false else null
        }
        assertNull(availability.isCached(hash))
        coEvery { local.isCached(match { it.provider.id == pm }, hash) } returns true
        assertEquals(true, availability.isCached(hash))
    }

    @Test fun resolutionFailureTriesSecondHitAndCachesTheActualProvider() = runTest {
        coEvery { local.checkCached(any(), any()) } returns both
        val row = present(availability.annotateCachedAvailability(groups(torrent))).single()
        coEvery { torbox.resolve(any(), 1, 2) } returns DirectDebridResolveResult.Stale
        coEvery { premiumize.resolve(any(), 1, 2) } returns success
        val played = (resolver.resolveToPlayableStream(row, 1, 2) as DirectDebridPlayableResult.Success).stream
        assertEquals(pm, played.debridCacheStatus?.providerId)
        assertEquals("PM", played.name)
        assertEquals(success.url, played.getStreamUrl())
        assertFalse(played.isTorrent())
        assertEquals(played, resolver.cachedPlayableStream(row, 1, 2))
        coVerifyOrder {
            torbox.resolve(match { it.clientResolve?.service == tb }, 1, 2)
            premiumize.resolve(match { it.clientResolve?.service == pm && it.clientResolve?.fileIdx == 3 }, 1, 2)
        }
        coVerify(exactly = 0) { local.isCached(any(), any()) }
        settings.value = settings.value.copy(resolverPriority = listOf(pm, tb))
        assertNull(resolver.cachedPlayableStream(row, 1, 2))
        resolver.resolve(row, 1, 2)
        coVerify(exactly = 1) { torbox.resolve(any(), any(), any()) }
        settings.value = settings.value.copy(premiumizeApiKey = "new-key")
        assertNull(resolver.cachedPlayableStream(row, 1, 2))
    }

    @Test fun failedServicesDoNotReturnTorrentForPlayback() = runTest {
        coEvery { local.isCached(any(), hash) } returns true
        coEvery { torbox.resolve(any(), null, null) } throws java.io.IOException()
        coEvery { premiumize.resolve(any(), null, null) } returns DirectDebridResolveResult.NotCached
        assertEquals(DirectDebridPlayableResult.Error, resolver.resolveToPlayableStream(torrent, null, null))
        coVerify(exactly = 1) { premiumize.resolve(any(), null, null) }
        assertNull(resolver.cachedPlayableStream(torrent, null, null))
    }

    @Test fun reversePrioritySkipsMissAndDoesNotRetryOnAnotherAccountAfterDisconnect() = runTest {
        settings.value = settings.value.copy(resolverPriority = listOf(pm, tb))
        coEvery { local.checkCached(any(), any()) } coAnswers {
            if (firstArg<DebridServiceCredential>().provider.id == pm) emptyMap() else both
        }
        coEvery { torbox.resolve(any(), null, null) } returns DirectDebridResolveResult.Error
        val row = present(availability.annotateCachedAvailability(groups(torrent))).single()
        assertEquals("TB", row.name)
        assertEquals(DirectDebridResolveResult.Error, resolver.resolve(row, null, null))
        coVerify(exactly = 0) { premiumize.resolve(any(), any(), any()) }
        coVerify(exactly = 0) { local.isCached(any(), any()) }

        coEvery { local.checkCached(any(), any()) } returns both
        val bothHit = present(availability.annotateCachedAvailability(groups(torrent))).single()
        assertEquals("PM", bothHit.name)
        coEvery { premiumize.resolve(any(), null, null) } coAnswers {
            settings.value = settings.value.copy(torboxApiKey = "")
            DirectDebridResolveResult.Stale
        }
        assertEquals(DirectDebridResolveResult.Stale, resolver.resolve(bothHit, null, null))
        coVerify(exactly = 1) { torbox.resolve(any(), any(), any()) }
    }

    @Test fun disabledResolverAndPlayableUrlsSkipCacheChecks() = runTest {
        val ready = torrent.copy(url = "https://example.test/play")
        assertEquals(groups(ready), availability.annotateCachedAvailability(groups(ready)))
        assertFalse(resolver.shouldResolveToPlayableStream(ready))
        settings.value = settings.value.copy(enabled = false)
        assertEquals(groups(torrent), availability.markChecking(groups(torrent)))
        assertEquals(groups(torrent), availability.annotateCachedAvailability(groups(torrent)))
        assertFalse(resolver.shouldResolveToPlayableStream(torrent))
        coVerify(exactly = 0) { local.checkCached(any(), any()) }
    }

    @Test fun directClientOffersCollapseInPriorityOrderAndFallbackUsesSameFile() = runTest {
        fun offer(id: String) = StreamDto(name = id, clientResolve = StreamClientResolveDto(
            service = id, type = "debrid", isCached = true, infoHash = hash, fileIdx = 3
        )).toDomain("AIOStreams", null)
        val row = present(groups(offer(pm), offer(tb))).single()
        assertEquals("TB", row.name)
        coEvery { torbox.resolve(any(), null, null) } returns DirectDebridResolveResult.NotCached
        coEvery { premiumize.resolve(any(), null, null) } returns success
        val played = (resolver.resolveToPlayableStream(row, null, null) as DirectDebridPlayableResult.Success).stream
        assertEquals("PM", played.name)
        assertEquals(pm, played.clientResolve?.service)
        assertEquals(3, played.getEffectiveFileIdx())
        settings.value = settings.value.copy(resolverPriority = listOf(tb))
        assertTrue(present(groups(offer(pm))).isEmpty())
        assertFalse(resolver.shouldResolveToPlayableStream(offer(pm)))
        assertEquals(DirectDebridResolveResult.NotCached, resolver.resolve(row, null, null))
        coVerify(exactly = 1) { premiumize.resolve(any(), any(), any()) }
    }

    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            transform(data.value).also { data.value = it }
    }
}
