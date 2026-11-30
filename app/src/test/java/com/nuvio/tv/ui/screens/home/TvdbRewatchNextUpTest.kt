package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tracking.RewatchEpisodeMark
import com.nuvio.tv.core.tracking.RewatchRunPosition
import com.nuvio.tv.domain.model.EpisodeCoordinates
import com.nuvio.tv.domain.model.EpisodeIdentity
import com.nuvio.tv.domain.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvdbRewatchNextUpTest {
    private fun episode(display: Int, vararg ids: Long): Video {
        val coordinates = EpisodeCoordinates(1, display)
        val key = "part-$display"
        return Video(key, key, null, null, season = 1, episode = display, overview = null,
            episodeIdentity = EpisodeIdentity(100L + display, 12L, "dvd", coordinates, null,
                providerVideoId = key, providerCoordinates = coordinates, canonicalEpisodeIds = ids.toList()))
    }

    private fun run(vararg marks: RewatchEpisodeMark) =
        RewatchRunPosition("series", seasonNumber = 8, episodeNumber = 19,
            markedAtEpochMs = 400, tvdbMarks = marks.toList())

    @Test fun recentReplayInAlternateOrderWinsOverFurthestHistoricalEpisode() {
        val first = episode(1, 72)
        val later = episode(9, 10)
        val replay = run(RewatchEpisodeMark(5, 72, 400), RewatchEpisodeMark(5, 10, 25))
        assertEquals(first, replay.selectedTvdbAnchor(listOf(later, first)))
    }

    @Test fun combinedEpisodeRequiresAllPartsFromTheSameSession() {
        val combined = episode(3, 70, 71)
        val partial = run(RewatchEpisodeMark(4, 70, 50), RewatchEpisodeMark(5, 71, 400))
        assertNull(partial.selectedTvdbAnchor(listOf(combined)))
        val complete = run(RewatchEpisodeMark(5, 70, 50), RewatchEpisodeMark(5, 71, 400))
        assertEquals(combined, complete.selectedTvdbAnchor(listOf(combined)))
    }

    @Test fun aCompletedCanonicalEpisodeCoversBothVerifiedDisplayParts() {
        val lastPart = episode(4, 72)
        assertEquals(lastPart, run(RewatchEpisodeMark(4, 72, 400))
            .selectedTvdbAnchor(listOf(lastPart, episode(3, 72))))
    }
}
