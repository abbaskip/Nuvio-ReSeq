package com.nuvio.tv.livetv.sports

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.player.LivePlaybackState
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import com.nuvio.tv.livetv.record.LiveTvRecordingScheduler
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SportsPageNavigationTest {
    @Test fun navigatingReusesTheDisplayedFeedButAnUpdatedFixtureReplacesIt() = runBlocking {
        val now = System.currentTimeMillis()
        val league = "basketball/nba"
        val game = SportsEvent("game", league, now, true, GameState.LIVE, "Home at Away",
            null, "First quarter", null, null)
        val eventFeed = MutableStateFlow(listOf(game))
        val repository = mockk<SportsRepository>(relaxed = true) {
            every { events } returns eventFeed
            every { known } returns eventFeed
            every { localLeagues } returns MutableStateFlow(emptyMap())
            every { hasMappingSource } returns flowOf(false)
            every { settings } returns MutableStateFlow(SportsSettings())
            every { follows } returns MutableStateFlow(SportsFollows())
            every { matches } returns MutableStateFlow(emptyMap())
            every { channelsMatched } returns MutableStateFlow(true)
            every { scheduleLoaded } returns MutableStateFlow(true)
            every { activeLeagues(any(), any()) } returns listOf(requireNotNull(SportsCatalog.league(league)))
            every { dayStart(any()) } answers { now - 1000L + firstArg<Int>() * 86_400_000L }
        }
        val preferences = mockk<LiveTvPreferences> {
            every { settings } returns flowOf(LiveTvSettings())
            every { pictureShapes } returns flowOf(emptyMap())
        }
        val live = mockk<LiveTvRepository> { every { channels } returns MutableStateFlow(emptyList()) }
        val playback = mockk<LiveTvPlaybackController> { every { state } returns MutableStateFlow(LivePlaybackState()) }
        val recordings = mockk<LiveTvRecordingScheduler> { every { schedules } returns MutableStateFlow(emptyList()) }
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            val model = SportsViewModel(repository, mockk(), mockk(), playback, preferences, live, recordings)
            try {
                val requests = MutableStateFlow(SportsPageRequest(0, CHIP_ALL, null))
                val pages = model.page(requests).produceIn(this)
                try {
                    withTimeout(10_000) {
                        val first = pages.receive()
                        requests.value = SportsPageRequest(1, CHIP_ALL, game.id)
                        var opened = pages.receive()
                        while (opened.request != requests.value) opened = pages.receive()
                        assertSame(first.events, opened.events)
                        assertEquals(game, opened.opened)
                        val secondQuarter = game.copy(status = "Second quarter")
                        eventFeed.value = listOf(secondQuarter)
                        var updated = pages.receive()
                        while (updated.opened != secondQuarter) updated = pages.receive()
                        assertNotSame(opened.known, updated.known)
                        assertEquals(requests.value, updated.request)
                    }
                } finally { pages.cancel() }
            } finally { model.viewModelScope.cancel() }
        } finally { Dispatchers.resetMain() }
    }
}
