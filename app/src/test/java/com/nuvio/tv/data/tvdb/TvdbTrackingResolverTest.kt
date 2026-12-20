package com.nuvio.tv.data.tvdb

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.di.NetworkModule
import com.nuvio.tv.core.tmdb.TmdbLocalKeyInterceptor
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.tracking.*
import com.nuvio.tv.data.mdblist.*
import com.nuvio.tv.data.mapper.toDomain
import com.nuvio.tv.data.remote.api.*
import com.nuvio.tv.data.remote.dto.trakt.*
import com.nuvio.tv.data.repository.*
import com.nuvio.tv.domain.model.tvdbPlaybackContext
import com.nuvio.tv.domain.model.sourceEpisode
import com.nuvio.tv.domain.model.sourceSeason
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.RecordedRequest
import retrofit2.Response

class TvdbTrackingResolverTest {
    private val store = mockk<TvdbOrderStore> {
        coEvery { selected(1, any()) } returns TvdbOrderPreference(78874, "dvd")
    }
    private val overlay = mockk<TvdbEpisodeResolver>()
    private val source = mockk<MetaRepositoryImpl>()
    private val profiles = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
    private val trakt = mockk<TraktApi>()
    private val auth = mockk<TraktAuthService>()
    private val tmdb = mockk<TmdbApi>()
    private val tmdbService = mockk<TmdbService>()
    private val resolver = TvdbTrackingResolver(store, dagger.Lazy { overlay }, source, profiles, trakt, auth, tmdb, tmdbService,
        simkl = dagger.Lazy { fixtureSimkl(78874, 297994L to com.nuvio.tv.domain.model.EpisodeCoordinates(2, 9)) })
    private val original = tvdbFixtureMeta(tvdbFixtureSource())
    private val effective = tvdbEpisodeOverlay(original, 78874, tvdbFixtureOrder())
    private val reference = buildTrackingMediaReference("series", original.id, "tt0303461:1:4", "Firefly",
        seasonNumber = 1, episodeNumber = 4, episodeTitle = "Shindig")

    private suspend fun assertLiveScrobbleDelivery(provider: TrackingProviderId, expected: TrackingMediaReference) {
        val adapter = mockk<TrackingScrobbler>(relaxed = true)
        every { adapter.providerId } returns provider
        val registry = mockk<TrackingProviderRegistry> {
            every { connectedScrobblers() } returns listOf(adapter)
        }
        val coordinator = TrackingScrobbleCoordinator(registry, resolver)
        for ((action, percent) in listOf(TrackingScrobbleAction.START to 0.0,
            TrackingScrobbleAction.PAUSE to 37.5, TrackingScrobbleAction.STOP to 37.5)) {
            assertTrue(coordinator.scrobble(action, TrackingScrobbleEvent(reference, percent)).isEmpty())
            coVerify(exactly = 1) { adapter.scrobble(action, TrackingScrobbleEvent(expected, percent)) }
        }
        assertEquals("tt0303461:1:4", reference.catalog!!.videoId)
    }

    private fun prepare() {
        every { source.getCachedMeta("series", original.id) } returns original
        coEvery { overlay.apply(1, original) } returns effective
    }

    @Test fun `unrelated MDBList playback cannot block selected order history or request the whole catalogue`() = runTest {
        prepare()
        val watched = com.nuvio.tv.domain.model.WatchProgress(original.id, "series", "Firefly", null, null, null,
            "${original.id}:1:6", 1, 6, "Shindig", 100, 100, 100, tvdbEpisodeId = 297994,
            trackingProviderId = "mdblist", source = com.nuvio.tv.domain.model.WatchProgress.SOURCE_REMOTE_HISTORY)
        val other = watched.copy(contentId = "tt9999999", tvdbEpisodeId = 99999999, position = 15,
            source = com.nuvio.tv.domain.model.WatchProgress.SOURCE_REMOTE_PLAYBACK)
        val movie = other.copy(contentType = "movie", season = null, episode = null)
        val result = resolver.projectProgress(1, original.id, emptyMap(), listOf(watched, movie, other))
        assertTrue(result.getValue(1 to 4).isCompleted())
        confirmVerified(tmdb, tmdbService)
    }

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun `MDBList scrobble mapping scans a large library off the caller UI thread`() = runTest {
        prepare()
        val ui = kotlinx.coroutines.newSingleThreadContext("test-player-ui")
        val native = com.nuvio.tv.data.mdblist.MdbListMedia(com.nuvio.tv.data.mdblist.MdbListIds(
            imdb = original.id, tvdb = 78874, tmdb = 1437))
        val relevant = com.nuvio.tv.data.mdblist.MdbListWatchedRecord(
            com.nuvio.tv.data.mdblist.MdbListItemType.EPISODE, native, "2026-01-01", 1, 6, "Shindig",
            episodeTmdbId = 349207, episodeTvdbId = 297994)
        val unrelated = (1..20_000).map { relevant.copy(episodeTvdbId = 10_000_000L + it, episodeTitle = "Unrelated $it") }
        val mdb = mockk<com.nuvio.tv.data.mdblist.MdbListSyncRepository>()
        coEvery { mdb.ensureLoaded() } coAnswers {
            assertFalse("Library work ran on player UI thread", Thread.currentThread().name.contains("test-player-ui"))
            null
        }
        every { mdb.state } returns MutableStateFlow(com.nuvio.tv.data.mdblist.MdbListSyncState(
            snapshot = com.nuvio.tv.data.mdblist.MdbListSyncSnapshot(1, watched = unrelated + relevant)))
        val isolated = TvdbTrackingResolver(store, dagger.Lazy { overlay }, source, profiles, trakt, auth, tmdb, tmdbService,
            mdbList = dagger.Lazy { mdb })
        try {
            val target = kotlinx.coroutines.withContext(ui) { isolated.resolve(1, TrackingProviderId.MDBLIST, reference) }
            assertNotNull(target)
            assertEquals(1 to 6, target!!.episode!!.let { it.season to it.number })
            assertEquals(original.id, target.catalog!!.contentId)
            // No public metadata requests or account mutations are needed for verified synced correspondence.
            confirmVerified(trakt, auth, tmdb, tmdbService)
        } finally { ui.close() }
    }

    @Test fun `captured Provider Default bypasses TVDB even after the selected order changes`() = runTest {
        val captured = reference.copy(catalog = reference.catalog!!.copy(providerDefault = true))
        assertSame(captured, resolver.resolve(1, TrackingProviderId.TRAKT, captured))
        confirmVerified(store, overlay, source, trakt, auth, tmdb, tmdbService)
    }

    @Test fun `captured TVDB identity resolves in its own order after returning to Provider Default`() = runTest {
        prepare()
        coEvery { store.selected(1, any()) } returns null
        coEvery { store.knownSeries(1, any()) } returns 78874
        coEvery { overlay.forOrder(1, original, TvdbOrderPreference(78874, "dvd")) } returns effective
        val video = effective.videos.single { it.title == "Shindig" }
        val captured = reference.copy(catalog = reference.catalog!!.copy(tvdbContext = video.tvdbPlaybackContext()))
        val result = resolver.resolve(1, TrackingProviderId.SIMKL, captured)!!
        assertEquals(2 to 9, result.episode!!.let { it.season to it.number })
        assertEquals("tt0303461:1:4", captured.catalog!!.videoId)
        coVerify(exactly = 1) { overlay.forOrder(1, original, TvdbOrderPreference(78874, "dvd")) }
    }

    @Test fun `short combined playback never reaches destination resolution or tracking`() = runTest {
        val guarded = reference.copy(catalog = reference.catalog!!.copy(tvdbCoverageVerified = false))
        assertTrue(resolver.resolveAll(1, TrackingProviderId.TRAKT, guarded, completed = true)!!.isEmpty())
        confirmVerified(store, overlay, source, trakt, auth, tmdb, tmdbService)
    }

    @Test fun `provider default does no online identity resolution`() = runTest {
        coEvery { store.selected(1, any()) } returns null
        assertSame(reference, resolver.resolve(1, TrackingProviderId.TRAKT, reference))
        confirmVerified(overlay, source, trakt, auth, tmdb, tmdbService)
    }

    @Test fun `local identity annotation requires a corroborating title and never guesses remote identities`() = runTest {
        coEvery { store.sources(1, 78874) } returns mapOf(297994L to TvdbSourceReference(297994,
            "tt0303461:1:6", com.nuvio.tv.domain.model.EpisodeCoordinates(1, 6), "shindig"))
        val progress = com.nuvio.tv.domain.model.WatchProgress(original.id, "series", "Firefly", null, null, null,
            "tt0303461:1:6", 1, 6, "Shindig", 50, 100, 1)
        assertEquals(297994L, resolver.identifyProgress(1, progress).tvdbEpisodeId)
        assertNull(resolver.identifyProgress(1, progress.copy(episodeTitle = "Different episode")).tvdbEpisodeId)
        assertNull(resolver.identifyProgress(1, progress.copy(source = "trakt_history")).tvdbEpisodeId)
        confirmVerified(overlay, source, trakt, auth, tmdb, tmdbService)
    }

    @Test fun `Simkl receives verified aired numbering and stable episode ID`() = runTest {
        prepare()
        val result = resolver.resolve(1, TrackingProviderId.SIMKL, reference)!!
        assertEquals(297994L, result.episode?.tvdbId)
        assertEquals(9, result.episode?.number)
        assertEquals(2, result.episode?.season)
        assertEquals("simkl", result.episode?.numberingProvider)
        assertEquals("78874", result.ids.tvdb)
        assertLiveScrobbleDelivery(TrackingProviderId.SIMKL, result)
    }

    @Test fun `Trakt search must confirm the exact TVDB episode`() = runTest {
        prepare()
        coEvery { auth.executeAuthorizedRequest<List<TraktSearchResultDto>>(any()) } coAnswers {
            firstArg<suspend (String) -> Response<List<TraktSearchResultDto>>>().invoke("fixture")
        }
        coEvery { trakt.searchById("fixture", "imdb", original.id, "show") } returns Response.success(listOf(
            TraktSearchResultDto(show = TraktShowDto(ids = TraktIdsDto(tvdb = 78874, trakt = 100)))))
        coEvery { trakt.getShowSeasons("fixture", "100", "episodes,full") } returns Response.success(listOf(
            TraktSeasonDto(number = 2, episodes = listOf(TraktEpisodeDto(title = "Shindig", season = 2, number = 9,
                ids = TraktIdsDto(tvdb = 297994, trakt = 42))))))
        val result = resolver.resolve(1, TrackingProviderId.TRAKT, reference)!!
        assertEquals(2, result.episode?.season)
        assertEquals(9, result.episode?.number)
        assertEquals(42, result.episode?.traktId)
        assertEquals("trakt", result.episode?.numberingProvider)
        assertLiveScrobbleDelivery(TrackingProviderId.TRAKT, result)
    }

    @Test fun `MDBList uses TMDB episode coordinates only after parent confirmation`() = runTest {
        prepare()
        every { tmdbService.apiKey() } returns "fixture"
        coEvery { tmdb.findByExternalId("297994", "fixture", "tvdb_id") } returns Response.success(
            TmdbFindResponse(tvEpisodeResults = listOf(TmdbFindResult(44, name = "Shindig", showId = 1437, seasonNumber = 1, episodeNumber = 4))))
        coEvery { tmdb.getTvExternalIds(1437, "fixture") } returns Response.success(TmdbExternalIdsResponse(1437, tvdbId = 78874))
        val result = resolver.resolve(1, TrackingProviderId.MDBLIST, reference)!!
        assertEquals(4, result.episode?.number)
        assertEquals(44L, result.episode?.tmdbId)
        assertFalse(result.episode!!.usesTvdbSeasonMapping)
        assertLiveScrobbleDelivery(TrackingProviderId.MDBLIST, result)
    }

    @Test fun `MDBList completion without an episode title or TVDB ID resolves against its own parent`() = runTest {
        val orders = officeOrderFixtures()
        val office = recordedProvider(orders.getValue("official"))
        val extended = tvdbEpisodeOverlay(office, 73244, orders.getValue("alttwo"))
        every { source.getCachedMeta("series", office.id) } returns office
        coEvery { overlay.apply(1, office) } returns extended
        val row = com.nuvio.tv.domain.model.WatchProgress(office.id, "series", "The Office", null, null, null,
            "${office.id}:7:3", 7, 3, null, 100, 100, 100, trackingProviderId = "mdblist",
            source = com.nuvio.tv.domain.model.WatchProgress.SOURCE_REMOTE_HISTORY)
        every { tmdbService.apiKey() } returns ""
        coEvery { tmdbService.ensureTmdbId(office.id, "series") } returns "2316"
        MockWebServer().use { server ->
            val interceptor = TmdbLocalKeyInterceptor({ "profile-test-key" }, server.hostName)
            val api = NetworkModule.provideTmdbRetrofit(interceptor, NetworkModule.provideMoshi()).newBuilder()
                .baseUrl(server.url("/3/")).build().create(TmdbApi::class.java)
            val tracking = TvdbTrackingResolver(store, dagger.Lazy { overlay }, source, profiles, trakt, auth, api, tmdbService)
            for (incomingId in listOf(null, 3L)) {
                server.enqueue(MockResponse().setBody("""{"id":44,"tvdb_id":2825841}"""))
                server.enqueue(MockResponse().setBody("""{"tv_episode_results":[{"id":44,"name":"Andy's Play","air_date":"2010-10-07","show_id":2316,"season_number":7,"episode_number":3}]}"""))
                server.enqueue(MockResponse().setBody("""{"id":2316,"imdb_id":"${office.id}","tvdb_id":73244}"""))
                val history = tracking.projectProgress(1, office.id, emptyMap(), listOf(row.copy(tvdbEpisodeId = incomingId)))
                assertTrue(history.getValue(7 to 3).isCompleted())
                val next = com.nuvio.tv.ui.screens.detail.SeriesNextToWatch(mockk(relaxed = true))
                    .resolve(office.id, "series", office.name, extended.videos, true, null, history, emptySet(), false) { emptyMap() }
                assertEquals(7 to 4, next.nextSeason to next.nextEpisode)
                repeat(3) { assertEquals("profile-test-key", server.takeRequest().requestUrl!!.queryParameter("api_key")) }
            }
            assertEquals(6, server.requestCount)
        }
    }

    @Test fun extendedCutRewatchPostsOneMdbListCompletionWithProfileKey() = runTest {
        val orders = officeOrderFixtures()
        val office = recordedProvider(orders.getValue("official")).copy(name = "The Office")
        val extended = tvdbEpisodeOverlay(office, 73244, orders.getValue("alttwo"))
        val video = extended.videos.single { it.episodeIdentity?.tvdbEpisodeId == 10719834L }
        val media = buildTrackingMediaReference("series", office.id, video.id, office.name,
            seasonNumber = video.sourceSeason, episodeNumber = video.sourceEpisode, episodeTitle = video.title)
        val playback = media.copy(catalog = media.catalog!!.copy(tvdbContext = requireNotNull(video.tvdbPlaybackContext())))
        every { source.getCachedMeta("series", office.id) } returns office
        coEvery { store.knownSeries(1, listOf(office.id)) } returns 73244
        coEvery { overlay.forOrder(1, office, TvdbOrderPreference(73244, "alttwo")) } returns extended
        every { tmdbService.apiKey() } returns ""

        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.engine.intercept = { request ->
            if (request.path == "/tvdb/show/73244/") harness.http.engine.responses.addFirst(MdbListHttpResponse(404, "{}"))
        }
        // A compact watched row identifies the previous play but lacks a title to verify the selected cut.
        val previous = mdbListTestEpisode(7, 4, watchedAt = "2017-01-01T00:00:00Z").copy(
            media = MdbListMedia(MdbListIds(imdb = office.id, tmdb = 2316, tvdb = 73244)),
            episodeTvdbId = 2878671, episodeTmdbId = 170269)
        harness.seed(harness.snapshot().copy(watched = listOf(previous)))
        harness.repository.ensureLoaded()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = requireNotNull(request.requestUrl)
                    if (url.queryParameter("api_key") != "profile-test-key") return MockResponse().setResponseCode(401)
                    return when (url.encodedPath) {
                        "/3/find/2878671" -> MockResponse().setBody("""{"tv_episode_results":[{"id":170269,"name":"Sex Ed",
                            "air_date":"2010-10-14","show_id":2316,"season_number":7,"episode_number":4}]}""")
                        "/3/tv/2316/external_ids" -> MockResponse().setBody("""{"id":2316,"imdb_id":"${office.id}","tvdb_id":73244}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val interceptor = TmdbLocalKeyInterceptor({ "profile-test-key" }, server.hostName)
            val api = NetworkModule.provideTmdbRetrofit(interceptor, NetworkModule.provideMoshi()).newBuilder()
                .baseUrl(server.url("/3/")).build().create(TmdbApi::class.java)
            val resolver = TvdbTrackingResolver(store, dagger.Lazy { overlay }, source, profiles, trakt, auth, api,
                tmdbService, mdbList = dagger.Lazy { harness.repository })
            val adapter = MdbListTrackingScrobbler(harness.http.store, harness.repository,
                MdbListScrobbleService(harness.http.api, harness.repository),
                MdbListEpisodeMappingService(mockk(), api, tmdbService, profiles, store), mockk<com.nuvio.tv.data.local.TraktSettingsDataStore> { every { mdbListWatchedThresholdPercent } returns kotlinx.coroutines.flow.flowOf(80) })
            val registry = mockk<TrackingProviderRegistry> { every { connectedScrobblers() } returns listOf(adapter) }
            val coordinator = TrackingScrobbleCoordinator(registry, resolver)
            suspend fun stopAt(percent: Double) {
                val failures = coordinator.scrobble(TrackingScrobbleAction.STOP,
                    TrackingScrobbleEvent(playback, percent, hasPlaybackSession = true, playbackId = 42))
                assertTrue("MDBList requests=${harness.http.engine.requests.size}, failures=$failures", failures.isEmpty())
            }
            harness.http.reply(body = """{"action":"pause","progress":35,"paused_at":"$MDBLIST_TEST_TIME"}""")
            stopAt(35.0)
            assertEquals(previous.watchedAt, harness.repository.currentSnapshot()!!.watched.single().watchedAt)
            assertEquals(35f, harness.repository.currentSnapshot()!!.playback.single().progress, 0f)

            harness.http.reply(body = """{"action":"scrobble","progress":80,"watched_at":"$MDBLIST_TEST_TIME"}""")
            stopAt(80.0)
            stopAt(100.0)
            val requests = harness.http.engine.requests.filter { it.path.startsWith("/v2/scrobble/") }
            assertEquals(listOf("/v2/scrobble/stop", "/v2/scrobble/stop"), requests.map { it.path })
            assertEquals(listOf(35.0, 80.0), requests.map { request ->
                val body = mdbListResponseElement(request.body).objectValue()
                val show = requireNotNull(body.objectValue("show"))
                assertEquals(office.id, show.objectValue("ids")?.text("imdb"))
                assertEquals(7 to 4, show.integer("season") to show.integer("episode"))
                requireNotNull(body.text("progress")).toDouble()
            })
            val snapshot = requireNotNull(harness.repository.currentSnapshot())
            assertEquals(MDBLIST_TEST_TIME, snapshot.watched.single().watchedAt)
            assertTrue(snapshot.playback.isEmpty())
        }
    }

    @Test fun keylessOfficeCompletionUsesTheVerifiedStandardEpisodeAndMdbListSeason() = runTest {
        val orders = officeOrderFixtures()
        val original = recordedProvider(orders.getValue("official"))
        val dto = com.nuvio.tv.data.remote.dto.VideoDto(id = "${original.id}:7:4", season = 7, episode = 4,
            name = "Sex Ed", released = "2001-01-31T22:00:00Z", tvdbEpisodeId = "2878671")
        val office = original.copy(name = "The Office", videos = original.videos.map {
            if (it.id == dto.id) dto.toDomain() else it
        })
        val extended = tvdbEpisodeOverlay(office, 73244, orders.getValue("alttwo"))
        val video = extended.videos.single { it.episodeIdentity?.tvdbEpisodeId == 10719834L }
        val context = requireNotNull(video.tvdbPlaybackContext())
        assertTrue(video.episodeIdentity!!.contentVerified)
        val media = buildTrackingMediaReference("series", office.id, video.id, office.name,
            seasonNumber = video.sourceSeason, episodeNumber = video.sourceEpisode, episodeTitle = video.title)
        every { source.getCachedMeta("series", office.id) } returns office
        coEvery { store.knownSeries(1, listOf(office.id)) } returns 73244
        coEvery { overlay.forOrder(1, office, TvdbOrderPreference(73244, "alttwo")) } returns extended
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.seed(harness.snapshot().copy(watched = emptyList()))
        harness.repository.ensureLoaded()
        val resolver = TvdbTrackingResolver(store, dagger.Lazy { overlay }, source, profiles, trakt, auth,
            tmdb, tmdbService, mdbList = dagger.Lazy { harness.repository })
        val adapter = MdbListTrackingScrobbler(harness.http.store, harness.repository,
            MdbListScrobbleService(harness.http.api, harness.repository),
            MdbListEpisodeMappingService(mockk(), tmdb, tmdbService, profiles, store), mockk<com.nuvio.tv.data.local.TraktSettingsDataStore> { every { mdbListWatchedThresholdPercent } returns kotlinx.coroutines.flow.flowOf(80) })
        val coordinator = TrackingScrobbleCoordinator(mockk { every { connectedScrobblers() } returns listOf(adapter) }, resolver)
        harness.http.reply(body = """{"ids":{"imdb":"tt0386676","tvdb":73244,"tmdb":2316}}""")
        harness.http.reply(404)
        harness.http.reply(body = """{"tmdb":2316,"season":7,"episodes":[{"episode":4,"tmdb":170269,"air_date":"2010-10-14"}]}""")
        val event = TrackingScrobbleEvent(media.copy(catalog = media.catalog!!.copy(tvdbContext = context)), 80.0, playbackId = 7)
        for (play in listOf(event, event.copy(playbackId = 8))) {
            harness.http.reply(body = """{"action":"scrobble","progress":80,"watched_at":"$MDBLIST_TEST_TIME"}""")
            assertTrue(coordinator.scrobble(TrackingScrobbleAction.STOP, play).isEmpty())
        }
        assertEquals(listOf("/tvdb/show/73244/", "/shows/2316/tvdb-map", "/shows/2316/seasons/7/air-dates",
            "/v2/scrobble/stop", "/v2/scrobble/stop"), harness.http.engine.requests.map { it.path })
        val watched = harness.repository.currentSnapshot()!!.watched.single()
        assertEquals(7 to 4, watched.season to watched.episode)
        assertEquals(170269L, watched.episodeTmdbId)
        confirmVerified(tmdb, tmdbService)
    }

    @Test fun mdbListNumberingMapPreservesMergedCoverageAndRejectsUnverifiedSlots() = runTest {
        val orders = officeOrderFixtures()
        val office = recordedProvider(orders.getValue("official"))
        val extended = tvdbEpisodeOverlay(office, 73244, orders.getValue("alttwo"))
        val harness = MdbListSyncTestHarness(backgroundScope)
        val catalogue = harness.repository.episodeCatalogue
        harness.http.reply(body = """{"ids":{"imdb":"tt0386676","tvdb":73244,"tmdb":2316}}""")
        harness.http.reply(body = """{"tmdb":2316,"tvdb":73244,"episodes":[
            {"season":7,"episode":3,"tmdb_season":3,"tmdb_episode":9},
            {"season":7,"episode":4,"tmdb_season":3,"tmdb_episode":9},
            {"season":7,"episode":5,"tmdb_season":3,"tmdb_episode":10,"spans":2}]}""")
        val target = catalogue.targets(extended, setOf(2878671L)).single()
        assertEquals(3 to 9, target.episode.season to target.episode.number)
        assertEquals(setOf(2825841L, 2878671L), target.contentIds)
        assertTrue(eligibleTvdbTargets(setOf(2878671L), listOf(target), true, emptySet()).isEmpty())
        assertTrue(catalogue.targets(extended, setOf(2948651L)).isEmpty())
        assertEquals(2, harness.http.engine.requests.size)
    }

    @Test fun missingMdbListMapDoesNotTurnAmbiguousDatesOrAConflictingParentIntoAWatchedEpisode() = runTest {
        val orders = officeOrderFixtures()
        val original = recordedProvider(orders.getValue("official"))
        val office = original.copy(videos = original.videos.map { video ->
            if (video.season == 7 && video.episode == 4) video.copy(providerTvdbEpisodeId = 2878671L) else video
        })
        val extended = tvdbEpisodeOverlay(office, 73244, orders.getValue("alttwo"))
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = """{"ids":{"imdb":"tt0386676","tvdb":73244,"tmdb":2316}}""")
        harness.http.reply(404)
        harness.http.reply(body = """{"tmdb":2316,"season":7,"episodes":[
            {"episode":4,"tmdb":170269,"air_date":"2010-10-14"},{"episode":5,"tmdb":170270,"air_date":"2010-10-14"}]}""")
        assertTrue(harness.repository.episodeCatalogue.targets(extended, setOf(2878671)).isEmpty())
        harness.switch(2, 84)
        harness.http.reply(body = """{"ids":{"imdb":"tt0386676","tvdb":999,"tmdb":2316}}""")
        assertTrue(harness.repository.episodeCatalogue.targets(extended, setOf(2878671)).isEmpty())
        assertEquals(4, harness.http.engine.requests.size)
    }

    @Test fun addonWithOnlyTitleAndAirDateUsesMdbListNativeSlotEvenWhenItsOwnOrderDiffers() = runTest {
        val orders = officeOrderFixtures()
        val base = recordedProvider(orders.getValue("official"))
        val original = base.copy(videos = base.videos.map { video ->
            if (video.season == 7 && video.episode == 4) video.copy(id = "${base.id}:27:14", season = 27, episode = 14)
            else video
        })
        val extended = tvdbEpisodeOverlay(original, 73244, orders.getValue("alttwo"))
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = """{"ids":{"imdb":"tt0386676","tvdb":73244,"tmdb":2316}}""")
        harness.http.reply(404)
        harness.http.reply(body = """{"tmdb":2316,"season":7,"episodes":[{"episode":4,"tmdb":170269,"air_date":"2010-10-14"}]}""")
        val target = harness.repository.episodeCatalogue.targets(extended, setOf(2878671)).single()
        assertEquals(7 to 4, target.episode.season to target.episode.number)
        assertEquals(170269L, target.episode.tmdbId)
    }

    @Test fun `an ID collision with another show or unrelated content never scrobbles`() = runTest {
        prepare()
        coEvery { auth.executeAuthorizedRequest<List<TraktSearchResultDto>>(any()) } coAnswers {
            firstArg<suspend (String) -> Response<List<TraktSearchResultDto>>>().invoke("fixture")
        }
        coEvery { trakt.searchById("fixture", "imdb", original.id, "show") } returns Response.success(listOf(
            TraktSearchResultDto(show = TraktShowDto(ids = TraktIdsDto(tvdb = 78874, trakt = 100)))))
        coEvery { trakt.getShowSeasons("fixture", "100", "episodes,full") } returns Response.success(listOf(
            TraktSeasonDto(number = 0, episodes = listOf(TraktEpisodeDto(title = "An unrelated special", season = 0, number = 100,
                ids = TraktIdsDto(tvdb = 297994, trakt = 999))))))
        assertNull(resolver.resolve(1, TrackingProviderId.TRAKT, reference))
        coVerify(exactly = 1) { trakt.getShowSeasons("fixture", "100", "episodes,full") }
    }

    @Test fun `failed overlay never submits fallback numeric tracking`() = runTest {
        prepare()
        coEvery { overlay.apply(1, original) } returns original
        assertNull(resolver.resolve(1, TrackingProviderId.TRAKT, reference))
        confirmVerified(trakt, auth, tmdb)
    }

    @Test fun `missing Simkl correspondence withholds alternate episode numbers`() = runTest {
        prepare()
        val guarded = TvdbTrackingResolver(store, dagger.Lazy { overlay }, source, profiles, trakt, auth, tmdb, tmdbService,
            simkl = dagger.Lazy { fixtureSimkl(78874) })
        assertNull(guarded.resolve(1, TrackingProviderId.SIMKL, reference))
    }

    @Test fun `MDBList rejects a same-show TVDB collision with unrelated episode content`() = runTest {
        prepare()
        every { tmdbService.apiKey() } returns "fixture"
        coEvery { tmdb.findByExternalId("297994", "fixture", "tvdb_id") } returns Response.success(
            TmdbFindResponse(tvEpisodeResults = listOf(TmdbFindResult(44, name = "Unrelated special", showId = 1437, seasonNumber = 0, episodeNumber = 100))))
        coEvery { tmdb.getTvExternalIds(1437, "fixture") } returns Response.success(TmdbExternalIdsResponse(1437, tvdbId = 78874))
        assertNull(resolver.resolve(1, TrackingProviderId.MDBLIST, reference))
    }

    @Test fun `resume repository projection cannot transfer a remote slot to another episode`() = runTest {
        prepare()
        val progress = com.nuvio.tv.domain.model.WatchProgress(original.id, "series", "Firefly", null, null, null,
            "tt0303461:1:1", 1, 1, null, 50, 100, 1, tvdbEpisodeId = 297994)
        val result = resolver.projectProgress(1, original.id, mapOf((1 to 1) to progress))
        assertEquals(297994L, result[1 to 4]?.tvdbEpisodeId)
        assertNull(result[1 to 1])
        coEvery { overlay.apply(1, original) } returns original
        assertTrue(resolver.projectProgress(1, original.id, mapOf((1 to 1) to progress)).isEmpty())
    }
}
