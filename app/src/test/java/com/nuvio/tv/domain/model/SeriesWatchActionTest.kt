package com.nuvio.tv.domain.model

import org.junit.Assert.*
import org.junit.Test

class SeriesWatchActionTest {
    private val first = Video("tt1:1:1", "First", null, null, season = 1, episode = 1, overview = null)
    private val series = Meta(id = "tt1", type = ContentType.SERIES, name = "Fixture", poster = null,
        posterShape = PosterShape.POSTER, background = null, logo = null, description = null, releaseInfo = null,
        imdbRating = null, genres = emptyList(), runtime = null, director = emptyList(), cast = emptyList(),
        videos = listOf(first), country = null, awards = null, language = null, links = emptyList())

    @Test fun onlyAiredEpisodesInTheStandardCatalogueCanBeBulkMarked() {
        val available = first.copy(id = "tt1:1:2", episode = 2)
        val upcoming = first.copy(id = "tt1:1:3", episode = 3, released = "2999-01-01")
        val special = first.copy(id = "tt1:0:1", season = 0)
        val meta = series.copy(videos = listOf(first, available, upcoming, special))
        assertEquals(listOf(first, available), meta.watchableEpisodes())
        assertTrue(meta.supportsSeriesWatchAction(meta.watchableEpisodes()))
        assertFalse(series.copy(episodeOrder = EpisodeOrderStatus(123, "dvd", null))
            .supportsSeriesWatchAction(series.watchableEpisodes()))
    }

    @Test fun duplicatesEmptySeriesAndMissingEpisodeIdsCannotWriteHistory() {
        assertFalse(series.supportsSeriesWatchAction(emptyList()))
        assertFalse(series.supportsSeriesWatchAction(listOf(first, first.copy(id = "another-item"))))
        assertFalse(series.supportsSeriesWatchAction(listOf(first.copy(id = ""))))
        assertFalse(series.copy(type = ContentType.MOVIE).supportsSeriesWatchAction(listOf(first)))
    }
}
