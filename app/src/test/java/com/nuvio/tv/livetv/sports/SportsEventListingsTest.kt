package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.EpgProgram
import org.junit.Assert.*
import org.junit.Test

class SportsEventListingsTest {
    @Test fun `guide ticks reuse unchanged airings but publish the exact start and stop`() {
        val future = event("guide", 100L, GameState.PRE, EventSource.GUIDE)
            .copy(endMs = 200L, status = null, awaitingUpdate = false)
        assertSame(future, SportsEventListings.guideAiring(future, 99L))
        val live = SportsEventListings.guideAiring(future, 100L)!!
        assertEquals(GameState.LIVE, live.state)
        assertSame(live, SportsEventListings.guideAiring(live, 199L))
        assertNull(SportsEventListings.guideAiring(live, 200L))
        assertEquals(live, SportsEventListings.guideAiring(live.copy(status = "stale", awaitingUpdate = true), 150L))
    }

    @Test fun `partial matches cannot hide all fixtures while first matching is unfinished`() {
        val a = event("a", now, GameState.LIVE)
        val b = event("b", now + hour, GameState.PRE)
        val fixtures = listOf(a, b)
        val channel = io.mockk.mockk<ChannelMatch>()
        val partial = mapOf("another-league" to listOf(channel))
        assertEquals(fixtures, SportsEventListings.onMyChannels(fixtures, partial, true, false, now) { false })
        assertTrue(SportsEventListings.onMyChannels(fixtures, partial, true, true, now) { false }.isEmpty())
        assertEquals(listOf(a), SportsEventListings.onMyChannels(fixtures, partial + (a.id to listOf(channel)), true, true, now) { false })
        assertEquals(fixtures, SportsEventListings.onMyChannels(fixtures, partial, true, true, now) { true })
    }

    private val day = 10 * 86_400_000L
    private val hour = 3_600_000L
    private val now = day + 12 * hour

    @Test fun `overdue games keep their time position while waiting for provider confirmation`() {
        for (league in listOf("basketball/nba", "soccer/eng.1", "basketball/mens-college-basketball", "basketball/womens-college-basketball")) {
            fun college(id: String, at: Long) = event(id, at, GameState.PRE).copy(leagueId = league)
            val early = college("3am", day + 3 * hour)
            val live = event("live", now - hour, GameState.LIVE)
            val pending = college("recent tip", now - 10 * 60_000L)
            val next = college("next", now + hour)
            val input = listOf(next, pending, early, live)
            val listed = SportsEventListings.allEvents(input, day, day + 24 * hour, now)
            assertEquals(listOf(early, live, pending, next), listed)
            assertEquals(3, SportsEventListings.entryIndex(listed, now))
            val otherChannel = mapOf("other" to listOf(io.mockk.mockk<ChannelMatch>()))
            assertEquals(listOf(early), SportsEventListings.onMyChannels(input, otherChannel, true, true, now) { false })
            assertEquals("Result pending", early.pendingStatusLabel(now))
            assertEquals("Status pending", pending.pendingStatusLabel(now))
            assertTrue(early.pastScheduledStart(now))
            assertFalse(next.pastScheduledStart(now))
            assertFalse(college("tip", now).pastScheduledStart(now))
            assertFalse(early.copy(hasTime = false).pastScheduledStart(now))
            assertFalse(early.copy(state = GameState.OFF).pastScheduledStart(now))
            val final = early.copy(state = GameState.POST, status = "Final")
            assertFalse(final.pastScheduledStart(now))
            assertEquals(listOf(final, live, pending, next), SportsEventListings.allEvents(input - early + final, day, day + 24 * hour, now))
            assertTrue(SportsEventListings.tvNow(input, now).isEmpty())
        }
    }

    private fun event(id: String, at: Long, state: GameState, source: EventSource = EventSource.ESPN) =
        SportsEvent(id, "basketball/nba", at, true, state, id, null, null, null, null, source = source)

    @Test fun `timeline opens on next timed fixture and retains finished and delayed fixtures`() {
        val fixtures = listOf(
            event("result", now - 3 * hour, GameState.POST),
            event("delayed", now - 2 * hour, GameState.PRE),
            event("live", now - hour, GameState.LIVE),
            event("later-live", now, GameState.LIVE),
            event("upcoming", now + hour, GameState.PRE))
        val timeline = SportsEventListings.allEvents(fixtures.reversed(), day, day + 24 * hour, now)
        assertEquals(4, SportsEventListings.entryIndex(timeline, now))
        assertEquals(2, SportsEventListings.entryIndex(timeline, now, ready = true))
        assertEquals(0, SportsEventListings.entryIndex(timeline, now, ready = true, today = false))
        assertEquals(1, SportsEventListings.entryIndex(listOf(fixtures[0], fixtures[0].copy(startMs = now - hour)), now, ready = true))
        assertEquals(listOf(fixtures[0], fixtures[1], fixtures[2], fixtures[3], fixtures[4]), timeline)
    }

    @Test fun `timeline opens on upcoming event when none are live and handles past or empty days`() {
        val result = event("result", now - hour, GameState.POST)
        val postponed = event("postponed", now, GameState.OFF)
        val upcoming = event("upcoming", now + hour, GameState.PRE)
        assertEquals(2, SportsEventListings.entryIndex(listOf(result, postponed, upcoming), now))
        assertEquals(0, SportsEventListings.entryIndex(listOf(result, postponed), now))
        assertEquals(0, SportsEventListings.entryIndex(emptyList(), now))
        val live = event("live", now - hour, GameState.LIVE)
        val dateOnly = upcoming.copy(hasTime = false)
        val stale = live.copy(awaitingUpdate = true)
        assertEquals(3, SportsEventListings.entryIndex(listOf(stale, dateOnly, upcoming, upcoming.copy(startMs = now)), now))
        assertEquals(2, SportsEventListings.entryIndex(listOf(stale, dateOnly, live), now))
    }

    @Test fun `only provider fixtures appear in All Events even when guide show names a match`() {
        val events = EventSource.entries.map { source -> event(source.name, now, GameState.LIVE, source) }
        val result = SportsEventListings.allEvents(events, day, day + 24 * hour, now)
        assertEquals(setOf(EventSource.ESPN, EventSource.FIXTURES, EventSource.THESPORTSDB, EventSource.CRICKET_AUSTRALIA, EventSource.MAPPED), result.map { it.source }.toSet())
        assertFalse(result.any { it.source == EventSource.GUIDE })
    }

    @Test fun `today groups finished live and upcoming and moves newly finished games before long running live sport`() {
        val team = TeamInfo("basketball/nba", "1", "Team", "Team", "TM", null, null, null, null)
        val finished = event("result", day + hour, GameState.POST).copy(
            away = Side(team, "101", null, false, false),
            home = Side(team.copy(id = "2"), "105", null, true, true))
        val upcoming = event("upcoming", now + hour, GameState.PRE, EventSource.THESPORTSDB)
        val live = event("live", now - hour, GameState.LIVE)
        val allDayLive = event("test-cricket", day - 48 * hour, GameState.LIVE).copy(
            leagueId = "guide/cricket", hasTime = false, endMs = day + 18 * hour)
        // Start time determines order within each status, regardless of sport or provider.
        val laterLive = event("later-live", now, GameState.LIVE, EventSource.FIXTURES).copy(leagueId = "racing/f1")
        val fixtures = listOf(upcoming, laterLive, live, allDayLive, finished)
        val result = SportsEventListings.allEvents(fixtures, day, day + 24 * hour, now)
        assertEquals(listOf(finished, allDayLive, live, laterLive, upcoming), result)
        assertEquals(listOf("101", "105"), result.first().sides.map { it.score })
        assertTrue(result.first().hasScore)
        assertSame(finished, result.first()) // Original IDs/data still open the normal details page.
        val newlyFinished = live.copy(state = GameState.POST)
        val updated = fixtures.map { if (it.id == live.id) newlyFinished else it }
        assertEquals(listOf(finished, newlyFinished, allDayLive, laterLive, upcoming),
            SportsEventListings.allEvents(updated, day, day + 24 * hour, now))
    }

    @Test fun `date navigation excludes neighbouring fixtures but retains overnight live event today`() {
        val yesterday = event("yesterday", day - hour, GameState.POST)
        val overnight = event("overnight", day - hour, GameState.LIVE)
        val tomorrow = event("tomorrow", day + 24 * hour, GameState.PRE)
        val today = event("today", day, GameState.PRE)
        val events = listOf(tomorrow, yesterday, today, overnight)
        assertEquals(listOf(today, overnight), SportsEventListings.allEvents(events, day, day + 24 * hour, now))
        assertEquals(listOf(tomorrow), SportsEventListings.allEvents(events, day + 24 * hour, day + 48 * hour, now))
    }

    @Test fun `multi day event remains on today and appears only once as a result`() {
        val tournament = event("tournament", day - 48 * hour, GameState.LIVE).copy(hasTime = false, endMs = day + hour * 18)
        assertEquals(listOf(tournament), SportsEventListings.allEvents(listOf(tournament), day, day + 24 * hour, now))
        val finished = tournament.copy(state = GameState.POST, endMs = now - hour)
        assertEquals(listOf(finished), SportsEventListings.allEvents(listOf(finished), day, day + 24 * hour, now))
        assertTrue(SportsEventListings.allEvents(listOf(finished), day + 24 * hour, day + 48 * hour, now).isEmpty())
    }

    @Test fun `TV Now uses actual airing intervals including replays instead of cached status`() {
        fun airing(id: String, start: Long, stop: Long, state: GameState) =
            event(id, start, state, EventSource.GUIDE).copy(
                guideHits = listOf("channel" to EpgProgram(start, stop, id)), endMs = stop)
        val finished = airing("finished", now - hour, now, GameState.LIVE)
        val upcoming = airing("upcoming", now + 1, now + hour, GameState.LIVE)
        val replay = airing("Replay", now - hour, now + hour, GameState.PRE)
        val starting = airing("show", now, now + hour, GameState.PRE)
        val fixture = event("live-fixture", now, GameState.LIVE)
        assertEquals(listOf(replay, starting), SportsEventListings.tvNow(listOf(starting, upcoming, fixture, finished, replay), now))
        assertTrue(replay.isReplay)
    }

    @Test fun `gaps between merged airings are not treated as on air`() {
        val show = event("merged", now - 2 * hour, GameState.LIVE, EventSource.GUIDE).copy(
            endMs = now + 2 * hour,
            guideHits = listOf(
                "first" to EpgProgram(now - 2 * hour, now - hour, "show"),
                "second" to EpgProgram(now + hour, now + 2 * hour, "show")))
        assertTrue(SportsEventListings.tvNow(listOf(show), now).isEmpty())
        assertEquals(listOf(show), SportsEventListings.tvNow(listOf(show), now + hour))
    }
}
