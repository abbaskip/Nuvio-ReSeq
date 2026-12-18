package com.nuvio.tv.livetv.sports

import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.livetv.data.BackgroundWork
import com.nuvio.tv.livetv.player.LivePlaybackState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SportsPlaybackWorkTest {
    @Test fun `busy launcher hours can skip only one optional offscreen tick`() {
        fun due(minutes: Int, visible: Boolean = false, cached: Boolean = true,
            reminders: Boolean = false, busy: Boolean = true) =
            periodicMatchDue(minutes * 60_000L, visible, cached, reminders, busy)

        assertFalse(due(10, visible = true))
        assertFalse(due(15))
        assertTrue(due(30))
        assertTrue(due(15, visible = true))
        assertTrue(due(15, cached = false))
        assertTrue(due(15, reminders = true))
        assertTrue(due(15, busy = false))
    }

    @Test fun previewLeavesTimeBetweenGuideScansAndOpeningTvNowRefreshesSooner() {
        val cadence = SportsGuideCadence()
        assertTrue(cadence.due(0, preview = true, tvNow = false))
        cadence.completed(29_900, tvNow = false)
        assertFalse(cadence.due(30_000, preview = true, tvNow = false))
        assertFalse(cadence.due(329_899, preview = true, tvNow = false))
        assertTrue(cadence.due(329_900, preview = true, tvNow = false))
        assertTrue(cadence.due(31_000, preview = false, tvNow = false))
        assertTrue(cadence.due(31_000, preview = true, tvNow = true))
        cadence.completed(61_000, tvNow = true)
        assertFalse(cadence.due(61_001, preview = true, tvNow = true))
        assertTrue(cadence.due(91_000, preview = true, tvNow = true))
    }

    @Test fun `score catchup needs a visible idle screen without any video including trailers`() = runTest {
        for (idle in listOf(true, false)) for (visible in listOf(true, false)) for (playing in listOf(true, false)) {
            val result = sportsScoreCatchUpAllowed(flowOf(idle), flowOf(visible), flowOf(playing)).first()
            assertEquals(idle && visible && !playing, result)
        }
    }

    @Test fun `Multiview holds bulk work with an empty single player and resumes on exit`() = runTest {
        val liveOpen = MutableStateFlow(false)
        val allowed = sportsBackgroundAllowed(MutableStateFlow(true), MutableStateFlow(LivePlaybackState()),
            MutableStateFlow(false), liveOpen)
        var starts = 0
        var stops = 0
        val job = launch {
            allowed.collectLatest { ready ->
                if (ready) {
                    starts++
                    try { awaitCancellation() } finally { stops++ }
                }
            }
        }
        runCurrent()
        assertEquals(1, starts)
        liveOpen.value = true // single player was released before the panes started
        runCurrent()
        assertEquals(1, stops)
        assertFalse(allowed.first())
        liveOpen.value = false
        runCurrent()
        assertEquals(2, starts)
        job.cancelAndJoin()
    }

    @Test fun `a trailer allows scores lookups and catalogue updates while full playback still holds them`() = runTest {
        val foreground = MutableStateFlow(true)
        val viewers = MutableStateFlow(1)
        val playback = MutableStateFlow(LivePlaybackState())
        val fullscreen = MutableStateFlow(false)
        val scores = sportsScoresAllowed(foreground, playback, viewing = viewers)
        val lookups = sportsChannelLookupAllowed(foreground, viewers, fullscreen)
        val browsing = sportsBrowsingAllowed(foreground, viewers, playback, fullscreen)
        val bulk = sportsBackgroundAllowed(foreground, playback, fullscreen)
        val trailer = PlayerSessionTracker.openTrailer()
        try {
            assertTrue(PlayerSessionTracker.hasOpenTrailer)
            assertTrue(scores.first())
            assertTrue(lookups.first())
            assertTrue(browsing.first())
            assertTrue(bulk.first())
            val session = PlayerSessionTracker.open()
            try {
                trailer.close()
                assertFalse(PlayerSessionTracker.hasOpenTrailer)
                assertFalse(scores.first())
                assertFalse(lookups.first())
                assertFalse(browsing.first())
                assertFalse(bulk.first())
            } finally { session.close() }
        } finally { trailer.close() }
    }

    @Test fun `bulk scan yields between work slices and runs freely when throttling ends`() {
        var now = 0L
        val rests = mutableListOf<Long>()
        val pacing = SportsMatchPacing(nanoTime = { now }, sleep = { ms ->
            rests.add(ms)
            now += ms * 1_000_000L
        })
        repeat(12) {
            now += 1_000_000L
            pacing.checkpoint(true)
        }
        assertEquals(listOf(16L, 16L, 16L), rests)
        now += 20_000_000L
        pacing.checkpoint(false)
        assertEquals(3, rests.size)
    }

    @Test fun `whole-guide matching cancels for trailers and waits through short gaps`() = runTest {
        val viewers = MutableStateFlow(0)
        val trailer = MutableStateFlow(false)
        var scans = 0
        var cancelled = 0
        val job = launch {
            sportsBulkMatchingAllowed(viewers, trailer).matchWhenAllowed {
                scans++
                if (scans == 1) {
                    try { awaitCancellation() } finally { cancelled++ }
                }
            }
        }
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(1, scans)

        trailer.value = true
        runCurrent()
        assertEquals(1, cancelled)
        trailer.value = false
        advanceTimeBy(4_000)
        trailer.value = true
        runCurrent()
        advanceTimeBy(5_000)
        assertEquals(1, scans)

        trailer.value = false
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(2, scans)
        assertTrue(job.isCompleted)
    }

    @Test fun `opening Sports skips the delay once all overlapping previews have closed`() = runTest {
        val viewers = MutableStateFlow(0)
        val trailer = PlayerSessionTracker.openTrailer()
        val next = PlayerSessionTracker.openTrailer()
        try {
            var scans = 0
            val job = launch {
                sportsBulkMatchingAllowed(viewers).matchWhenAllowed { scans++ }
            }
            runCurrent()
            trailer.close()
            advanceTimeBy(6_000)
            assertEquals(0, scans)
            next.close()
            advanceTimeBy(500)
            assertEquals(0, scans)
            viewers.value = 1
            runCurrent()
            assertEquals(1, scans)
            assertTrue(job.isCompleted)
        } finally {
            trailer.close()
            next.close()
        }
    }

    @Test fun `a trailer handoff to full playback keeps the pass pending until the player closes`() = runTest {
        val trailer = PlayerSessionTracker.openTrailer()
        val player = PlayerSessionTracker.open()
        try {
            var scans = 0
            val job = launch { sportsBulkMatchingAllowed(MutableStateFlow(1)).matchWhenAllowed { scans++ } }
            runCurrent()
            trailer.close()
            advanceTimeBy(6_000)
            assertEquals(0, scans)
            player.close()
            runCurrent()
            assertEquals(1, scans)
            assertTrue(job.isCompleted)
        } finally {
            player.close()
            trailer.close()
        }
    }

    @Test fun `a guide revision ends the stale pass without waiting for another playback change`() = runTest {
        val allowed = MutableStateFlow(true)
        val job = launch {
            allowed.matchWhenAllowed { throw CancellationException("Guide changed during Sports discovery") }
        }
        runCurrent()
        assertTrue(job.isCompleted)
        assertFalse(job.isCancelled)
        assertEquals(0, allowed.subscriptionCount.value)
    }

    @Test fun `a trailer frees the heavy job slot and leaving the app drops the pending retry`() = runTest {
        val playing = MutableStateFlow(false)
        val job = launch {
            sportsBulkMatchingAllowed(MutableStateFlow(1), playing).matchWhenAllowed {
                BackgroundWork.heavy { awaitCancellation() }
            }
        }
        runCurrent()
        assertEquals(1, BackgroundWork.heavyJobs.value)
        playing.value = true
        runCurrent()
        assertEquals(0, BackgroundWork.heavyJobs.value)
        job.cancelAndJoin()
        assertEquals(0, playing.subscriptionCount.value)
        playing.value = false
        runCurrent()
        assertEquals(0, BackgroundWork.heavyJobs.value)
    }

    @Test fun `opening Sports unlocks the catalogue while bulk work is suspended`() = runTest {
        val background = MutableStateFlow(false)
        val viewers = MutableStateFlow(0)
        val catalogue = sportsCatalogueAllowed(background, viewers)
        assertFalse(catalogue.first())
        viewers.value = 1
        assertTrue(catalogue.first())
        viewers.value = 0
        background.value = true
        assertTrue(catalogue.first())
    }

    @Test fun `selected but inactive preview permits page lookup and scores while bulk work stays stopped`() = runTest {
        val foreground = MutableStateFlow(true)
        val viewers = MutableStateFlow(1)
        val playback = MutableStateFlow(LivePlaybackState(channelKey = "sport"))
        val fullscreen = MutableStateFlow(false)
        val vod = MutableStateFlow(false)
        assertTrue(sportsBrowsingAllowed(foreground, viewers, playback, fullscreen, vod).first())
        assertTrue(sportsScoresAllowed(foreground, playback, vod, viewers).first())
        assertFalse(sportsBackgroundAllowed(foreground, playback, fullscreen, vod).first())
        viewers.value = 0
        assertFalse(sportsBrowsingAllowed(foreground, viewers, playback, fullscreen, vod).first())
        assertFalse(sportsScoresAllowed(foreground, playback, vod, viewers).first())
        viewers.value = 1
        playback.value = playback.value.copy(isBuffering = true)
        assertFalse(sportsBrowsingAllowed(foreground, viewers, playback, fullscreen, vod).first())
        assertFalse(sportsScoresAllowed(foreground, playback, vod, viewers).first())
        assertTrue(sportsChannelLookupAllowed(foreground, viewers, fullscreen, vod).first())
        fullscreen.value = true
        assertFalse(sportsChannelLookupAllowed(foreground, viewers, fullscreen, vod).first())
    }

    @Test fun `tuning cancels bulk work throughout preview and full screen until playback stops`() = runTest {
        val foreground = MutableStateFlow(true)
        val viewers = MutableStateFlow(1)
        val playback = MutableStateFlow(LivePlaybackState())
        val fullscreen = MutableStateFlow(false)
        val vod = MutableStateFlow(false)
        var starts = 0
        var stops = 0
        val job = launch {
            sportsBackgroundAllowed(foreground, playback, fullscreen, vod).collectLatest { allowed ->
                if (allowed) {
                    starts++
                    try { awaitCancellation() } finally { stops++ }
                }
            }
        }
        runCurrent()
        assertEquals(1, starts)
        playback.value = LivePlaybackState(channelKey = "sport", isBuffering = true)
        runCurrent()
        assertEquals(1, stops)
        fullscreen.value = true
        viewers.value = 0
        playback.value = LivePlaybackState(channelKey = "sport", isPlaying = true)
        runCurrent()
        assertEquals(1, starts)
        fullscreen.value = false // guide is visible, Sports remains off screen
        runCurrent()
        assertEquals(1, starts)
        viewers.value = 1
        runCurrent()
        assertEquals(1, starts)
        assertTrue(sportsBrowsingAllowed(foreground, viewers, playback, fullscreen, vod).first())
        playback.value = LivePlaybackState()
        runCurrent()
        assertEquals(2, starts)
        playback.value = playback.value.copy(videoWidth = 1920, videoHeight = 1080)
        runCurrent()
        assertEquals(2, starts)
        vod.value = true
        runCurrent()
        assertEquals(2, stops)
        vod.value = false
        runCurrent()
        assertEquals(3, starts)
        foreground.value = false
        runCurrent()
        assertEquals(3, stops)
        job.cancelAndJoin()
    }

    @Test fun `score polling yields throughout startup rebuffering reconnects and VOD`() = runTest {
        val foreground = MutableStateFlow(true)
        val playback = MutableStateFlow(LivePlaybackState(channelKey = "sport", isBuffering = true))
        val vod = MutableStateFlow(false)
        val allowed = sportsScoresAllowed(foreground, playback, vod)
        assertFalse(allowed.first())
        playback.value = playback.value.copy(isPlaying = true, isBuffering = false)
        assertTrue(allowed.first())
        playback.value = playback.value.copy(isPlaying = false, isBuffering = true)
        assertFalse(allowed.first())
        playback.value = playback.value.copy(isBuffering = false, reconnectAttempt = 1)
        assertFalse(allowed.first())
        playback.value = playback.value.copy(isPlaying = true)
        vod.value = true
        assertFalse(allowed.first())
        vod.value = false
        foreground.value = false
        assertFalse(allowed.first())
    }

    @Test fun `bounded refinement cancels with playback and leaves no observer after completion`() = runTest {
        val allowed = MutableStateFlow(true)
        var stopped = false
        val job = launch {
            allowed.whileAllowed {
                try { awaitCancellation() } finally { stopped = true }
            }
        }
        runCurrent()
        allowed.value = false
        runCurrent()
        assertTrue(stopped)
        assertTrue(job.isCompleted)
        allowed.value = true
        allowed.whileAllowed { }
        assertEquals(0, allowed.subscriptionCount.value)
    }

    @Test fun `cancellation never enters a cache fallback or retry`() = runTest {
        var fallback = false
        val job = launch {
            sportsCatching { awaitCancellation() }.getOrElse { fallback = true }
        }
        runCurrent()
        job.cancelAndJoin()
        assertFalse(fallback)
    }
}
