package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.data.EpgDatabase
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class CricketPrematchTest {
    private val minute = 60_000L
    private val start = Instant.parse("2026-12-26T07:05:00Z").toEpochMilli()
    private val now = start - 10 * minute
    private val settings = SportsSettings(region = "AU")
    private val fox = LiveChannel("fox501", "au", "Austreams", "AU: Fox Sports 501", null, null, null,
        "sport", "Sports", 501, "https://fixture.invalid/501")

    private fun game(status: String = "Prematch", at: Long = now, format: Int = 6,
        label: String = status, completed: Boolean = false): SportsEvent {
        val competition = when (format) {
            4 -> "Sheffield Shield"
            5 -> "One-Day Cup"
            6 -> "KFC BBL|16"
            else -> "International Cricket"
        }
        return CricketAustralia.parse("""{"fixtures":[{"id":40730,"gameTypeId":$format,
            "competition":{"name":"$competition"},"startDateTime":"2026-12-26T07:05:00Z",
            "homeTeam":{"id":109,"name":"Sydney Sixers Men","shortName":"SIX"},
            "awayTeam":{"id":103,"name":"Brisbane Heat Men","shortName":"HEA"},
            "tossResult":"Sydney Sixers won the toss and elected to bat.",
            "gameStatusId":"$status","gameStatus":"$label","isLive":false,
            "isInProgress":true,"isCompleted":$completed}]}""", at).single()
    }

    @Test fun tossKeepsEveryFormatInMySportsAndCricketWithoutClaimingPlay() {
        for (format in CricketAustralia.formats) {
            val first = game(format = format)
            assertEquals(GameState.PRE, first.state)
            assertNotNull(first.toss)
            val next = first.copy(id = "later", startMs = start + 190 * minute)
            val events = listOf(next, first)
            val follows = SportsFollows(pins = listOf(first.leagueId))
            val filters = SportsPageFilters(settings, follows, setOf(first.leagueId), listOf(Sport.CRICKET))
            for (chip in listOf(CHIP_MINE, CHIP_SPORT + Sport.CRICKET.name)) {
                val page = SportsPageLists.build(SportsPageRequest(0, chip, first.id), filters,
                    SportsDisplayFeed(events, events, now), emptyMap(), now, start + 240 * minute, true, true, null)
                assertEquals(0, page.liveCount)
                val teams = requireNotNull(page.teams)
                assertEquals(listOf(first, next), teams.rows.single { it.key == "up" }.events)
                assertEquals(first, teams.heroes.first())
                assertEquals(first, teams.rows.first { it.kind == SportsRow.Kind.LEAGUE }.events.first())
            }
        }
    }

    @Test fun explicitStatusWinsOverTossFlagAndOldPagesRecover() {
        assertEquals(GameState.PRE, game("", start + minute, label = "Pre-match").state)
        assertEquals(GameState.PRE, game("").state)
        assertEquals(GameState.POST, game(completed = true).state)
        assertEquals(GameState.LIVE, game("InPlay", start).state)
        val old = game().copy(state = GameState.OFF)
        assertEquals(GameState.PRE, SportsPageSnapshot.display(old, now, now)?.state)
        assertTrue(SportsPageSnapshot.display(old, now, start)!!.awaitingUpdate)
        for (status in listOf("Postponed", "Abandoned", "Cancelled")) {
            val off = game(status, label = "")
            assertEquals(GameState.OFF, off.state)
            assertFalse(off.isPausedOngoingCricket(start))
            assertFalse(off.isDelayedCricketStart(now))
            assertTrue(SportsCurrentGuide.fixtures(listOf(off)).isEmpty())
        }
    }

    @Test fun delaysStayVisibleBeforeAndAfterStartButDoNotCountAsLive() {
        for (status in listOf("Delayed", "Rain Delay", "BadLight", "Bad Light", "Suspended")) {
            val ev = game(status)
            assertEquals(GameState.OFF, ev.state)
            assertFalse(ev.isPausedOngoingCricket(now))
            assertTrue(ev.isPausedOngoingCricket(start))
            assertEquals(listOf(ev), SportsCurrentGuide.fixtures(listOf(ev)))
            for (at in listOf(now, start)) {
                val page = SportsRows.build(listOf(ev), SportsFollows(pins = listOf(ev.leagueId)), at) { true }
                assertEquals(ev, page.rows.single { it.key == "up" }.events.single())
                assertEquals(ev, page.heroes.single())
            }
        }
    }

    @Test fun providerOnlyScheduleAppearsBeforeCoverageAndRetainsTheBroadcastTime() {
        val fixture = game()
        val stream = MappingStream(FREE_HOST, 7)
        val link = MappingLink(stream, 95, 1, start - 5 * minute, start + 190 * minute)
        val mapped = fixture.copy(id = "espn:cricket/8044:1545509~d1", leagueId = "cricket/8044",
            source = EventSource.MAPPED)
        val record = MappingRecord(mapped, true, listOf(link))
        val league = League(mapped.leagueId, Sport.CRICKET, "Big Bash League", "BBL", minutes = 240)
        val base = MappingBase(now, mapOf(league.id to league), mapOf(mapped.id to record))
        val inventory = MappingInventory(mapOf(stream to listOf(fox)), emptyMap(), emptyMap(), settings)
        for (ev in listOf(fixture, game("RainDelay"))) {
            val channels = requireNotNull(base.record(ev)).resolve(ev, inventory, base, null, now)
            assertEquals(fox, channels.single().channel)
            assertEquals(link.start, channels.single().airingStartMs)
            assertNull(channels.single().program)
        }
        assertTrue(record.resolve(game("Cancelled"), inventory, base, null, now).isEmpty())
        assertTrue(record.resolve(game("InPlay", start), inventory, base, null, start).isEmpty())
        val available = MappingAvailability(start, base.at, emptySet())
        val delayed = game("Delayed", start)
        assertEquals(fox, record.resolve(delayed, inventory, base, available, start).single().channel)
        assertTrue(record.resolve(delayed.copy(endMs = start), inventory, base, available, start).isEmpty())
    }

    @Test fun scheduledGuideChannelSurvivesAlongsideAnotherProviderBeforeAndDuringCoverage() {
        val other = fox.copy(key = "other", sourceId = "other", sourceName = "Pengu")
        val mapped = ChannelMatch(other, 95, "Scheduled channel", null, "HD", false, mapped = true)
        val match = EpgProgram(start - 5 * minute, start + 180 * minute, "BBL : Sydney Sixers v Brisbane Heat")
        val previous = EpgProgram(start - 155 * minute, match.startMs, "Test : AUS v NZL Third Test Day 1 S3")
        val db = mockk<EpgDatabase>()
        every { db.visitMatchPrograms(any(), any(), any(), any(), any(), any()) } answers {
            val words = arg<Collection<String>>(3)
            for (p in listOf(previous, match)) {
                if (p.startMs in firstArg<Long>() until secondArg<Long>() && p.stopMs > thirdArg<Long>() &&
                    words.any { it.length >= 3 && p.title.contains(it, ignoreCase = true) })
                    lastArg<(String, EpgProgram) -> Unit>()(fox.key, p)
            }
        }
        val matcher = SportsMatcher(db)
        for ((ev, at) in listOf(game() to now, game("RainDelay") to now, game() to match.startMs,
            game("InPlay", start) to start + minute)) {
            val input = SportsMatcher.Input(listOf(ev), listOf(fox, other), emptyMap(), 0, settings, at)
            for (result in listOf(matcher.match(input), matcher.matchOpened(input, {}) {})) {
                val combined = mergeMappedChannels(result.matches, mapOf(ev.id to listOf(mapped)), settings).getValue(ev.id)
                assertEquals(setOf(fox, other), combined.map { it.channel }.toSet())
                assertEquals(match, combined.single { it.channel == fox && it.sure }.program)
            }
        }
    }
}
