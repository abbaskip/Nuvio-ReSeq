package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.EpgProgram
import org.junit.Assert.*
import org.junit.Test

class SportsPageListsTest {
    private val hour = 3_600_000L
    private val day = 10 * 24 * hour
    private val now = day + 12 * hour
    private val nba = "basketball/nba"
    private fun event(id: String, start: Long, state: GameState, source: EventSource = EventSource.ESPN) =
        SportsEvent(id, nba, start, true, state, id, null, null, null, null, source = source)

    @Test fun followedFixturesStayInMySportsThroughKickoffAcrossTheCatalogue() {
        for (league in SportsCatalog.all.distinctBy { it.sport }) {
            val follows = SportsFollows(pins = listOf(league.id))
            val next = event("next", now + 10 * 60_000L, GameState.PRE).copy(leagueId = league.id)
            val live = next.copy(id = "live", startMs = now - hour, state = GameState.LIVE)
            val cancelled = next.copy(id = "cancelled", state = GameState.OFF, status = "Cancelled")
            val final = live.copy(id = "finished", state = GameState.POST)
            for (sport in listOf(null, league.sport)) {
                val page = SportsRows.build(listOf(next, live, cancelled, final), follows, now, sport,
                    isMine = followsForPage(follows))
                assertEquals(league.id, listOf(live, next), page.rows.single { it.key == "up" }.events)
                assertEquals(league.id, listOf(live, next), page.heroes)
            }
        }
    }

    @Test fun cachedScheduleOpensAtNextKickoffThenMovesToConfirmedLiveGame() {
        val live = event("live", now - hour, GameState.LIVE)
        val next = event("next", now + hour, GameState.PRE)
        val results = List(8) { event("result-$it", now - (it + 2) * hour, GameState.POST) }
        val filters = SportsPageFilters(SportsSettings(), SportsFollows(), setOf(nba), emptyList())
        fun page(loaded: Boolean, matched: Boolean, channels: Boolean = true, current: SportsEvent = live): SportsPageLists {
            val fixtures = results + current + next
            return SportsPageLists.build(SportsPageRequest(0, CHIP_ALL, null), filters, SportsDisplayFeed(fixtures, fixtures, now),
                emptyMap(), day, day + 24 * hour, channels, matched, null, loaded)
        }
        for (partial in listOf(page(false, false), page(false, true), page(true, false),
            page(true, true, current = live.copy(state = GameState.PRE, awaitingUpdate = true)))) {
            assertEquals("next", partial.shown[partial.entryIndex].id)
            assertFalse(partial.entrySettled)
        }
        for (ready in listOf(page(true, true), page(true, false, channels = false))) {
            assertEquals("live", ready.shown[ready.entryIndex].id)
            assertTrue(ready.entrySettled)
            assertTrue(ready.shown.take(ready.entryIndex).containsAll(results))
        }
    }

    @Test fun matchProgressReusesDisplayedEventsAndGuideOrClockChangesRefreshThem() {
        val fixture = event("scheduled", now, GameState.PRE, EventSource.VERIFIED_SCHEDULE).copy(endMs = now + hour)
        val source = listOf(fixture)
        val feed = SportsDisplayFeed(source, source, now)
        val filters = SportsPageFilters(SportsSettings(), SportsFollows(), setOf(nba), emptyList())
        fun page(ready: Boolean) = SportsPageLists.build(SportsPageRequest(0, CHIP_ALL, null),
            filters, feed, emptyMap(), day, day + 24 * hour, true, ready, null)
        assertSame(feed.events, feed.known)
        assertSame(page(false).events, page(true).events)
        assertTrue(SportsDisplayFeed(source, source, now + hour).events.isEmpty())
        assertEquals("replacement", SportsDisplayFeed(source, listOf(fixture.copy(id = "replacement")), now).known.single().id)
    }

    @Test fun progressiveMatchesReuseTheScheduleUntilWindowFeedOrClockChanges() {
        val fixtures = (0 until 2000).map { i ->
            event("game-$i", now + (i * 719 % 2000) * 60_000L, GameState.PRE)
        }
        val feed = SportsDisplayFeed(fixtures, fixtures, now)
        val end = day + 24 * hour
        val expected = SportsEventListings.allEvents(feed.known, day, end, now)
        assertEquals(expected, feed.scheduledBetween(day, end))
        assertSame(feed.scheduledBetween(day, end), feed.scheduledBetween(day, end))
        assertEquals(SportsEventListings.allEvents(feed.known, end, end + 24 * hour, now),
            feed.scheduledBetween(end, end + 24 * hour))
        val changed = SportsDisplayFeed(fixtures.drop(1), fixtures.drop(1), now + hour)
        assertEquals(SportsEventListings.allEvents(changed.known, day, end, changed.now),
            changed.scheduledBetween(day, end))

        fun elapsedMs(cached: Boolean): Double {
            var count = 0
            val start = System.nanoTime()
            repeat(24) {
                count += if (cached) feed.scheduledBetween(day, end).size
                    else SportsEventListings.allEvents(feed.known, day, end, now).size
            }
            assertEquals(24 * expected.size, count)
            return (System.nanoTime() - start) / 1_000_000.0
        }
        elapsedMs(false)
        elapsedMs(true)
        val before = List(5) { elapsedMs(false) }.sorted()[2]
        val after = List(5) { elapsedMs(true) }.sorted()[2]
        println("Sports schedule, 24 matching updates, 2000 fixtures: previous=$before ms, reused=$after ms")
    }

    @Test fun allEventsTvNowAndTeamRowsMatchTheReleasedExpressions() {
        val replay = event("Replay", now - hour, GameState.PRE, EventSource.GUIDE).copy(
            endMs = now + hour, guideHits = listOf("ch" to EpgProgram(now - hour, now + hour, "Replay")))
        val events = (0 until 300).map { event("game-$it", now - hour + it, GameState.LIVE) } + replay
        val known = events + event("result", now - 2 * hour, GameState.POST) +
            event("tomorrow", day + 30 * hour, GameState.PRE)
        val matches = mapOf("game-1" to listOf(io.mockk.mockk<ChannelMatch>(relaxed = true)))
        val active = setOf(nba)
        for (follows in listOf(SportsFollows(), SportsFollows(leagues = setOf(nba)))) {
            for (ready in listOf(false, true)) for (offset in 0..1) {
                val settings = SportsSettings(onlyOnMyChannels = true)
                val filters = SportsPageFilters(settings, follows, active,
                    SportsRows.followedSports(follows, SportsCatalog.sportsOrder(settings)))
                val start = day + offset * 24 * hour
                val display = SportsEventListings.display(events, now)
                val knownDisplay = SportsEventListings.display(known, now)
                val expected = SportsEventListings.onMyChannels(SportsEventListings.allEvents(knownDisplay, start, start + 24 * hour, now),
                    matches, true, ready, now) { isMine(it, follows) }
                for (chip in listOf(CHIP_ALL, CHIP_TV_NOW, CHIP_MINE)) {
                    val page = SportsPageLists.build(SportsPageRequest(offset, chip, "result"), filters, SportsDisplayFeed(events, known, now),
                        matches, start, start + 24 * hour, true, ready, null)
                    assertEquals(expected, page.dayEvents)
                    assertEquals(expected.count { it.state == GameState.LIVE }, page.liveCount)
                    assertSame(matches, page.matches)
                    val shown = if (chip == CHIP_TV_NOW) SportsCurrentGuide.withFixtures(
                        SportsEventListings.tvNow(display, now), SportsCurrentGuide.fixtures(display), matches, now)
                        else expected
                    assertEquals(shown, page.shown)
                    assertEquals(SportsEventListings.entryIndex(shown, now, ready, offset == 0), page.entryIndex)
                    assertEquals("result", page.opened?.id)
                    if (chip == CHIP_MINE) {
                        val rows = SportsRows.build(knownDisplay, follows, now) { isMine(it, follows) }
                        assertEquals(rows.heroes, page.teams!!.heroes)
                        assertEquals(rows.rows.map { it.key to it.events }, page.teams.rows.map { it.key to it.events })
                    }
                    if (!ready && offset == 0) assertEquals(300, page.liveCount)
                }
            }
        }
    }
}
