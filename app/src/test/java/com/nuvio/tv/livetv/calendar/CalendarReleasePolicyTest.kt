package com.nuvio.tv.livetv.calendar

import com.nuvio.tv.data.cw.CwCompletion
import com.nuvio.tv.data.cw.CwProjection
import org.junit.Assert.*
import org.junit.Test

class CalendarReleasePolicyTest {
    private val episode = CalendarItem("row", "series", "Show", 5, CalendarKind.EPISODE, contentId = "show",
        season = 2, episode = 1, airedTvdbId = 74, seriesAliases = setOf("tt123"), artwork = "poster", episodeStill = "frame")

    @Test fun episodeStillsUseVerifiedWatchIdentityAndNeverBlurShowArt() {
        fun history(watched: Long) = CwProjection(profileId = 1, source = "TRAKT", completed = mapOf("tt123" to mapOf(
            "ep" to CwCompletion("ep", 2, 1, setOf(73, 74), setOf(watched), 100, "ep"))))
        assertTrue(episode.withEpisodeArt(null, true).blurStill)
        assertTrue(episode.withEpisodeArt(history(73), true).blurStill)
        assertFalse(episode.withEpisodeArt(history(74), true).blurStill)
        assertFalse(episode.withEpisodeArt(null, false).blurStill)
        assertNull(episode.copy(episodeStill = null).withEpisodeArt(null, true).displayStill)
        assertFalse(episode.copy(episodeStill = "poster").withEpisodeArt(null, true).blurStill)
        assertNull(episode.copy(kind = CalendarKind.CINEMA).withEpisodeArt(null, true).displayStill)
    }

    @Test fun remoteWatchedEpisodesWithoutAContinueWatchingCardUseTheSameSpoilerRule() {
        val mark = com.nuvio.tv.domain.model.WatchedItem("tt123", "series", "Show", 2, 1, 1)
        fun art(vararg marks: com.nuvio.tv.domain.model.WatchedItem) =
            episode.withEpisodeArt(null, true, CalendarWatchedEpisodes(marks.toList()))
        assertFalse(art(mark).blurStill)
        assertTrue(art(mark.copy(tvdbEpisodeId = 73)).blurStill)
        assertFalse(art(mark.copy(season = 5, episode = 8, tvdbEpisodeIds = listOf(73, 74))).blurStill)
    }

    @Test fun crowdedMonthKeepsPastAndFutureEpisodePlacesWithoutDisplacingMoviesOrSports() {
        val size = CalendarPolicy.MAX_ITEMS
        val movies = listOf(episode.copy(key = "film", kind = CalendarKind.DIGITAL), episode.copy(key = "game", kind = CalendarKind.SPORT))
        val past = (1..size).map { episode.copy(key = "past$it", day = 4) }
        val next = (1..size).map { episode.copy(key = "next$it", day = 9) }
        val rows = CalendarPolicy.displayed(movies + past + next, CalendarWindow(1, 31), 5)
        assertEquals(size, rows.size)
        assertTrue(rows.containsAll(movies))
        assertEquals((size - 2) / 2, rows.count { it.day == 4L })
        assertEquals((size - 2) / 2, rows.count { it.day == 9L })
        assertEquals(size, CalendarPolicy.displayed(past + next.take(1), CalendarWindow(1,31), 5).size)
    }
}
