package com.nuvio.tv.livetv.calendar

import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.sports.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CalendarTestMatchesTest {
    private val zone = ZoneId.of("Australia/Sydney")
    private val date = LocalDate.of(2026, 12, 27)
    private val day = date.toEpochDay()
    private val start = date.minusDays(1).atTime(10, 30).atZone(zone).toInstant().toEpochMilli()
    private val parent = "taxonomy/cricket.tests-first-class"
    private val espn = "cricket/19430"

    private fun fixture(id: String, home: String, away: String, league: String = "ca/test"): SportsEvent {
        fun side(name: String, host: Boolean) = Side(TeamInfo(league, name, name, name, name,
            null, null, null, null), null, null, false, host)
        return SportsEvent(id, league, start, true, GameState.PRE, "$home v $away", null, null,
            side(away, false), side(home, true), endMs = start + 4 * 86_400_000L + 7 * 3_600_000L,
            source = if (league == "ca/test") EventSource.CRICKET_AUSTRALIA else EventSource.ESPN)
    }

    private fun airing(channel: String, title: String, hour: Int = 10): SportsEvent {
        val at = date.atTime(hour, 30).atZone(zone).toInstant().toEpochMilli()
        val p = EpgProgram(at, at + 3 * 3_600_000L, "Live: $title", "Live coverage, Day 2")
        return SportsEvent(channel + hour, parent, at, true, GameState.PRE, title, p.description, null,
            null, null, source = EventSource.GUIDE, guideHits = listOf(channel to p), endMs = p.stopMs)
    }

    private fun rows(events: List<SportsEvent>, window: CalendarWindow = CalendarWindow(day, day),
        follows: SportsFollows = SportsFollows(leagues = setOf("guide/cricket"))) =
        CalendarLocalListings.sportRows(events, emptyMap(), follows, SportsSettings(), emptyMap(),
            events.flatMap { it.guideHits }.associate { it.first to it.first }, window, zone)

    @Test fun twoConcurrentTestsEachHaveOneFixtureWithTheirOwnCoverageInEitherFeedOrder() {
        val events = listOf(
            fixture("short1", "NZ", "AUS", espn), fixture("short2", "ENG", "SA", espn),
            airing("A", "Australia v BLACKCAPS", 9), airing("B", "AUS vs NZ"),
            airing("C", "England v Proteas"), airing("D", "RSA v ENG"),
            airing("A", "New Zealand v Australia", 13), airing("unknown", "Test Cricket"),
            fixture("ca1", "Australia", "New Zealand"), fixture("ca2", "South Africa", "England")
        )
        for (input in listOf(events, events.reversed())) {
            val cards = rows(input)
            assertEquals(listOf("ca1", "ca2"), cards.map { it.contentId }.sortedBy { it })
            for ((id, channels) in mapOf("ca1" to listOf("A", "A", "B"), "ca2" to listOf("C", "D"))) {
                val card = cards.single { it.contentId == id }
                assertEquals(2L, card.matchDay)
                assertEquals(2, card.channelCount)
                assertEquals(channels, card.fixture!!.guideHits.map { it.first }.sorted())
            }
        }
    }

    @Test fun oneCardPerLocalDaySurvivesAFollowOnOnlyTheOtherFeed() {
        val full = fixture("ca", "Australia", "New Zealand")
        val short = fixture("other", "AUS", "NZL", espn).copy(title = "2nd Test")
        val follows = SportsFollows(reminders = listOf(SportsReminder(short.id, short.title, start)))
        val cards = rows(listOf(short, full, airing("sky", "Black Caps vs Australia", 9)),
            CalendarWindow(day - 1, day + 1), follows)
        assertEquals(listOf(1L, 2L, 3L), cards.map { it.matchDay })
        assertEquals(listOf(0, 1, 0), cards.map { it.channelCount })
        assertTrue(cards.all { it.contentId == full.id })
    }

    @Test fun separateSquadsFormatsAndTestNumbersStaySeparate() {
        val game = fixture("open", "South Africa", "England").copy(title = "1st Test")
        val others = listOf(game.copy(id = "next", title = "2nd Test"),
            fixture("women", "South Africa Women", "England Women", espn),
            fixture("youth", "South Africa U19", "England U19", espn),
            fixture("odi", "South Africa", "England", "ca/odi"))
        assertEquals(5, rows(others + game).size)
    }

    @Test fun daySpecificMappingsBelongToTheScheduledMatchEvenAfterDayTwo() {
        val match = fixture("ca", "Australia", "New Zealand")
        val days = (1..5).map { n ->
            val at = start + (n - 1) * 86_400_000L
            fixture("espn:cricket/19430:10~d$n", "AUS", "NZ", espn).copy(source = EventSource.MAPPED,
                startMs = at, endMs = at + 8 * 3_600_000L, subtitle = "Day $n of 5")
        }
        val mappings = days.associate { it.id to listOf(it.id) }
        val names = mappings.keys.associateWith { it } + ("sky" to "Sky")
        val cards = CalendarLocalListings.sportRows(days + match + airing("sky", "Australia v BLACKCAPS", 9),
            emptyMap(), SportsFollows(), SportsSettings(), mappings, names, CalendarWindow(day - 1, day + 3),
            zone, allSports = true, mapped = mappings.keys)
        assertEquals(5, cards.size)
        cards.forEachIndexed { i, card ->
            assertEquals("ca", card.contentId)
            assertEquals(listOf(days[i].id), card.fixture!!.calendarMappingIds)
            assertEquals(if (i == 1) 2 else 1, card.channelCount)
            assertEquals(days[i].startMs, card.time)
        }
    }

    @Test fun sharedGuideTitleIsSplitByProgrammeBeforeItCanCreateAnotherCard() {
        val first = airing("A", "Test Cricket")
        val second = airing("B", "Test Cricket")
        val slots = listOf(first to "Australia v BLACKCAPS", second to "England v Proteas").map { (air, description) ->
            val (key, p) = air.guideHits.single()
            key to p.copy(description = "Live coverage, $description, Day 2")
        }
        val cards = rows(listOf(first.copy(guideHits = slots), fixture("ca1", "Australia", "New Zealand"),
            fixture("ca2", "South Africa", "England")))
        assertEquals(mapOf("ca1" to "A", "ca2" to "B"), cards.associate { it.contentId to it.fixture!!.guideHits.single().first })
    }
}
