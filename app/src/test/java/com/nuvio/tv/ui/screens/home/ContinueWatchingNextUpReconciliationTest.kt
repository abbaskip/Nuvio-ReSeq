package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.WatchProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinueWatchingNextUpReconciliationTest {
    @Test
    fun `transient resolution failure retains the existing next up`() {
        val existing = nextUp("series", season = 1, episode = 2, seedSeason = 1, seedEpisode = 1)

        val result = reconcileConclusiveNextUpItems(
            currentItems = listOf(existing),
            resolvedItems = emptyList(),
            conclusivelyProcessedContentIds = emptySet(),
            dismissedNextUpKeys = emptySet()
        )

        assertEquals(listOf(existing), result)
    }

    @Test
    fun `conclusive completion removes stale next up and preserves unrelated items`() {
        val stale = nextUp("completed", season = 3, episode = 2, seedSeason = 3, seedEpisode = 1)
        val unrelated = nextUp("watching", season = 2, episode = 4, seedSeason = 2, seedEpisode = 3)
        val inProgress = inProgress("movie")

        val result = reconcileConclusiveNextUpItems(
            currentItems = listOf(stale, unrelated, inProgress),
            resolvedItems = emptyList(),
            conclusivelyProcessedContentIds = setOf("completed"),
            dismissedNextUpKeys = emptySet()
        )

        assertFalse(result.contains(stale))
        assertTrue(result.contains(unrelated))
        assertTrue(result.contains(inProgress))
    }

    @Test
    fun `conclusive resolution replaces stale episode for the same series`() {
        val stale = nextUp("series", season = 1, episode = 2, seedSeason = 1, seedEpisode = 1)
        val resolved = nextUp("series", season = 5, episode = 17, seedSeason = 5, seedEpisode = 16)

        val result = reconcileConclusiveNextUpItems(
            currentItems = listOf(stale),
            resolvedItems = listOf(resolved),
            conclusivelyProcessedContentIds = setOf("series"),
            dismissedNextUpKeys = emptySet()
        )

        assertEquals(listOf(resolved), result)
    }

    @Test
    fun `verified TVDB history rollback replaces a newer cached card without removing other shows`() {
        val stale = nextUp("series", season = 5, episode = 17, seedSeason = 5, seedEpisode = 16)
            .let { it.copy(info = it.info.copy(lastWatched = 3000, tvdbEpisodeId = 103)) }
        val resolved = nextUp("series", season = 5, episode = 16, seedSeason = 5, seedEpisode = 15)
            .let { it.copy(info = it.info.copy(lastWatched = 1000, tvdbEpisodeId = 102)) }
        val unrelated = nextUp("other", season = 1, episode = 2, seedSeason = 1, seedEpisode = 1)
        val result = reconcileConclusiveNextUpItems(listOf(stale, unrelated), listOf(resolved), setOf("series"), emptySet())
        assertEquals(listOf(unrelated, resolved), result)
        val cached = result.toCachedNextUpSnapshot(emptySet())
        assertEquals(16, cached.single { it.contentId == "series" }.episode)
        assertEquals(1000L, cached.single { it.contentId == "series" }.lastWatched)
    }

    @Test
    fun `in progress episode continues to suppress resolved next up`() {
        val inProgress = inProgress("series")
        val resolved = nextUp("series", season = 2, episode = 4, seedSeason = 2, seedEpisode = 3)

        val result = reconcileConclusiveNextUpItems(
            currentItems = listOf(inProgress),
            resolvedItems = listOf(resolved),
            conclusivelyProcessedContentIds = setOf("series"),
            dismissedNextUpKeys = emptySet()
        )

        assertEquals(listOf(inProgress), result)
    }

    @Test
    fun `dismissed resolved next up removes the existing card without adding another`() {
        val stale = nextUp("series", season = 1, episode = 2, seedSeason = 1, seedEpisode = 1)
        val resolved = nextUp("series", season = 1, episode = 3, seedSeason = 1, seedEpisode = 2)

        val result = reconcileConclusiveNextUpItems(
            currentItems = listOf(stale),
            resolvedItems = listOf(resolved),
            conclusivelyProcessedContentIds = setOf("series"),
            dismissedNextUpKeys = setOf(nextUpDismissKey("series", 1, 2))
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun `late enrichment does not resurrect a removed stale card`() {
        val stale = nextUp("series", season = 1, episode = 2, seedSeason = 1, seedEpisode = 1)
        val enrichedStale = stale.copy(info = stale.info.copy(name = "Enriched stale"))
        val unrelated = nextUp("other", season = 1, episode = 3, seedSeason = 1, seedEpisode = 2)

        val result = mergeConcurrentContinueWatchingEnrichment(
            currentItems = listOf(unrelated),
            originalItems = listOf(stale),
            enrichedItems = listOf(enrichedStale)
        )

        assertEquals(listOf(unrelated), result)
    }

    @Test
    fun `late enrichment preserves a newer replacement for the same series`() {
        val stale = nextUp("series", season = 1, episode = 2, seedSeason = 1, seedEpisode = 1)
        val enrichedStale = stale.copy(info = stale.info.copy(name = "Enriched stale"))
        val replacement = nextUp("series", season = 8, episode = 7, seedSeason = 8, seedEpisode = 6)

        val result = mergeConcurrentContinueWatchingEnrichment(
            currentItems = listOf(replacement),
            originalItems = listOf(stale),
            enrichedItems = listOf(enrichedStale)
        )

        assertEquals(listOf(replacement), result)
    }

    @Test
    fun `persisted snapshot excludes rejected items and broken thumbnails`() {
        val stale = nextUp("completed", season = 3, episode = 2, seedSeason = 3, seedEpisode = 1)
        val retained = nextUp(
            contentId = "watching",
            season = 2,
            episode = 4,
            seedSeason = 2,
            seedEpisode = 3,
            thumbnail = "broken"
        )
        val reconciled = reconcileConclusiveNextUpItems(
            currentItems = listOf(stale, retained, inProgress("movie")),
            resolvedItems = emptyList(),
            conclusivelyProcessedContentIds = setOf("completed"),
            dismissedNextUpKeys = emptySet()
        )

        val snapshot = reconciled.toCachedNextUpSnapshot(setOf("broken"))

        assertEquals(listOf("watching"), snapshot.map { item -> item.contentId })
        assertEquals(null, snapshot.single().thumbnail)
    }


    @Test
    fun `card key stays with the series when its card moves to the next episode`() {
        val finished = inProgress("series")
        val next = nextUp("series", season = 1, episode = 2, seedSeason = 1, seedEpisode = 1)

        assertEquals(continueWatchingItemKey(finished), continueWatchingItemKey(next))
        assertNotEquals(continueWatchingItemKey(finished), continueWatchingItemKey(inProgress("other")))
    }

    @Test
    fun `only the displayed rewatch can be closed from either the TV or mobile action`() {
        val card = nextUp("series", season = 4, episode = 2, seedSeason = 4, seedEpisode = 1).info
            .copy(lastWatched = 500L)
        val run = com.nuvio.tv.core.tracking.RewatchRunPosition("series", seasonNumber = 2, episodeNumber = 9,
            markedAtEpochMs = 500L, tvdbMarks = listOf(com.nuvio.tv.core.tracking.RewatchEpisodeMark(7, 555, 500)))
        org.junit.Assert.assertTrue(rewatchCardOwnsRun(card, 4, 1, run, run))
        org.junit.Assert.assertTrue(rewatchCardOwnsRun(card, 4, 2, run, run))
        org.junit.Assert.assertFalse(rewatchCardOwnsRun(card, 2, 9, run, run))
        org.junit.Assert.assertFalse(rewatchCardOwnsRun(card, 4, 2, null, run))
        org.junit.Assert.assertFalse(rewatchCardOwnsRun(card.copy(lastWatched = 400L), 4, 2, run, run))
        val newerSession = run.copy(tvdbMarks = listOf(com.nuvio.tv.core.tracking.RewatchEpisodeMark(8, 555, 500)))
        org.junit.Assert.assertFalse(rewatchCardOwnsRun(card, 4, 2, run, newerSession))
    }

    private fun nextUp(
        contentId: String,
        season: Int,
        episode: Int,
        seedSeason: Int,
        seedEpisode: Int,
        thumbnail: String? = null
    ) = ContinueWatchingItem.NextUp(
        NextUpInfo(
            contentId = contentId,
            contentType = "series",
            name = contentId,
            poster = null,
            backdrop = null,
            logo = null,
            videoId = "$contentId:$season:$episode",
            season = season,
            episode = episode,
            episodeTitle = null,
            thumbnail = thumbnail,
            lastWatched = 100L,
            sortTimestamp = 100L,
            seedSeason = seedSeason,
            seedEpisode = seedEpisode
        )
    )

    private fun inProgress(contentId: String) = ContinueWatchingItem.InProgress(
        WatchProgress(
            contentId = contentId,
            contentType = "series",
            name = contentId,
            poster = null,
            backdrop = null,
            logo = null,
            videoId = "$contentId:1:1",
            season = 1,
            episode = 1,
            episodeTitle = null,
            position = 40L,
            duration = 100L,
            lastWatched = 100L
        )
    )
}
