package com.nuvio.tv.ui.screens.tvmix

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.player.EpisodeShufflePlayback
import com.nuvio.tv.core.player.PlaybackShuffleState
import com.nuvio.tv.core.player.TvMixSession
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.repository.DiscoveryRepository
import com.nuvio.tv.data.local.TvMixStore
import com.nuvio.tv.data.cw.ContinueWatchingRepository
import com.nuvio.tv.data.cw.CwMember
import com.nuvio.tv.data.cw.CwProjection
import com.nuvio.tv.data.local.CachedInProgressItem
import com.nuvio.tv.data.local.CachedNextUpItem
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import java.net.URLDecoder

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TvMixViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val profile = MutableStateFlow(1)
    private val episodes = (1..4).map { Video("tt123:1:$it", "Episode $it", "2020-01-01", null,
        season = 1, episode = it, overview = null) }
    private val mix = TvMix("mix", "Sitcoms", listOf(TvMixShow("tt123", "Example")))
    private val saved = MutableStateFlow(listOf(mix))
    private val store = mockk<TvMixStore> {
        every { mixes } returns saved
        every { observe(any()) } returns saved
    }
    private val profiles = mockk<ProfileManager> { every { activeProfileId } returns profile }
    private val meta = mockk<Meta>(relaxed = true) {
        every { id } returns "tt123"
        every { apiType } returns "series"
        every { videos } returns episodes
        every { language } returns "en"
    }
    private val metadata = mockk<MetaRepository> {
        every { getMetaFromAllAddons(any(), any(), any()) } returns flowOf(NetworkResult.Success(meta))
    }
    private val shuffle = mockk<EpisodeShufflePlayback> {
        every { observe(any(), any(), any()) } returns flowOf(PlaybackShuffleState(EpisodeShuffleSettings(), emptySet(), emptyMap()))
    }
    private val progress = mockk<WatchProgressRepository> {
        every { isWatchedByVideoId(any(), any()) } returns false
        every { hasActiveTrackingProgressProvider() } returns false
    }
    private val projection = MutableStateFlow(CwProjection(profileId = 1, source = "LOCAL"))
    private val cw = mockk<ContinueWatchingRepository> { every { observeProjection() } returns this@TvMixViewModelTest.projection }
    private val discovery = mockk<DiscoveryRepository>()
    private val session = TvMixSession()
    private lateinit var vm: TvMixViewModel
    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        vm = TvMixViewModel(store, profiles, metadata, shuffle, progress, discovery, session, cw)
    }
    @After fun teardown() { vm.viewModelScope.cancel(); Dispatchers.resetMain() }

    @Test fun catalogMixIsTemporaryAndContinuesThroughNormalPlayback() = runTest(dispatcher) {
        val series = mix.preview().copy(id = "tt123", type = ContentType.SERIES, name = "Example", sourceAddonBaseUrl = "https://example.invalid")
        val id = vm.prepareCatalogMix("Addon sitcoms", listOf(series, series, series.copy(type = ContentType.MOVIE)))!!
        vm.open(id)
        runCurrent()
        assertEquals(listOf("tt123"), vm.temporaryMix(id)!!.shows.map { it.id })
        val selection = vm.play()!!
        assertEquals(id, session.playing.value!!.mixId)
        vm.completed(true)
        runCurrent()
        assertTrue(vm.state.value.autoStart)
        assertNotEquals(selection.key, vm.state.value.selection!!.key)
        assertEquals(listOf(mix), saved.value)
        vm.open("mix")
        runCurrent()
        assertNull(vm.temporaryMix(id))
        assertNotNull(vm.state.value.selection)
    }

    @Test fun changingCatalogModeRedrawsThePreviewAndKeepsItsDefinitionTemporary() = runTest(dispatcher) {
        val series = mix.preview().copy(id = "tt123", type = ContentType.SERIES)
        val id = requireNotNull(vm.prepareCatalogMix("From Home", listOf(series)))
        vm.open(id)
        runCurrent()
        every { progress.isWatchedByVideoId(any(), any()) } answers { secondArg<Int>() < 4 }
        var confirmations = 0
        for (mode in listOf(TvMixPlayMode.SHUFFLE_UNWATCHED, TvMixPlayMode.IN_ORDER, TvMixPlayMode.SHUFFLE_ALL)) {
            vm.setMode(id, null, mode) { confirmations++ }
            runCurrent()
            assertEquals(mode, vm.temporaryMix(id)?.effectiveDefault)
            val pick = requireNotNull(vm.state.value.selection)
            if (mode == TvMixPlayMode.SHUFFLE_UNWATCHED) assertEquals(4, pick.video.episode)
            if (mode == TvMixPlayMode.IN_ORDER) assertEquals(1, pick.video.episode)
        }
        assertEquals(3, confirmations)
        assertNull(session.playing.value)
        assertEquals(listOf(mix), saved.value)
        coVerify(exactly = 0) { store.updateDefault(any(), any(), any()) }
    }

    @Test fun catalogMixCannotSurviveAnOwnerChange() = runTest(dispatcher) {
        val id = vm.prepareCatalogMix("Catalog", listOf(mix.preview().copy(type = ContentType.SERIES)))!!
        vm.open(id)
        runCurrent()
        profile.value = 2
        assertNull(vm.temporaryMix(id))
        runCurrent()
        assertNull(vm.state.value.mixId)
        assertNull(session.playing.value)
    }

    private fun prepareOrdered() {
        saved.value = listOf(mix.withDefault(TvMixPlayMode.IN_ORDER))
        coEvery { store.updateShow(1, "mix", "tt123", any()) } coAnswers {
            val update = arg<(TvMixShow) -> TvMixShow?>(3)
            saved.value = saved.value.map { m -> m.copy(shows = m.shows.mapNotNull(update)) }
        }
    }

    @Test fun `ordered mix uses first selected episode on new shows then the settled Continue Watching card`() = runTest(dispatcher) {
        prepareOrdered()
        val alternate = episodes[2].copy(episodeIdentity = EpisodeIdentity(900, 50, "dvd",
            EpisodeCoordinates(1, 1), EpisodeCoordinates(1, 3), streamVideoId = episodes[2].id,
            streamCoordinates = EpisodeCoordinates(1, 3), usesSelectedOrderForStreams = true))
        every { meta.videos } returns listOf(episodes[1], alternate)
        vm.open("mix"); runCurrent()
        assertEquals(alternate.episodeListKey, vm.state.value.selection!!.video.episodeListKey)
        // A provider rewatch can offer episode two, even with a much later episode in the catalogue.
        projection.value = projection.value.copy(members = mapOf("tt123" to CwMember(nextUp = mockk<CachedNextUpItem> {
            every { chooseEpisode } returns false
            every { hasAired } returns true
            every { tvdbContext } returns null
            every { videoId } returns episodes[1].id
        })))
        vm.remix(); runCurrent()
        assertEquals(episodes[1].id, vm.state.value.selection!!.video.id)
        projection.value = projection.value.copy(members = mapOf("tt123" to CwMember(inProgress = mockk<CachedInProgressItem> {
            every { chooseEpisode } returns false
            every { tvdbContext } returns null
            every { videoId } returns episodes[1].id
        })))
        vm.remix(); runCurrent()
        val resume = vm.play()!!
        assertTrue(resume.resume)
        assertTrue(resume.streamRoute(1).contains("startFromBeginning=false"))
    }

    @Test fun `restart follows a newer provider rewatch in selected TVDB order but ignores a stale run`() {
        val restartAt = 1_000_000L
        val show = mix.shows.single().copy(restartRequestedAt = restartAt)
        val first = episodes[2].copy(episodeIdentity = EpisodeIdentity(900, 50, "dvd",
            EpisodeCoordinates(1, 1), EpisodeCoordinates(1, 3), streamVideoId = episodes[2].id,
            streamCoordinates = EpisodeCoordinates(1, 1), usesSelectedOrderForStreams = true))
        val next = episodes[0].copy(episodeIdentity = EpisodeIdentity(901, 50, "dvd",
            EpisodeCoordinates(1, 2), EpisodeCoordinates(1, 1), streamVideoId = episodes[0].id,
            streamCoordinates = EpisodeCoordinates(1, 2), usesSelectedOrderForStreams = true))
        every { meta.videos } returns listOf(next, first)
        val card = mockk<CachedNextUpItem> {
            every { chooseEpisode } returns false
            every { hasAired } returns true
            every { tvdbContext } returns next.tvdbPlaybackContext()
            every { videoId } returns "old-provider-id"
        }
        val seed = mockk<WatchProgress> { every { isReplayAnchor } returns true }
        for (source in listOf("SIMKL", "TRAKT")) {
            val cw = CwProjection(profileId = 1, source = source,
                members = mapOf(show.id to CwMember(progress = seed, nextUp = card)))
            every { seed.lastWatched } returns restartAt - 1
            assertEquals(first.episodeListKey, orderedMixEpisode(show, meta, cw, true, true)?.video?.episodeListKey)
            every { seed.lastWatched } returns restartAt + 1
            assertEquals(next.episodeListKey, orderedMixEpisode(show, meta, cw, true, true)?.video?.episodeListKey)
        }
    }

    private fun TestScope.finishOrdered(canShowPrompt: Boolean) {
        prepareOrdered()
        every { meta.videos } returns listOf(episodes.first())
        vm.setPromptVisible(canShowPrompt)
        vm.open("mix"); runCurrent()
        assertTrue(vm.play()!!.finalEpisode)
        vm.completed(true); runCurrent()
        assertTrue(saved.value.single().shows.single().awaitingRestart)
    }

    @Test fun `dismiss finale skips this draw and asks again then removal affects only this mix`() = runTest(dispatcher) {
        finishOrdered(true)
        assertEquals("tt123", vm.state.value.finishedShow?.id)
        vm.dismissFinishedShow(); runCurrent()
        assertNull(vm.state.value.finishedShow)
        assertNull(vm.state.value.selection)
        vm.remix(); runCurrent()
        assertEquals("tt123", vm.state.value.finishedShow?.id)
        vm.resolveFinishedShow(false); runCurrent()
        assertTrue(saved.value.single().shows.isEmpty())
        assertNull(vm.state.value.finishedShow)
    }

    @Test fun `unavailable prompt holds show and explicit restart plays episode one`() = runTest(dispatcher) {
        finishOrdered(false)
        assertNull(vm.state.value.finishedShow)
        assertNull(vm.state.value.selection)
        vm.setPromptVisible(true)
        vm.remix(); runCurrent()
        vm.resolveFinishedShow(true); runCurrent()
        assertFalse(saved.value.single().shows.single().awaitingRestart)
        assertNotNull(saved.value.single().shows.single().restartRequestedAt)
        assertTrue(vm.state.value.autoStart)
        val restart = vm.play()!!
        assertTrue(restart.restarting)
        assertEquals(episodes.first().id, restart.video.id)
    }

    @Test fun `a stale finale prompt cannot edit a same-named mix in the next profile`() = runTest(dispatcher) {
        finishOrdered(true)
        profile.value = 2
        // A queued remote click can arrive before the profile observer closes the dialog.
        vm.resolveFinishedShow(false)
        runCurrent()
        assertTrue(saved.value.single().shows.single().awaitingRestart)
        coVerify(exactly = 0) { store.updateShow(2, any(), any(), any()) }
    }

    @Test fun `preview is stable play starts session and autoplay advances without prompt`() = runTest(dispatcher) {
        vm.open("mix"); runCurrent()
        val first = vm.state.value.selection!!
        vm.open("mix"); runCurrent()
        assertEquals(first, vm.state.value.selection)
        vm.play()
        assertTrue(session.matches(1, "tt123", first.video.id))
        assertFalse(session.playing.value!!.continuation)
        vm.completed(true, "quality"); runCurrent()
        assertTrue(vm.state.value.autoStart)
        assertFalse(vm.state.value.continuePrompt)
        assertNotEquals(first.video.id, vm.state.value.selection!!.video.id)
        vm.play()
        assertFalse(vm.state.value.autoStart)
        assertNotNull(session.playing.value)
        assertTrue(session.playing.value!!.continuation)
        assertEquals("quality", session.playing.value!!.preferredBingeGroup)
    }

    @Test fun `restored catalog shows resolve full episodes without a warm metadata cache`() = runTest(dispatcher) {
        val source = "https://fixture.invalid"
        saved.value = listOf(mix.copy(shows = listOf(mix.shows.single().copy(addonBaseUrl = source))))
        every { metadata.getMetaFromAllAddons("series", "tt123", source) } returns
            flowOf(NetworkResult.Error("Source addon sufficient", NetworkResult.SOURCE_SUFFICIENT_CODE))
        vm.open("mix"); runCurrent()
        assertNotNull(vm.state.value.selection)
        assertNull(vm.state.value.error)
        verify(exactly = 0) { metadata.getMetaFromAllAddons("series", "tt123", source) }
    }

    @Test fun `autoplay off previews next episode remix does not play and No ends session`() = runTest(dispatcher) {
        vm.open("mix"); runCurrent()
        val completed = vm.state.value.selection!!.video.id
        vm.play()
        vm.completed(false, "quality"); runCurrent()
        assertTrue(vm.state.value.continuePrompt)
        assertFalse(vm.state.value.autoStart)
        assertNull(session.playing.value)
        val next = vm.state.value.selection!!.video.id
        vm.remix(); runCurrent()
        assertNotEquals(next, vm.state.value.selection!!.video.id)
        assertNotEquals(completed, vm.state.value.selection!!.video.id)
        repeat(30) {
            val preview = vm.state.value.selection!!.video.id
            vm.remix(); runCurrent()
            assertNotEquals(preview, vm.state.value.selection!!.video.id)
            assertNotEquals(completed, vm.state.value.selection!!.video.id)
        }
        assertTrue(vm.state.value.continuePrompt)
        assertNull(session.playing.value)
        vm.play()
        assertTrue(session.playing.value!!.continuation)
        assertEquals("quality", session.playing.value!!.preferredBingeGroup)
        vm.end(); runCurrent()
        assertNull(session.playing.value)
        assertFalse(vm.state.value.continuePrompt)
        assertNull(vm.state.value.mixId)
    }

    @Test fun `manual exit and profile switching never prompt or continue`() = runTest(dispatcher) {
        vm.open("mix"); runCurrent(); vm.play(); vm.end(); runCurrent()
        assertNull(session.playing.value)
        assertFalse(vm.state.value.continuePrompt)
        vm.open("mix"); runCurrent(); vm.play()
        profile.value = 2; runCurrent()
        assertNull(session.playing.value)
        assertNull(vm.state.value.selection)
    }

    private fun useMultipleShows(): Set<String> {
        val ids = setOf("show-a", "show-b", "show-c")
        saved.value = listOf(mix.copy(shows = ids.map { TvMixShow(it, it) }))
        val metas = ids.associateWith { id -> mockk<Meta>(relaxed = true) {
            every { this@mockk.id } returns id
            every { apiType } returns "series"
            every { videos } returns episodes.map { it.copy(id = "$id:1:${it.episode}") }
        } }
        every { metadata.getMetaFromAllAddons(any(), any(), any()) } answers {
            flowOf(NetworkResult.Success(metas.getValue(secondArg())))
        }
        return ids
    }

    @Test fun `source timeout automatically chooses another show without a continue prompt or watched write`() = runTest(dispatcher) {
        useMultipleShows()
        vm.open("mix"); runCurrent()
        val first = vm.play()!!
        val attempt = session.playing.value!!
        assertTrue(vm.sourceUnavailable(attempt))
        runCurrent()
        assertTrue(vm.state.value.autoStart)
        assertFalse(vm.state.value.continuePrompt)
        assertNotEquals(first.meta.id, vm.state.value.selection!!.meta.id)
        assertNull(session.playing.value)
        verify { progress wasNot Called }
    }

    @Test fun `failed shows are tried at most once until the mix runs out and manual remix retries`() = runTest(dispatcher) {
        val ids = useMultipleShows()
        vm.open("mix"); runCurrent()
        val failed = mutableSetOf<String>()
        repeat(ids.size) {
            val selection = vm.play()!!
            assertTrue(failed.add(selection.meta.id))
            assertTrue(vm.sourceUnavailable(session.playing.value!!))
            runCurrent()
        }
        assertEquals(ids, failed)
        assertNull(vm.state.value.selection)
        assertFalse(vm.state.value.autoStart)
        assertFalse(vm.state.value.loading)
        assertTrue(vm.state.value.error!!.contains("No playable sources"))
        assertNull(session.playing.value)
        verify { progress wasNot Called }
        vm.remix(); runCurrent()
        assertNotNull(vm.state.value.selection)
        assertNull(vm.state.value.error)
    }

    @Test fun `a stale source timeout cannot skip a new launch or a different profile`() = runTest(dispatcher) {
        useMultipleShows()
        vm.open("mix"); runCurrent(); vm.play()
        val old = session.playing.value!!
        vm.end()
        vm.open("mix"); runCurrent(); vm.play()
        val current = session.playing.value!!
        assertFalse(vm.sourceUnavailable(old))
        assertSame(current, session.playing.value)
        profile.value = 2
        assertFalse(vm.sourceUnavailable(current))
        runCurrent()
        assertNull(session.playing.value)
        assertFalse(vm.state.value.autoStart)
    }

    @Test fun `unwatched filter uses existing local and remote watched state`() = runTest(dispatcher) {
        saved.value = listOf(mix.copy(unwatchedOnly = true))
        every { shuffle.observe(any(), any(), any()) } returns flowOf(PlaybackShuffleState(
            EpisodeShuffleSettings(), setOf(1 to 1, 1 to 2), emptyMap()))
        every { progress.isWatchedByVideoId("tt123:1:3", 3) } returns true
        vm.open("mix"); runCurrent()
        assertEquals(4, vm.state.value.selection!!.video.episode)
        saved.value = listOf(mix)
        every { shuffle.observe(any(), any(), any()) } returns flowOf(PlaybackShuffleState(
            EpisodeShuffleSettings(), (1..4).map { 1 to it }.toSet(), emptyMap()))
        vm.remix(); runCurrent()
        assertNotNull(vm.state.value.selection)
    }

    @Test fun `missing metadata terminates with explicit retry and no active playback`() = runTest(dispatcher) {
        every { metadata.getMetaFromAllAddons(any(), any(), any()) } returns flowOf(NetworkResult.Error("Unavailable"))
        vm.open("mix"); runCurrent()
        assertFalse(vm.state.value.loading)
        assertNotNull(vm.state.value.error)
        assertNull(vm.play())
        verify(exactly = 1) { metadata.getMetaFromAllAddons(any(), any(), any()) }
    }

    @Test fun `TVDB selected source and tracker identity survive ordinary stream navigation`() = runTest(dispatcher) {
        val identity = EpisodeIdentity(901, 88, "dvd", EpisodeCoordinates(2, 7), EpisodeCoordinates(3, 4),
            streamVideoId = "tt123:2:7", streamCoordinates = EpisodeCoordinates(2, 7),
            canonicalEpisodeIds = listOf(501, 502), contentRuntimeMinutes = mapOf(501L to 22, 502L to 22),
            usesSelectedOrderForStreams = true)
        val episode = episodes.first().copy(id = "tt123:2:7", season = 2, episode = 7, episodeIdentity = identity)
        every { meta.videos } returns listOf(episode)
        vm.open("mix"); runCurrent()
        val selection = vm.play()!!
        assertSame(episode, selection.video)
        val route = selection.streamRoute(1)
        assertTrue(route.contains("season=2&episode=7"))
        assertTrue(route.contains("profileId=1"))
        assertTrue(route.contains("manualSelection=false"))
        assertFalse(route.contains("userOpenedPicker=true"))
        assertTrue(route.contains("startFromBeginning=true"))
        val context = TvdbPlaybackContext.decode(URLDecoder.decode(route.substringAfter("tvdbContext="), "UTF-8"))!!
        assertEquals("dvd", context.orderType)
        assertEquals("tt123:2:7", context.requestVideoId)
        assertEquals(listOf(501L, 502L), context.episodeIds)
        assertEquals(44, context.expectedRuntimeMinutes)
    }
    @Test fun `Discovery shows use the existing profile local runtime identity lookup`() = runTest(dispatcher) {
        coEvery { discovery.imdbId(123, true) } returns "tt123"
        coEvery { store.add(1, "mix", any()) } just Runs
        val item = mix.preview().copy(id = "tmdb:123", type = ContentType.SERIES, rawType = "series", imdbId = null)
        vm.add(item, "mix", "") { }
        runCurrent()
        coVerify(exactly = 1) { store.add(1, "mix", match { it.id == "tt123" && it.imdbId == "tt123" }) }
        coVerify(exactly = 1) { discovery.imdbId(123, true) }
    }

    @Test fun `provider IDs remain authoritative when adding shows with IMDb aliases`() = runTest(dispatcher) {
        coEvery { store.add(1, "mix", any()) } just Runs
        val ids = listOf("tvdb:901", ServerItemRef("fixture", "show:1").encode(), "kitsu:123")
        for (id in ids) {
            val item = mix.preview().copy(id = id, type = ContentType.SERIES, rawType = "series", imdbId = "tt123")
            vm.add(item, "mix", "") { }
            runCurrent()
            coVerify(exactly = 1) { store.add(1, "mix", match { it.id == id && it.imdbId == "tt123" }) }
        }
        coVerify(exactly = 0) { discovery.imdbId(any(), any()) }
    }

    @Test fun `restored provider IDs resolve their own metadata and keep original episode identity`() = runTest(dispatcher) {
        val ids = listOf(
            "tvdb:901" to "tvdb:901:episode:88",
            ServerItemRef("fixture", "show:1").encode() to ServerItemRef("fixture", "episode:88").encode(),
            "kitsu:123" to "kitsu:123:1:1"
        )
        for ((id, videoId) in ids) {
            vm.end()
            saved.value = listOf(mix.copy(shows = listOf(TvMixShow(id, "Example", imdbId = "tt123"))))
            val original = episodes.first().copy(id = videoId)
            every { meta.id } returns id
            every { meta.videos } returns listOf(original)
            vm.open("mix"); runCurrent()
            verify(exactly = 1) { metadata.getMetaFromAllAddons("series", id, null) }
            val selected = vm.play()!!
            assertSame(original, selected.video)
            assertTrue(session.matches(1, id, videoId))
        }
        verify(exactly = 0) { metadata.getMetaFromAllAddons("series", "tt123", any()) }
    }

    @Test fun `Discovery shows with known IMDb aliases still use addon compatible IDs`() = runTest(dispatcher) {
        coEvery { store.add(1, "mix", any()) } just Runs
        val item = mix.preview().copy(id = "tmdb:123", type = ContentType.SERIES, rawType = "series", imdbId = "tt123")
        vm.add(item, "mix", "") { }
        runCurrent()
        coVerify(exactly = 1) { store.add(1, "mix", match { it.id == "tt123" && it.imdbId == "tt123" }) }
        coVerify(exactly = 0) { discovery.imdbId(any(), any()) }
    }

}
