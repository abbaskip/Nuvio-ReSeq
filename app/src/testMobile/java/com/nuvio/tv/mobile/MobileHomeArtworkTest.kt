package com.nuvio.tv.mobile

import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import com.nuvio.tv.ui.screens.home.NextUpInfo
import org.junit.Assert.*
import org.junit.Test

class MobileHomeArtworkTest {
    private val progress = WatchProgress("tt1234567", "series", "Example", "poster", "show", "logo",
        "tt1234567:1:12", 1, 12, "Episode", 123, 456, 1L)
    private val next = ContinueWatchingItem.NextUp(NextUpInfo("tt1234567", "series", "Example",
        "poster", "show", "logo", "tt1234567:1:12", 1, 12, "Episode", thumbnail = "still",
        lastWatched = 1L, sortTimestamp = 1L))

    @Test fun brokenEpisodeAndCustomImagesHaveOrderedAlternatives() {
        val card = ContinueWatchingItem.InProgress(progress, episodeThumbnail = "broken",
            customLandscapePoster = "custom", originalPoster = "original")
        assertEquals(listOf("broken", "custom", "show", "poster", "original", "logo"),
            card.homeImages(true, false).map { it.url })
        assertEquals("custom", card.homeImages(false, false).first().url)
    }

    @Test fun nextUpAndShuffleWithNoStillUseTheShowBackdrop() {
        val card = next.copy(info = next.info.copy(thumbnail = "  ", poster = null), shufflePlayback = true)
        assertEquals(listOf(HomeImage("show"), HomeImage("logo", true)), card.homeImages(true, false))
        assertEquals("show", next.copy(info = next.info.copy(thumbnail = null)).homeImages(true, false).first().url)
    }

    @Test fun nextUpRespectsBothThumbnailAndSpoilerPreferences() {
        assertEquals("still", next.homeImages(true, false).first().url)
        assertEquals("show", next.homeImages(false, false).first().url)
        assertFalse(next.homeImages(true, true).any { it.url == "still" })
    }

    @Test fun blankNullAndDuplicateArtworkNeverBlockFallback() {
        assertEquals(listOf(HomeImage("original")), homeImages(null, " ", "NULL", " original ", "original"))
        assertTrue(homeImages(null, "null", logo = " ").isEmpty())
    }

    @Test fun useFreshDetailsArtWithoutRetryingFailedUrls() {
        val first = homeImages("still", "poster", logo = "logo")
        val cached = homeImages("show", "poster", "still", logo = "logo")
        assertEquals(listOf(HomeImage("show"), HomeImage("logo", true)), remainingImages(first, cached))
        assertEquals(listOf(HomeImage("logo", true)), remainingImages(first, emptyList()))
        assertTrue(remainingImages(homeImages("bad"), homeImages("bad")).isEmpty())
    }
}
