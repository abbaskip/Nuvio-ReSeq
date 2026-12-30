package com.nuvio.tv.data.local

import com.nuvio.tv.core.gemini.AiRecommendations
import com.nuvio.tv.core.gemini.SuggestedTitle
import com.nuvio.tv.core.gemini.TitleRecommendations
import com.nuvio.tv.data.repository.DiscoveryPage
import com.nuvio.tv.data.repository.DiscoveryRepository
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.repository.WatchProgressRepository
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LiveCatalogRefreshTest {
    private val ai = mockk<AiRecommendations>()
    private val repository = mockk<DiscoveryRepository>()
    private val watched = mockk<WatchProgressRepository>()
    private val settings = mockk<TmdbSettingsDataStore> {
        every { this@mockk.settings } returns MutableStateFlow(TmdbSettings(language = "fr"))
    }
    private val loader = LiveCatalogRefresh(ai, repository, settings, watched, mockk())
    private val rule = LiveCatalog("Latest French thrillers", DiscoveryQuery(), CatalogInterval.WEEKLY, 1000)
    private val suggestions = listOf(SuggestedTitle("First", 2021, "Fit"))
    private val resolved = (1..3).map {
        DiscoveryTitle(TvMix("demo", "Demo").preview().copy(id = "tmdb:$it", name = "Film $it",
            type = ContentType.MOVIE, rawType = "movie"), "Reason $it", emptyList(), 1.0)
    }

    @Test fun originalPromptKeepsAiOrderingAndFreshReasons() = runTest {
        coEvery { ai.recommendTitles(rule.prompt, false, 2) } returns TitleRecommendations(false, suggestions, "Changed")
        coEvery { repository.resolveRecommendations(rule.query, "fr", suggestions) } returns resolved
        val result = loader.load(2, rule)
        assertEquals(resolved.map { it.item }, result.items)
        assertEquals("Reason 1", result.reasons["tmdb:1"])
        coVerify(exactly = 0) { repository.refineRecommendations(any(), any(), any()) }
    }

    @Test fun reappliesFiltersAndCurrentWatchedHistory() = runTest {
        val query = DiscoveryQuery(hideWatched = true, minimumRating = "7", runtimeFrom = "90")
        coEvery { ai.recommendTitles(rule.prompt, false, 2) } returns TitleRecommendations(false, suggestions)
        coEvery { repository.resolveRecommendations(rule.query, "fr", suggestions) } returns resolved
        coEvery { repository.refineRecommendations(resolved, query, "fr") } returns
            DiscoveryPage(resolved.drop(1).map { it.item }, false, 2)
        every { watched.observeWatchedMovieIds() } returns flowOf(setOf("tmdb:3"))
        assertEquals(listOf(resolved[1].item), loader.load(2, rule.copy(query = query)).items)
    }

    @Test fun wrongMediaTypeNeverReplacesTheCatalog() = runTest {
        coEvery { ai.recommendTitles(any(), any(), any()) } returns TitleRecommendations(true, suggestions)
        assertTrue(runCatching { loader.load(2, rule) }.isFailure)
        coVerify(exactly = 0) { repository.resolveRecommendations(any(), any(), any()) }
    }

    @Test fun intervalPauseAndManualOverride() {
        val day = 86_400_000L
        assertFalse(rule.due(1000 + day))
        assertTrue(rule.due(1000 + 7 * day))
        assertFalse(rule.copy(interval = CatalogInterval.MONTHLY).due(1000 + 29 * day))
        assertTrue(rule.copy(interval = CatalogInterval.MONTHLY).due(1000 + 30 * day))
        assertTrue(rule.copy(requested = true).due(1000))
        assertFalse(rule.copy(paused = true, requested = true).due(1000 + 30 * day))
    }
}
