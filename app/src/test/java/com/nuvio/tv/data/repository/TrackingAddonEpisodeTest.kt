package com.nuvio.tv.data.repository

import com.nuvio.tv.domain.model.EpisodeCoordinates
import com.nuvio.tv.domain.model.EpisodeSourceIdentity
import com.nuvio.tv.domain.model.TvdbPlaybackContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackingAddonEpisodeTest {
    private val first = EpisodeSourceIdentity("tt1:1:4", EpisodeCoordinates(1, 4), listOf(44L), "first", 20)
    private val second = EpisodeSourceIdentity("tt1:1:5", EpisodeCoordinates(1, 5), listOf(55L), "second", 20)
    private val ordered = TvdbPlaybackContext(7, "dvd", 99, 3, 9, listOf(44L, 55L), "tt1:3:9",
        expectedRuntimeMinutes = 40, providerSources = listOf(first, second))

    @Test fun `combined alternate order playback reports position in the verified provider episode`() {
        assertEquals(TrackingAddonPosition("tt1:1:5", 300_000, 1_200_000),
            trackingAddonPosition("tt1:3:9", 1_500_000, 2_400_000, ordered))
    }

    @Test fun `uncertain or short combined sources never scrobble the displayed number`() {
        assertNull(trackingAddonPosition("tt1:3:9", 2_000, 60_000, ordered))
        assertNull(trackingAddonPosition("tt1:3:9", 2_000, 2_400_000, ordered.copy(providerSources = null)))
    }

    @Test fun `provider default playback retains its video ID and timeline`() {
        assertEquals(TrackingAddonPosition("custom-id", 2_000, 60_000), trackingAddonPosition("custom-id", 2_000, 60_000, null))
    }
}
