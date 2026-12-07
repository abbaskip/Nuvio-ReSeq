package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.*
import com.nuvio.tv.livetv.calendar.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class HomePremieresTest {
    private val entry = LibraryEntry("addon:one", "series", "Show", null, background = null, logo = null,
        description = null, releaseInfo = null, imdbRating = null, genres = emptyList(), addonBaseUrl = null, imdbId = "tt123")
    private val airing = CalendarItem("one/1/1", "series/one", "Show", 19000L, CalendarKind.EPISODE,
        time = 100L, contentId = "tt123", season = 1, episode = 1, seriesAliases = setOf("tt123", "tmdb:1"), airedTvdbId = 10L)
    private fun next(season: Int, episode: Int) = ContinueWatchingItem.NextUp(NextUpInfo(
        entry.id, "series", "Show", null, null, null, "custom-video", season, episode, "Title",
        thumbnail = null, lastWatched = 11L, sortTimestamp = 11L))
    private fun meta(videos: List<CwVideoSummary>, ordered: Boolean = false) =
        CwMetaSummary(entry.id, entry.name, null, null, null, null, emptyList(), null, null, null, null, videos, ordered)

    @Test fun calendarBadgeIsOnlyForRegularSeasonFirstEpisodes() {
        assertTrue(airing.isPremiere)
        assertTrue(airing.copy(season = 4).isPremiere)
        assertFalse(airing.copy(season = 0).isPremiere)
        assertFalse(airing.copy(episode = 2).isPremiere)
        assertFalse(airing.copy(kind = CalendarKind.SPORT).isPremiere)
        assertTrue(entry.isSavedCalendarSeries())
        assertFalse(entry.copy(type = "movie").isSavedCalendarSeries())
        assertFalse(entry.copy(listKeys = setOf("mdblist:liked:12")).isSavedCalendarSeries())
    }

    @Test fun caughtUpGetsBadgeWhileEarlierNextOrPartialKeepsItsOwnCard() {
        val season = airing.copy(season = 2)
        val options = PremiereOffers(1, "TRAKT", mapOf(entry.id to listOf(season)), emptyList())
        fun first(item: ContinueWatchingItem) = applyPremieres(listOf(item) to emptyList(), options, ContinueWatchingSortMode.DEFAULT).first.single()
        val caughtUp = next(2, 1)
        assertEquals(caughtUp.copy(info = caughtUp.info.copy(isPremiere = true)), first(caughtUp))
        val behind = next(1, 8)
        assertSame(behind, first(behind))
        val rewatch = next(1, 2)
        assertSame(rewatch, first(rewatch))
        val partial = ContinueWatchingItem.InProgress(WatchProgress(entry.id, "series", "Show", null, null, null, "custom-video", 1, 8, "", 70, 100, 50))
        assertSame(partial, first(partial))
        assertSame(partial, applyPremieres(listOf(partial) to emptyList(), options.copy(newSeries = listOf(airing to next(1, 1))),
            ContinueWatchingSortMode.DEFAULT).first.single())
    }

    @Test fun unstartedLibraryShowUsesActualPlayableVideoIdAndCannotStartAtSeasonTwo() = runBlocking {
        val candidate = CwVideoSummary("provider-specific-id", "Pilot", "2022-01-01", null, 1, 1, null)
        val context = RuntimeEnvironment.getApplication() as android.content.Context
        val card = resolvedFirstPremiere(context, entry, airing, meta(listOf(candidate)), 200L)
        assertEquals("provider-specific-id", card?.info?.videoId)
        assertTrue(card!!.info.isPremiere)
        assertEquals(listOf(card), applyPremieres(emptyList<ContinueWatchingItem>() to emptyList(),
            PremiereOffers(1, "NUVIO_SYNC", emptyMap(), listOf(airing to card)), ContinueWatchingSortMode.DEFAULT).first)
        assertNull(resolvedFirstPremiere(context, entry, airing.copy(season = 2), meta(listOf(candidate)), 200L))
    }

    @Test fun alternateOrderRequiresTheAiringToMatchTheActualNextIdentity() {
        val ordinary = next(2, 1).info
        val selected = TvdbPlaybackContext(1, "dvd", 500, 2, 1, listOf(10L, 11L), ordinary.videoId)
        assertTrue(airing.matchesNext(ordinary.copy(tvdbContext = selected)))
        assertFalse(airing.copy(season = 2, airedTvdbId = 99).matchesNext(ordinary.copy(tvdbContext = selected)))
        assertFalse(airing.copy(season = 2, airedTvdbId = null).matchesNext(ordinary.copy(tvdbContext = selected)))
    }
}
