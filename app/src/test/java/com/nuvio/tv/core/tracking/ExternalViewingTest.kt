package com.nuvio.tv.core.tracking

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class ExternalViewingTest {
    @Test fun externalFanoutIsIndependentOfTheReadSourceAndIsolatesAccountChanges() = runTest {
        val sent = mutableListOf<TrackingProviderId>()
        val providers = TrackingProviderId.entries.map { id ->
            object : TrackingProvider {
                override val descriptor = TrackingProviderDescriptor(id,id.storageId,setOf(TrackingCapability.SCROBBLE))
                override val isAuthenticated = MutableStateFlow(true)
                override val scrobbler = object : TrackingScrobbler {
                    override val providerId = id
                    override suspend fun scrobble(action: TrackingScrobbleAction, event: TrackingScrobbleEvent) {
                        sent += id
                        if (id == TrackingProviderId.SIMKL) error("offline")
                    }
                }
            }
        }
        val coordinator = TrackingScrobbleCoordinator(TrackingProviderRegistry(providers))
        val event = TrackingScrobbleEvent(buildTrackingMediaReference("movie","tt1234567"),32.0,allowCompletion = false)
        suspend fun send(reports: Set<TrackingProviderId>, revoked: TrackingProviderId? = null): List<TrackingProviderId> {
            sent.clear()
            val failures = withContext(ExternalDestinations(reports, { it != revoked }, { _,_ -> })) {
                coordinator.scrobble(TrackingScrobbleAction.PAUSE,event)
            }
            assertEquals(reports - setOfNotNull(revoked), sent.toSet())
            assertEquals(sent.size,sent.distinct().size)
            return failures.map { it.providerId }
        }
        for (id in TrackingProviderId.entries) send(setOf(id))
        val all = TrackingProviderId.entries.toSet()
        assertEquals(listOf(TrackingProviderId.SIMKL),send(all))
        assertTrue(send(all,TrackingProviderId.SIMKL).isEmpty())
        assertTrue(send(emptySet()).isEmpty())
        val modes = mapOf(TrackingProviderId.TRAKT to ExternalMode.IMPORT, TrackingProviderId.SIMKL to ExternalMode.REPORT,
            TrackingProviderId.MDBLIST to ExternalMode.OFF)
        assertEquals(listOf(TrackingProviderId.SIMKL), send(modes.filterValues { it == ExternalMode.REPORT }.keys))
        sent.clear()
        coordinator.scrobble(TrackingScrobbleAction.PAUSE,event)
        assertEquals(all,sent.toSet())
    }

    private val episode = "tt1234567:1:2"
    @Test fun matchingRequiresATitleAndExactEpisode() {
        fun check(id: String? = episode, label: String = "Pilot", ad: Boolean = false, video: Boolean = true) =
            verifiedExternalTitle(id,label,1_800_000,ad,episode,video)
        assertEquals(episode,check()?.videoId)
        for (prefix in listOf("episode","series","imdb")) assertEquals(episode,check("$prefix:$episode")?.videoId)
        assertNull(check("movie:$episode"))
        assertNull(check("episode:tt1234567:1:3"))
        assertNull(check("provider:$episode"))
        assertNull(check("tt1234567"))
        assertNull(check("tt1234567:1:3"))
        assertNull(check(null))
        assertNull(check(label = ""))
        assertNull(check(label = "Movie preview"))
        assertNull(check(label = "Trailer"))
        assertNull(check(ad = true))
        assertNull(check(video = false))
        assertNull(verifiedExternalTitle(episode,"Pilot",45_000,false,null,true))
    }
    @Test fun recentLaunchCanMatchAnOpaqueMovieIdWithoutTrustingTheLaunchAlone() {
        fun match(label: String, id: String? = "100066409", ad: Boolean = false, duration: Long = 6_000_000L) =
            launchedExternalTitle("tt0102685", "Point Break", id, label, duration, ad)
        assertEquals("tt0102685", match("Point Break")?.videoId)
        assertEquals("tt0102685", match("POINT BREAK", null)?.videoId)
        assertNull(match("Point Break", "movie:tt2058673"))
        assertNull(match("Point Break · S1 E2"))
        assertNull(match("Point Break · Trailer"))
        assertNull(match("Point Break", ad = true))
        assertNull(match("Point Break", duration = 60_000))
        assertNull(match("Another movie"))
        assertNull(match(""))
    }

    @Test fun opaqueEpisodeRequiresTheCorrectSeriesAndEpisode() {
        fun match(label: String) = launchedExternalTitle(episode, "Mr. Bean", "443846", label, 1_500_000L, false)
        assertEquals(episode, match("Mr. Bean · S01E02 · The Return of Mr. Bean")?.videoId)
        assertEquals(episode, match("Mr. Bean - Season 1 Episode 2")?.videoId)
        assertNull(match("Mr. Bean"))
        assertNull(match("Another show · S1 E2"))
        assertNull(match("Mr. Bean · S1 E1"))
        assertNull(match("Mr. Bean · S1 E2 S2 E3"))
    }

    @Test fun adBreakStopsTheCompletionClock() {
        val clock = ViewingClock()
        for (i in 86..89) assertFalse(clock.advance(i * 10_000L, 1_000_000L, true, i * 10_000L, 90.0))
        clock.interrupt()
        assertFalse(clock.advance(900_000L, 1_000_000L, true, 900_000L, 90.0))
    }

    @Test fun firstSampleSeekSessionGapAndPausedTimeDoNotComplete() {
        val clock = ViewingClock()
        assertFalse(clock.advance(910_000,1_000_000,true,0,90.0))
        assertFalse(clock.advance(200_000,1_000_000,true,2000,90.0))
        assertFalse(clock.advance(950_000,1_000_000,true,4000,90.0))
        assertFalse(clock.advance(899_000,1_000_000,false,6000,90.0))
        assertFalse(clock.advance(901_000,1_000_000,true,8000,90.0))
        assertFalse(clock.advance(990_000,1_000_000,true,97000,90.0))
    }
    @Test fun uninterruptedViewingCrossesOnceAndRespectsSourceThreshold() {
        for (boundary in listOf(80,90,95)) {
            val clock = ViewingClock()
            val completed = (0..100).filter { clock.advance(it * 10_000L,1_000_000,true,it * 10_000L,boundary.toDouble()) }
            assertEquals(listOf(boundary),completed)
        }
    }
}
