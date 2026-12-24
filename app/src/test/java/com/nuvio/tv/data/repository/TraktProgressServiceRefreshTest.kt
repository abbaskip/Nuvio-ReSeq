package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.TraktAuthState
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchedSeriesStateHolder
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.remote.dto.trakt.TraktWatchedShowItemDto
import com.nuvio.tv.data.remote.dto.trakt.TraktShowDto
import com.nuvio.tv.data.remote.dto.trakt.TraktWatchedShowSeasonDto
import com.nuvio.tv.data.remote.dto.trakt.TraktWatchedShowEpisodeDto
import com.nuvio.tv.data.remote.dto.trakt.TraktIdsDto
import com.nuvio.tv.data.remote.dto.trakt.TraktLastActivitiesMediaDto
import com.nuvio.tv.data.remote.dto.trakt.TraktLastActivitiesResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktMovieDto
import com.nuvio.tv.data.remote.dto.trakt.TraktWatchedMovieItemDto
import com.nuvio.tv.data.remote.dto.trakt.TraktPlaybackItemDto
import com.nuvio.tv.domain.repository.MetaRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Response

class TraktProgressServiceRefreshTest {
    private val traktApi = mockk<TraktApi>()
    private val seedMode = MutableStateFlow(false)
    private var episodeTwoPlays = 1
    private val lastActivitiesCalls = AtomicInteger()
    private val playbackCalls = AtomicInteger()
    private val watchedMoviesCalls = AtomicInteger()
    private val watchedShowsCalls = AtomicInteger()

    @Volatile
    private var episodesWatchedAt = "2026-01-01T00:00:00.000Z"

    @Volatile
    private var lastActivitiesFails = false
    private var activityLimited = false

    @Volatile
    private var watchedShowsReply: Response<List<TraktWatchedShowItemDto>>? = null

    @Volatile
    private var playbackHangs = false

    @Volatile
    private var signedIn = true

    @Test
    fun `seed mode change reuses the complete watched shows snapshot`() = runBlocking {
        val service = loadedService()
        assertEquals(2, withTimeout(TIMEOUT_MS) { service.observeWatchedShowSeeds().first { it.isNotEmpty() }.single().episode })
        seedMode.value = true
        val finale = withTimeout(TIMEOUT_MS) { service.observeWatchedShowSeeds().first { it.singleOrNull()?.episode == 8 }.single() }
        org.junit.Assert.assertTrue(finale.latestSeriesActivity!! > finale.lastWatched)
        seedMode.value = false
        withTimeout(TIMEOUT_MS) { service.observeWatchedShowSeeds().first { it.singleOrNull()?.episode == 2 } }
        assertEquals(0, watchedShowsCalls.get())
        assertEquals(0, lastActivitiesCalls.get())
    }

    @Test
    fun `a confirmed repeat follows the rewatched episode with furthest on or off`() = runBlocking {
        episodeTwoPlays = 2
        seedMode.value = true
        val service = loadedService()
        for (useFurthest in listOf(true, false)) {
            seedMode.value = useFurthest
            val seed = withTimeout(TIMEOUT_MS) { service.observeWatchedShowSeeds().first { it.isNotEmpty() }.single() }
            assertEquals(2, seed.episode)
            org.junit.Assert.assertTrue(seed.confirmedProviderReplay)
        }
    }

    @Test
    fun `watch action refetches only the changed watched list and the next poll skips it`() = runBlocking {
        val service = loadedService()

        episodesWatchedAt = "2026-01-02T00:00:00.000Z"
        service.refreshNow()
        waitUntil { playbackCalls.get() >= 2 }
        delay(SETTLE_MS)

        assertEquals(1, watchedShowsCalls.get())
        assertEquals(0, watchedMoviesCalls.get())

        resetCounters()
        service.refreshRemoteSnapshot()

        assertEquals(1, lastActivitiesCalls.get())
        assertEquals(0, playbackCalls.get())
        assertEquals(0, watchedShowsCalls.get())
    }

    @Test
    fun `playback is checked once more after the force window, then polls skip`() = runBlocking {
        val service = loadedService()
        service.forceRefreshWindowMs = 1_000L

        episodesWatchedAt = "2026-01-02T00:00:00.000Z"
        service.refreshNow()
        waitUntil { playbackCalls.get() >= 2 }
        delay(service.forceRefreshWindowMs + SETTLE_MS)

        resetCounters()
        service.refreshRemoteSnapshot()
        assertEquals(2, playbackCalls.get())
        assertEquals(0, watchedShowsCalls.get())
        assertEquals(0, watchedMoviesCalls.get())

        resetCounters()
        service.refreshRemoteSnapshot()
        assertEquals(0, playbackCalls.get())
    }

    @Test
    fun `forced refresh refetches both watched lists when last_activities fails`() = runBlocking {
        val service = loadedService()

        lastActivitiesFails = true
        service.refreshNow()
        waitUntil { playbackCalls.get() >= 2 }
        delay(SETTLE_MS)

        assertEquals(1, watchedShowsCalls.get())
        assertEquals(1, watchedMoviesCalls.get())
    }

    @Test
    fun `repeated refreshes respect an activity rate limit`() = runBlocking {
        val service = loadedService()
        activityLimited = true
        service.refreshRemoteSnapshot()
        service.refreshRemoteSnapshot()
        assertEquals(1, lastActivitiesCalls.get())
    }

    @Test
    fun `polling makes no Trakt calls while signed out`() = runBlocking {
        signedIn = false
        createService()
        delay(SETTLE_MS)

        assertEquals(0, lastActivitiesCalls.get())
        assertEquals(0, playbackCalls.get())
    }

    @Test
    fun `change seen by a cancelled refresh is fetched by the next poll`() = runBlocking {
        val service = loadedService()

        episodesWatchedAt = "2026-01-02T00:00:00.000Z"
        playbackHangs = true
        val cancelled = async { service.refreshRemoteSnapshot() }
        waitUntil { playbackCalls.get() >= 1 }
        cancelled.cancel()
        playbackHangs = false

        resetCounters()
        service.refreshRemoteSnapshot()

        assertEquals(2, playbackCalls.get())
    }

    @Test fun `watched movie read exposes real completion times and aliases only for its profile`() = runBlocking {
        val movie = TraktMovieDto(ids = TraktIdsDto(imdb = MOVIE_ID, tmdb = 19))
        val item = TraktWatchedMovieItemDto(
            lastWatchedAt = "2026-01-02T00:00:00Z", movie = movie)
        val service = createService(watchedMovies = listOf(item, item.copy(lastWatchedAt = null)))
        org.junit.Assert.assertTrue(service.isMovieWatched(MOVIE_ID))
        val at = java.time.Instant.parse(item.lastWatchedAt).toEpochMilli()
        assertEquals(mapOf(MOVIE_ID to at, "tmdb:19" to at), service.movieCompletionTimes(1).first())
        assertEquals(emptyMap<String, Long?>(), service.movieCompletionTimes(2).first())
    }

    private suspend fun loadedService(): TraktProgressService {
        val service = createService()
        withTimeout(TIMEOUT_MS) {
            service.observeAllProgress().first { items -> items.any { it.contentId == MOVIE_ID } }
        }
        delay(SETTLE_MS)
        resetCounters()
        return service
    }

    @Test fun `cold start retries an unconfirmed watched history even when last activities are unchanged`() = runBlocking {
        // The service starts its first sync in its constructor.
        watchedShowsReply = Response.error(503, "".toResponseBody())
        val service = createService()
        val error = runCatching { service.refreshForContinueWatching() }.exceptionOrNull()
        org.junit.Assert.assertTrue("Unexpected refresh result: $error", error is java.io.IOException)
        assertEquals(false, service.observeRemoteProgressLoaded().first())
        watchedShowsReply = Response.success(emptyList())
        service.refreshForContinueWatching()
        assertEquals(true, service.observeRemoteProgressLoaded().first())
    }

    private fun resetCounters() {
        listOf(lastActivitiesCalls, playbackCalls, watchedMoviesCalls, watchedShowsCalls).forEach { it.set(0) }
    }

    private suspend fun waitUntil(condition: () -> Boolean) {
        withTimeout(TIMEOUT_MS) {
            while (!condition()) delay(20)
        }
    }

    @Test fun `a short rewatch survives watched snapshot refresh before the two percent threshold`() = runBlocking {
        val pause = TraktPlaybackItemDto(id = 77, type = "episode", progress = .5f,
            pausedAt = "2026-11-17T00:00:00Z",
            show = TraktShowDto(title = "Fixture", ids = TraktIdsDto(imdb = "tt1000001")),
            episode = com.nuvio.tv.data.remote.dto.trakt.TraktEpisodeDto(title = "Rewatched", season = 1, number = 2,
                ids = TraktIdsDto(trakt = 12)))
        val service = createService(episodePlayback = listOf(pause), fullyWatched = setOf("tt1000001"))
        val first = service.observeAllProgress().first()
        org.junit.Assert.assertTrue(first.any { it.traktPlaybackId == 77L && it.progressPercent == .5f })
        withTimeout(TIMEOUT_MS) { service.observeWatchedShowSeeds().first { it.isNotEmpty() } }
        delay(SETTLE_MS)
        val calls = playbackCalls.get()
        episodesWatchedAt = "2026-11-17T00:00:00Z"
        service.refreshNow()
        waitUntil { playbackCalls.get() >= calls + 2 }
        delay(SETTLE_MS)
        org.junit.Assert.assertTrue(service.observeAllProgress().first().any { it.traktPlaybackId == 77L })
        assertEquals(setOf(1 to 2, 1 to 8), service.getWatchedShowEpisodes()["tt1000001"])
        val completed = service.completedNextUpHistory("tt1000001")
        assertEquals(setOf(1 to 2, 1 to 8), completed.map { it.season to it.episode }.toSet())
        org.junit.Assert.assertTrue(completed.all { it.isCompleted() && it.traktHistoryEpisode != null })
    }

    private fun createService(watchedMovies: List<TraktWatchedMovieItemDto> = emptyList(),
        episodePlayback: List<TraktPlaybackItemDto> = emptyList(), fullyWatched: Set<String> = emptySet()): TraktProgressService {
        coEvery { traktApi.getLastActivities(any()) } answers {
            lastActivitiesCalls.incrementAndGet()
            if (activityLimited) {
                Response.error(429, "".toResponseBody())
            } else if (lastActivitiesFails) {
                Response.error(503, "".toResponseBody())
            } else {
                Response.success(
                    TraktLastActivitiesResponseDto(
                        movies = TraktLastActivitiesMediaDto(watchedAt = "2026-01-01T00:00:00.000Z"),
                        episodes = TraktLastActivitiesMediaDto(watchedAt = episodesWatchedAt)
                    )
                )
            }
        }
        coEvery { traktApi.getPlayback(any(), any(), any(), any()) } coAnswers {
            playbackCalls.incrementAndGet()
            if (playbackHangs) awaitCancellation()
            if (secondArg<String>() == "movies") {
                Response.success(
                    listOf(
                        TraktPlaybackItemDto(
                            id = 1L,
                            type = "movie",
                            progress = 40f,
                            pausedAt = "2026-01-01T00:00:00.000Z",
                            movie = TraktMovieDto(title = "Movie", ids = TraktIdsDto(trakt = 1, imdb = MOVIE_ID))
                        )
                    )
                )
            } else {
                Response.success(episodePlayback)
            }
        }
        coEvery { traktApi.getEpisodeHistory(any(), any(), any(), any(), any()) } returns Response.success(emptyList())
        coEvery { traktApi.getHiddenItems(any(), any(), any(), any(), any()) } returns Response.success(emptyList())
        coEvery { traktApi.getWatched(any(), any(), any(), any(), any()) } answers {
            watchedMoviesCalls.incrementAndGet()
            Response.success(watchedMovies, okhttp3.Headers.headersOf("X-Pagination-Page-Count", "1"))
        }
        coEvery { traktApi.getWatchedShows(any(), any(), any(), any()) } answers {
            watchedShowsCalls.incrementAndGet()
            watchedShowsReply ?: Response.success(listOf(TraktWatchedShowItemDto(show = TraktShowDto(title = "Fixture", ids = TraktIdsDto(imdb = "tt1000001")),
                seasons = listOf(TraktWatchedShowSeasonDto(1, listOf(TraktWatchedShowEpisodeDto(2, episodeTwoPlays, "2026-06-01T00:00:00Z"),
                    TraktWatchedShowEpisodeDto(8, 1, "2026-02-01T00:00:00Z")))))), okhttp3.Headers.headersOf("X-Pagination-Page-Count", "1"))
        }

        val authService = mockk<TraktAuthService>()
        every { authService.isCircuitClosed() } returns true
        coEvery { authService.getCurrentAuthState() } answers {
            if (signedIn) TraktAuthState(accessToken = "access", refreshToken = "refresh") else TraktAuthState()
        }
        coEvery { authService.executeAuthorizedRequest<Any?>(false, any()) } coAnswers {
            secondArg<suspend (String) -> Response<Any?>>().invoke("Bearer test")
        }
        coEvery { authService.executeAuthorizedRequest<Any?>(any()) } coAnswers {
            firstArg<suspend (String) -> Response<Any?>>().invoke("Bearer test")
        }

        val metaRepository = mockk<MetaRepository>()
        every { metaRepository.getMetaFromAllAddons(any(), any(), any()) } returns emptyFlow()
        val settings = mockk<TraktSettingsDataStore>()
        every { settings.continueWatchingDaysCap } returns
            flowOf(TraktSettingsDataStore.DEFAULT_CONTINUE_WATCHING_DAYS_CAP)
        val layout = mockk<LayoutPreferenceDataStore>()
        every { layout.nextUpFromFurthestEpisode } returns seedMode
        val profileManager = mockk<ProfileManager>()
        every { profileManager.activeProfileId } returns MutableStateFlow(1)
        val watchedSeries = mockk<WatchedSeriesStateHolder>()
        every { watchedSeries.fullyWatchedSeriesIds } returns MutableStateFlow(fullyWatched)

        return TraktProgressService(
            appContext = mockk<Context>(relaxed = true),
            traktApi = traktApi,
            traktAuthService = authService,
            metaRepository = metaRepository,
            tmdbService = mockk<TmdbService>(relaxed = true),
            traktSettingsDataStore = settings,
            layoutPreferenceDataStore = layout,
            traktEpisodeMappingService = mockk(relaxed = true),
            profileManager = profileManager,
            watchedSeriesStateHolder = watchedSeries
        )
    }

    private companion object {
        const val MOVIE_ID = "tt0000001"
        const val TIMEOUT_MS = 15_000L
        const val SETTLE_MS = 500L
    }
}
