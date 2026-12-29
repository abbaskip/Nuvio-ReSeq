package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbCredentialStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.SavedDiscoveriesDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.local.WatchedSeriesStateHolder
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.data.remote.api.TmdbGenresResponse
import com.nuvio.tv.data.remote.api.TmdbKeywordSearchResponse
import com.nuvio.tv.data.remote.api.TmdbKeywordSearchResult
import com.nuvio.tv.data.remote.api.TmdbTitleKeywords
import com.nuvio.tv.data.repository.DiscoveryException
import com.nuvio.tv.data.repository.DiscoveryFailure
import com.nuvio.tv.data.repository.DiscoveryPage
import com.nuvio.tv.data.repository.DiscoveryRepository
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.DiscoveryQuery
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.SavedDiscovery
import com.nuvio.tv.domain.model.TmdbSettings
import com.nuvio.tv.domain.repository.WatchProgressRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class AdvancedDiscoverViewModelTest {
    private val shuffles = mockk<com.nuvio.tv.data.local.EpisodeShuffleStore>(relaxUnitFun = true)
    private val picks = mockk<com.nuvio.tv.ui.screens.flickpick.FlickPickHistory>(relaxUnitFun = true) {
        coEvery { recent(any(), any()) } returns emptyList()
    }
    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<DiscoveryRepository>()
    private val saved = mockk<SavedDiscoveriesDataStore>()
    private val profiles = MutableStateFlow(1)
    private val movies = MutableStateFlow<Set<String>>(emptySet())
    private val shows = MutableStateFlow<Set<String>>(emptySet())
    private val savedFlow = MutableStateFlow<List<SavedDiscovery>>(emptyList())
    private val credentialChanges = MutableStateFlow(0L)
    private val credentials = mockk<TmdbCredentialStore> {
        every { changes } returns credentialChanges
        every { revision(any()) } returns 0L
    }
    private val layout = mockk<LayoutPreferenceDataStore> {
        every { posterCardWidthDp } returns MutableStateFlow(126)
        every { posterCardCornerRadiusDp } returns MutableStateFlow(12)
    }

    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        every { saved.discoveries } returns savedFlow
        coEvery { repository.genres(any(), any()) } returns emptyList()
        coEvery { repository.languages() } returns emptyList()
    }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun viewModel(repo: DiscoveryRepository = repository) = AdvancedDiscoverViewModel(repo, saved,
        mockk<TmdbSettingsDataStore> { every { settings } returns MutableStateFlow(TmdbSettings(language = "en")) },
        mockk<ProfileManager> { every { activeProfileId } returns this@AdvancedDiscoverViewModelTest.profiles },
        mockk<WatchProgressRepository> { every { observeWatchedMovieIds() } returns movies },
        mockk<WatchedSeriesStateHolder> { every { fullyWatchedSeriesIds } returns shows }, credentials, layout, picks, shuffles)

    @Test fun promptMatchesCanBeNarrowedAndRestoredWithoutSearchingTheCatalog() = runTest(dispatcher) {
        val prompt = "blockbuster bingworthy TV series from the past ten years"
        val service = mockk<com.nuvio.tv.core.gemini.GeminiDiscovery>()
        val query = DiscoveryQuery(television = true)
        val recommended = com.nuvio.tv.core.gemini.TitleRecommendations(true, emptyList())
        val older = com.nuvio.tv.domain.model.DiscoveryTitle(item(1).copy(type = ContentType.SERIES), "Strong fit from 12 years ago", emptyList(), 8.0)
        coEvery { service.recommendTitles(prompt, false, 1) } returns recommended
        coEvery { repository.resolveRecommendations(query, "en", recommended.titles) } returns listOf(older)
        val vm = viewModel()
        runCurrent()
        vm.searchSpoken(service, prompt, 1)
        advanceUntilIdle()
        assertEquals(query, vm.state.value.draft)
        assertEquals(listOf(older.item), vm.state.value.items)
        assertEquals(older.reason, vm.state.value.reasons[older.item.id])
        val narrowed = query.copy(dateFrom = "2016-12-02")
        coEvery { repository.refineRecommendations(listOf(older), narrowed, "en") } returns DiscoveryPage(emptyList(), false, 0)
        vm.edit(narrowed)
        vm.showResults()
        advanceUntilIdle()
        vm.sendToFlickPick()
        advanceUntilIdle()
        assertTrue(vm.state.value.items.isEmpty())
        assertTrue(vm.state.value.pickEmpty)
        assertFalse(vm.state.value.hasMore)
        coEvery { repository.refineRecommendations(listOf(older), query, "en") } returns DiscoveryPage(listOf(older.item), false, 1)
        vm.edit(query)
        vm.showResults()
        advanceUntilIdle()
        assertEquals(listOf(older.item), vm.state.value.items)
        vm.reset()
        advanceUntilIdle()
        assertNull(vm.state.value.spokenRequest)
        assertTrue(vm.state.value.items.isEmpty())
        coVerify(exactly = 0) { repository.discover(any(), any(), any()) }
        coVerify(exactly = 1) { service.recommendTitles(any(), any(), any()) }
    }

    @Test fun catalogFailureAfterValidRecommendationsIsNotReportedAsAnAiFormatError() = runTest(dispatcher) {
        val service = mockk<com.nuvio.tv.core.gemini.GeminiDiscovery>()
        coEvery { service.recommendTitles(any(), any(), any()) } returns
            com.nuvio.tv.core.gemini.TitleRecommendations(true, emptyList())
        coEvery { repository.resolveRecommendations(any(), any(), any()) } throws IllegalStateException("sensitive detail")
        val vm = viewModel()
        runCurrent()
        val failure = runCatching { vm.searchSpoken(service, "Korean brain survival", 1) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        assertTrue(failure!!.message!!.contains("catalog lookup"))
        assertFalse(failure.message!!.contains("sensitive detail"))
        coVerify(exactly = 1) { service.recommendTitles(any(), any(), any()) }
    }

    @Test fun sendUsesEditedQueryAndTheShowsSavedShuffleIdentity() = runTest(dispatcher) {
        val query = DiscoveryQuery(television = true, titleContains = "Office", minimumRating = "7", hideWatched = true)
        shows.value = setOf("tmdb:1")
        val show = item(2).copy(type = ContentType.SERIES, rawType = "series")
        coEvery { repository.discover(query, "en", 1) } returns DiscoveryPage(listOf(item(1), show), false, 2)
        coEvery { repository.resolveImdbId(2, true) } returns "tt2"
        val vm = viewModel()
        runCurrent()
        vm.edit(query)
        vm.sendToFlickPick()
        advanceUntilIdle()
        assertEquals("tt2", vm.takePick()?.first?.id)
        coVerify { shuffles.carryToPlaybackId(1, "tmdb:2", "tt2") }
        assertNull(vm.takePick())
        coVerify { picks.record(1, "tmdb:2", true) }
    }

    @Test
    fun `title filter is explicitly applied saved restored reset and cleared across profiles`() = runTest(dispatcher) {
        coEvery { repository.discover(any(), any(), any()) } returns DiscoveryPage(emptyList(), false, 0)
        coEvery { saved.save(any(), any()) } returns Unit
        val vm = viewModel()
        runCurrent()
        val query = DiscoveryQuery(titleContains = "Alien", minimumRating = "7", hideWatched = true)
        vm.edit(query)
        coVerify(exactly = 0) { repository.discover(any(), any(), any()) }
        vm.save("Alien films", false)
        advanceUntilIdle()
        coVerify { saved.save(match { it.query == query }, 1) }
        vm.openSaved(SavedDiscovery("one", "Alien films", query))
        advanceUntilIdle()
        assertEquals(query, vm.state.value.applied)
        coVerify { repository.discover(query, "en", 1) }
        vm.reset()
        assertEquals("", vm.state.value.draft.titleContains)
        vm.edit(query)
        profiles.value = 2
        advanceUntilIdle()
        assertEquals("", vm.state.value.draft.titleContains)
        assertNull(vm.state.value.applied)
    }

    @Test
    fun `one TV search finds all Jamie Christmas specials even when the combined query misses titles`() = runTest(dispatcher) {
        val query = DiscoveryQuery(television = true, titleContains = "christmas, jamie", matchAllTitles = true)
        // TMDB's combined TV search returns these together. The Jamie-only search spreads them over pages 2–4.
        val specials = listOf(
            263340 to "Jamie Cooks... Christmas", 261489 to "Jamie's Christmas With Bells On",
            281267 to "Jamie Cooks Christmas", 131759 to "Jamie: Keep Cooking at Christmas",
            215909 to "Jamie's Easy Christmas", 241662 to "Jamie's Christmas Shortcuts",
            45420 to "Jamie's Christmas Lock-In", 72278 to "Jamie's Family Christmas",
            131761 to "Jamie's Cracking Christmas", 38357 to "Jamie's Best Christmas Bits",
            263341 to "Jamie's Night Before Christmas", 306284 to "Jamie's Italian Christmas",
            308371 to "Jamie's Cook-Ahead Christmas"
        )
        val api = mockk<TmdbApi>()
        fun page(titles: List<Pair<Int, String>>, total: Int) = Response.success(TmdbDiscoverResponse(totalPages = total,
            results = titles.map { (id, name) -> TmdbDiscoverResult(id = id, name = name) }))
        coEvery { api.getMovieGenres(any(), any()) } returns Response.success(TmdbGenresResponse())
        coEvery { api.getTvGenres(any(), any()) } returns Response.success(TmdbGenresResponse())
        coEvery { api.getLanguages(any()) } returns Response.success(emptyList())
        coEvery { api.searchTitles("tv", any(), "en", any(), "christmas", false) } returns page(listOf(27773 to "White House Christmas"), 20)
        coEvery { api.searchTitles("tv", any(), "en", 1, "jamie", false) } returns page(listOf(2312 to "The Jamie Foxx Show"), 6)
        coEvery { api.searchTitles("tv", any(), "en", 2, "jamie", false) } returns page(specials.take(4), 6)
        coEvery { api.searchTitles("tv", any(), "en", 3, "jamie", false) } returns page(specials.subList(4, 8), 6)
        coEvery { api.searchTitles("tv", any(), "en", 4, "jamie", false) } returns page(specials.drop(8), 6)
        coEvery { api.searchTitles("tv", any(), "en", 5, "jamie", false) } returns page(emptyList(), 6)
        coEvery { api.searchTitles("tv", any(), "en", 6, "jamie", false) } returns page(emptyList(), 6)
        for (combined in listOf(specials, specials.take(2))) {
            coEvery { api.searchTitles("tv", any(), "en", 1, "christmas jamie", false) } returns page(combined, 1)
            val vm = viewModel(DiscoveryRepository(api, "fixture"))
            runCurrent()
            vm.edit(query)
            vm.showResults()
            vm.state.first { !it.loading && !it.referenceLoading }
            advanceUntilIdle()
            assertNull(vm.state.value.error)
            assertEquals(specials.map { "tmdb:${it.first}" }, vm.state.value.items.map { it.id })
            assertTrue(vm.state.value.hasMore)
        }
        coVerify(exactly = 2) { api.searchTitles("tv", any(), "en", 1, "christmas jamie", false) }
        coVerify(exactly = 34) { api.searchTitles("tv", any(), "en", any(), any(), false) } // 1 + 6 + 10 per search
    }

    @Test
    fun `Christmas and food keywords find later tagged shows after a cooking-only page`() = runTest(dispatcher) {
        val query = DiscoveryQuery(television = true, keywords = "Christmas, food", matchAllKeywords = true)
        val api = mockk<TmdbApi>()
        val christmas = TmdbKeywordSearchResult(207317, "christmas")
        val food = TmdbKeywordSearchResult(10637, "food")
        val compound = TmdbKeywordSearchResult(254789, "christmas food")
        val cooking = TmdbKeywordSearchResult(1918, "cooking")
        coEvery { api.getMovieGenres(any(), any()) } returns Response.success(TmdbGenresResponse())
        coEvery { api.getTvGenres(any(), any()) } returns Response.success(TmdbGenresResponse())
        coEvery { api.getLanguages(any()) } returns Response.success(emptyList())
        coEvery { api.searchKeywords(any(), "Christmas", 1) } returns
            Response.success(TmdbKeywordSearchResponse(results = listOf(christmas, compound)))
        coEvery { api.searchKeywords(any(), "food", 1) } returns
            Response.success(TmdbKeywordSearchResponse(results = listOf(food, compound)))
        val filters = query.tmdbParameters() + ("with_keywords" to "207317|254789")
        coEvery { api.advancedDiscover("tv", any(), "en", any(), filters) } returns Response.success(
            TmdbDiscoverResponse(totalPages = 7, results = listOf(TmdbDiscoverResult(72278, name = "Jamie's Family Christmas"))))
        coEvery { api.advancedDiscover("tv", any(), "en", 7, filters) } returns Response.success(
            TmdbDiscoverResponse(totalPages = 7, results = listOf(TmdbDiscoverResult(215909, name = "Jamie's Easy Christmas"),
                TmdbDiscoverResult(38357, name = "Jamie's Best Christmas Bits"))))
        fun tags(vararg tags: TmdbKeywordSearchResult) = Response.success(TmdbTitleKeywords(tvKeywords = tags.toList()))
        coEvery { api.getTitleKeywords("tv", 72278, any()) } returns tags(christmas, cooking)
        coEvery { api.getTitleKeywords("tv", 215909, any()) } returns tags(christmas, food, cooking, compound)
        coEvery { api.getTitleKeywords("tv", 38357, any()) } returns tags(christmas, cooking, compound)

        val vm = viewModel(DiscoveryRepository(api, "fixture"))
        runCurrent()
        vm.edit(query)
        vm.showResults()
        vm.state.first { !it.loading && !it.referenceLoading }
        advanceUntilIdle()
        assertNull(vm.state.value.error)
        assertEquals(listOf("tmdb:215909", "tmdb:38357"), vm.state.value.items.map { it.id })
        assertFalse(vm.state.value.hasMore)
    }

    @Test
    fun `sparse AND search pauses after ten pages and retries the failed continuation page`() = runTest(dispatcher) {
        val query = DiscoveryQuery(titleContains = "one, two", matchAllTitles = true)
        coEvery { repository.discover(query, "en", any()) } returns DiscoveryPage(emptyList(), true, 0)
        val vm = viewModel()
        runCurrent()
        vm.edit(query)
        vm.showResults()
        advanceUntilIdle()
        assertEquals(10, vm.state.value.page)
        assertTrue(vm.state.value.hasMore)
        coVerify(exactly = 0) { repository.discover(query, "en", 11) }

        coEvery { repository.discover(query, "en", 12) } throws DiscoveryException(DiscoveryFailure.NETWORK)
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(11, vm.state.value.page)
        assertEquals(DiscoveryFailure.NETWORK, vm.state.value.error)
        coEvery { repository.discover(query, "en", 12) } returns DiscoveryPage(emptyList(), false, 0)
        vm.retry()
        advanceUntilIdle()
        assertEquals(12, vm.state.value.page)
        assertFalse(vm.state.value.hasMore)
        assertNull(vm.state.value.error)
        coVerify(exactly = 1) { repository.discover(query, "en", 11) }
    }

    @Test
    fun `no title matches on a page still allows explicit loading of later results`() = runTest(dispatcher) {
        val query = DiscoveryQuery(titleContains = "Title")
        coEvery { repository.discover(query, "en", 1) } returns DiscoveryPage(emptyList(), true, 21)
        coEvery { repository.discover(query, "en", 2) } returns DiscoveryPage(listOf(item(2)), false, 21)
        val vm = viewModel()
        runCurrent()
        vm.edit(query)
        vm.showResults()
        advanceUntilIdle()
        assertTrue(vm.state.value.items.isEmpty())
        assertTrue(vm.state.value.hasMore)
        coVerify(exactly = 0) { repository.discover(query, "en", 2) }
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("tmdb:2"), vm.state.value.items.map { it.id })
        assertFalse(vm.state.value.hasMore)
    }

    @Test
    fun `editing filters makes no result requests until explicitly applied`() = runTest(dispatcher) {
        val vm = viewModel()
        runCurrent()
        vm.edit(DiscoveryQuery(minimumVotes = "500"))
        advanceUntilIdle()
        assertNull(vm.state.value.applied)
        coVerify(exactly = 0) { repository.discover(any(), any(), any()) }
        coEvery { repository.discover(any(), any(), any()) } returns DiscoveryPage(listOf(item(1)), false, 1)
        vm.showResults()
        advanceUntilIdle()
        vm.edit(vm.state.value.draft.copy(minimumVotes = "1000"))
        assertEquals("500", vm.state.value.applied?.minimumVotes)
        assertEquals(listOf("tmdb:1"), vm.state.value.items.map { it.id })
        coVerify(exactly = 1) { repository.discover(any(), any(), any()) }
    }

    @Test
    fun `replacing the local key clears results but preserves this profiles draft and saved discoveries`() = runTest(dispatcher) {
        every { credentials.revision(any()) } answers { credentialChanges.value }
        coEvery { repository.discover(any(), any(), any()) } returns DiscoveryPage(listOf(item(1)), false, 1)
        val vm = viewModel()
        runCurrent()
        val query = DiscoveryQuery(minimumVotes = "1000")
        val saved = SavedDiscovery("one", "Rated films", query)
        savedFlow.value = listOf(saved)
        vm.edit(query)
        vm.showResults()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.items.size)
        credentialChanges.value = 1
        advanceUntilIdle()
        assertTrue(vm.state.value.items.isEmpty())
        assertEquals(query, vm.state.value.draft)
        assertEquals(listOf(saved), vm.state.value.saved)
        assertNull(vm.state.value.applied)
    }

    @Test
    fun `pagination deduplicates while retaining provider order and retries only on request`() = runTest(dispatcher) {
        coEvery { repository.discover(any(), any(), 1) } returns DiscoveryPage(listOf(item(3), item(1)), true, 3)
        coEvery { repository.discover(any(), any(), 2) } throws DiscoveryException(DiscoveryFailure.RATE_LIMIT)
        val vm = viewModel()
        runCurrent()
        vm.showResults()
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.page)
        assertEquals(DiscoveryFailure.RATE_LIMIT, vm.state.value.error)
        vm.loadMore()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.discover(any(), any(), 2) }
        coEvery { repository.discover(any(), any(), 2) } returns DiscoveryPage(listOf(item(1), item(2)), false, 3)
        vm.retry()
        advanceUntilIdle()
        assertEquals(listOf("tmdb:3", "tmdb:1", "tmdb:2"), vm.state.value.items.map { it.id })
        assertEquals(2, vm.state.value.page)
        assertFalse(vm.state.value.hasMore)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `slow superseded query cannot overwrite current results`() = runTest(dispatcher) {
        coEvery { repository.discover(any(), any(), any()) } coAnswers {
            if (firstArg<DiscoveryQuery>().minimumVotes == "100") {
                withContext(NonCancellable) { delay(1000) }
                DiscoveryPage(listOf(item(1)), false, 1)
            } else DiscoveryPage(listOf(item(2)), false, 1)
        }
        val vm = viewModel()
        runCurrent()
        vm.edit(DiscoveryQuery(minimumVotes = "100"))
        vm.showResults()
        runCurrent()
        vm.edit(DiscoveryQuery(minimumVotes = "500"))
        vm.showResults()
        advanceUntilIdle()
        assertEquals(listOf("tmdb:2"), vm.state.value.items.map { it.id })
        assertEquals("500", vm.state.value.applied?.minimumVotes)
    }

    @Test
    fun `watched filtering handles direct and IMDb-only history without reordering`() = runTest(dispatcher) {
        movies.value = setOf("tmdb:1", "tt0002")
        coEvery { repository.discover(any(), any(), any()) } returns DiscoveryPage(listOf(item(1), item(2), item(3)), true, 4)
        coEvery { repository.imdbId(2, false) } returns "tt0002"
        coEvery { repository.imdbId(3, false) } returns "tt0003"
        val vm = viewModel()
        runCurrent()
        vm.showResults()
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.imdbId(any(), any()) }
        assertEquals(3, vm.state.value.items.size)
        vm.edit(DiscoveryQuery(hideWatched = true))
        vm.showResults()
        advanceUntilIdle()
        assertEquals(listOf("tmdb:3"), vm.state.value.items.map { it.id })
        assertTrue(vm.state.value.hasMore)
        coVerify(exactly = 0) { repository.imdbId(1, any()) }
    }

    @Test
    fun `TV watched filtering uses fully watched shows rather than movie ids`() = runTest(dispatcher) {
        movies.value = setOf("tmdb:2")
        shows.value = setOf("tmdb:1")
        coEvery { repository.discover(any(), any(), any()) } returns DiscoveryPage(listOf(item(1), item(2)), false, 2)
        val vm = viewModel()
        runCurrent()
        vm.edit(DiscoveryQuery(television = true, hideWatched = true))
        vm.showResults()
        advanceUntilIdle()
        assertEquals(listOf("tmdb:2"), vm.state.value.items.map { it.id })
    }

    @Test
    fun `invalid query cannot request or save and valid save captures current profile`() = runTest(dispatcher) {
        coEvery { saved.save(any(), any()) } returns Unit
        val vm = viewModel()
        runCurrent()
        vm.edit(DiscoveryQuery(minimumRating = "11"))
        vm.showResults()
        vm.save("Invalid", false)
        advanceUntilIdle()
        assertTrue(vm.state.value.validationError != null)
        coVerify(exactly = 0) { repository.discover(any(), any(), any()) }
        coVerify(exactly = 0) { saved.save(any(), any()) }
        profiles.value = 2
        runCurrent()
        vm.edit(DiscoveryQuery(minimumVotes = "500", hideWatched = true))
        vm.save("My discovery", false)
        advanceUntilIdle()
        coVerify(exactly = 1) { saved.save(match { it.name == "My discovery" && it.query.minimumVotes == "500" && it.query.hideWatched }, 2) }
    }

    @Test
    fun `profile switch clears previous filters and results and cancels in-flight work`() = runTest(dispatcher) {
        coEvery { repository.discover(any(), any(), any()) } coAnswers {
            withContext(NonCancellable) { delay(1000) }
            DiscoveryPage(listOf(item(1)), false, 1)
        }
        val vm = viewModel()
        runCurrent()
        vm.edit(DiscoveryQuery(minimumVotes = "500"))
        vm.showResults()
        runCurrent()
        profiles.value = 2
        advanceUntilIdle()
        assertEquals(DiscoveryQuery(), vm.state.value.draft)
        assertNull(vm.state.value.applied)
        assertTrue(vm.state.value.items.isEmpty())
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun `opening saved discovery restores every filter and executes a new first page`() = runTest(dispatcher) {
        coEvery { repository.discover(any(), any(), any()) } returns DiscoveryPage(emptyList(), false, 0)
        val vm = viewModel()
        runCurrent()
        val query = DiscoveryQuery(television = true, genres = setOf(18), minimumVotes = "100", seriesStatus = "3", sort = "release_date.asc")
        vm.openSaved(SavedDiscovery("one", "Ended dramas", query))
        advanceUntilIdle()
        assertEquals(query, vm.state.value.applied)
        assertEquals(query, vm.state.value.draft)
        assertEquals("one", vm.state.value.selectedSavedId)
        coVerify(exactly = 1) { repository.discover(query, "en", 1) }
    }

    private fun item(id: Int) = MetaPreview("tmdb:$id", ContentType.MOVIE, name = "Title $id", poster = null,
        posterShape = PosterShape.POSTER, background = null, logo = null, description = null, releaseInfo = "2020", imdbRating = 7f, genres = emptyList())
}
