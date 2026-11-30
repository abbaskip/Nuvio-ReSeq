package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.usenet.ProviderArticleStats
import com.nuvio.tv.core.usenet.UsenetTransferStats
import org.junit.Assert.*
import org.junit.Test

class PlaybackStallMonitorTest {
    private fun player(position: Long, buffering: Boolean = false, playing: Boolean = true) =
        PlayerSnapshot(20000, 0, 0, 900000, 0, null, positionMs = position, ready = !buffering,
            buffering = buffering, playWhenReady = playing)

    @Test fun pauseIsQuietAndSeekGetsItsOwnLoadingWindow() {
        val monitor = PlaybackStallMonitor()
        assertNull(monitor.sample(player(1000), null, 0))
        assertNull(monitor.sample(player(1000, playing = false), null, 1000))
        assertEquals("seeking", monitor.sample(player(90000, buffering = true), null, 2000)?.label)
        assertEquals("stalled", monitor.sample(player(90000, buffering = true), null, 17000)?.label)
        assertNull(monitor.sample(player(91100), null, 18000))
        assertNull(monitor.sample(null, null, 19000))
    }

    @Test fun reportsOnlyNewProviderErrorsAndSeparatesAStalledPictureFromBuffering() {
        val monitor = PlaybackStallMonitor()
        val stats = UsenetTransferStats(2, 1000, null, listOf(ProviderArticleStats(1, 2, 1, 0, 9)))
        assertNull(monitor.sample(player(1000), stats, 0))
        assertTrue(monitor.sample(player(1000), stats, 1000)!!.value.contains("picture frozen"))
        val missing = stats.copy(providers = listOf(stats.providers.single().copy(missing = 2)))
        assertTrue(monitor.sample(player(1000, buffering = true), missing, 2000)!!.value.contains("missing articles"))
        val failure = stats.copy(streamFailure = "missing-article")
        assertEquals(DebugStatSeverity.DANGER, monitor.sample(player(50000, buffering = true), failure, 3000)?.severity)
    }
}
