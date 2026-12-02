package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import org.junit.Assert.assertEquals
import org.junit.Test

class ContinueWatchingOrderRegressionTest {
    @Test fun fallbackHistoryScansOnceAndKeepsTheFirstOfTiedEpisodes() {
        val shows = (0 until 100).map { "show-$it" }.toSet()
        val history = List(5000) { i ->
            WatchedItem("show-" + (i % 120), "series", "Watch $i",
                if (i % 13 == 0) null else (i % 4), if (i % 11 == 0) null else (i % 7), i.toLong())
        }
        val expected = shows.mapNotNull { id ->
            history.filter { it.contentId == id && it.season != null && it.episode != null }
                .maxWithOrNull(compareBy({ it.season }, { it.episode }))?.let { id to it }
        }.toMap()
        var reads = 0
        val counted = object : AbstractList<WatchedItem>() {
            override val size get() = history.size
            override fun get(index: Int): WatchedItem = history[index].also { reads++ }
        }
        assertEquals(expected, furthestWatchedEpisodes(shows, counted))
        assertEquals(history.size, reads)
        assertEquals(emptyMap<String, WatchedItem>(), furthestWatchedEpisodes(emptySet(), counted))
        assertEquals(history.size, reads)
    }

    @Test fun newestEpisodesKeepIdentityAndStableTiesAcrossMixedHistory() {
        val random = kotlin.random.Random(719)
        val items = List(7000) { i ->
            val type = listOf("movie", "series", "TV", "Series")[i % 4]
            WatchProgress("show-" + random.nextInt(100), type, "Title", null, null, null,
                "video-$i", 1, i, "Episode $i", 500, 2000, random.nextLong(20), tvdbEpisodeId = i.toLong())
        }
        val (episodes, movies) = items.partition { it.contentType != "movie" }
        val expected = (movies + episodes.sortedByDescending { it.lastWatched }.distinctBy { it.contentId })
            .sortedByDescending { it.lastWatched }
        assertEquals(expected, deduplicateInProgress(items))
    }
}
