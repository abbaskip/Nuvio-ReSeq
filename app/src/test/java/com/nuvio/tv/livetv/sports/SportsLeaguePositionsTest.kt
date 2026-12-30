package com.nuvio.tv.livetv.sports

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsLeaguePositionsTest {
    private fun name(rank: Int) = when (rank) {
        5 -> "Liverpool"
        6 -> "Aston Villa"
        else -> "Team $rank"
    }

    private fun match(league: String, away: Int, home: Int): SportsEvent {
        fun side(rank: Int, isHome: Boolean) = Side(
            TeamInfo(league, "$rank", name(rank), name(rank), "", null, null, null, null),
            null, null, false, isHome
        )
        return SportsEvent("match", league, 0L, true, GameState.PRE, "Match", null, null,
            side(away, false), side(home, true))
    }

    private fun table(away: Int, home: Int, ranks: Iterable<Int> = 1..20): List<TeamTableSection> {
        val event = match("soccer/eng.1", away, home)
        val entries = ranks.joinToString { rank ->
            """{"id":"$rank","team":"${name(rank)}","stats":[
                {"name":"rank","displayValue":"$rank"},{"name":"gamesPlayed","displayValue":"17"},
                {"name":"pointDifferential","displayValue":"+7"},{"name":"points","displayValue":"30"}]}"""
        }
        val summary = JSONObject("""{"standings":{"groups":[{"header":"Premier League","standings":{"entries":[$entries]}}]}}""")
        return SportsExtras.parse(summary, event, Sport.FOOTBALL).table
    }

    @Test fun adjacentClubsShareTenRowsInRankOrder() {
        val section = table(5, 6).single()
        assertEquals("Premier League", section.heading)
        assertEquals(listOf("P", "GD", "Pts"), section.columns)
        assertEquals((1..10).map { "$it" }, section.rows.map { it.pos })
        assertEquals(listOf("Liverpool", "Aston Villa"), section.rows.filter { it.highlighted }.map { it.team })
        assertEquals(listOf("17", "+7", "30"), section.rows[4].values)
        assertEquals((6..15).map { "$it" }, table(11, 10).single().rows.map { it.pos })
    }

    @Test fun spareRowsShiftToTheAvailableEndWithoutCrossingGaps() {
        assertEquals((1..10).map { "$it" }, table(1, 2).single().rows.map { it.pos })
        assertEquals((11..20).map { "$it" }, table(19, 20).single().rows.map { it.pos })
        assertEquals(listOf("4", "5", "6", "7"), table(5, 6, listOf(1, 4, 5, 6, 7, 12)).single().rows.map { it.pos })
    }

    @Test fun upToSixInterveningClubsLeaveRoomForBothNeighbours() {
        for (home in 6..12) {
            val rows = table(5, home).single().rows
            assertEquals(10, rows.size)
            assertEquals(listOf("5", "$home"), rows.filter { it.highlighted }.map { it.pos })
            assertFalse(rows.first().highlighted || rows.last().highlighted)
        }
        assertEquals((4..13).map { "$it" }, table(5, 12).single().rows.map { it.pos })
    }

    @Test fun sevenInterveningClubsOrMissingRanksKeepSeparateTablesInFixtureOrder() {
        val sections = table(5, 13)
        assertEquals(listOf(listOf("12", "13", "14"), listOf("4", "5", "6")), sections.map { it.rows.map { row -> row.pos } })
        assertEquals(listOf("13", "5"), sections.map { it.rows.single { row -> row.highlighted }.pos })
        assertEquals(2, table(5, 7, listOf(4, 5, 7, 8)).size)
        val partial = table(5, 15, listOf(4, 5, 15, 16))
        assertEquals(listOf(listOf("15", "16"), listOf("4", "5")), partial.map { it.rows.map { row -> row.pos } })
    }

    @Test fun summariesWithoutRankUseFeedOrderAndSportSpecificColumns() {
        fun check(league: String, stats: Map<String, String>, labels: List<String>) {
            val event = match(league, 2, 4)
            val fields = stats.entries.joinToString { (key, value) -> """{"name":"$key","displayValue":"$value"}""" }
            val entries = (1..12).joinToString { """{"id":"$it","team":"Team $it","stats":[$fields]}""" }
            val summary = JSONObject("""{"standings":{"groups":[{"standings":{"entries":[$entries]}}]}}""")
            val section = SportsExtras.parse(summary, event, SportsCatalog.league(league)!!.sport).table.single()
            assertEquals(league, labels, section.columns)
            assertEquals(league, stats.values.toList(), section.rows.first().values)
            assertEquals(league, 10, section.rows.size)
            assertEquals(league, listOf("2", "4"), section.rows.filter { it.highlighted }.map { it.pos })
        }
        check("australian-football/afl", mapOf("points" to "76", "percentage" to "137.200"), listOf("Pts", "%"))
        check("hockey/nhl", mapOf("wins" to "30", "losses" to "6", "otLosses" to "3", "points" to "63"),
            listOf("W", "L", "OTL", "Pts"))
        check("football/college-football", mapOf("vs. Conf." to "9-0", "overall" to "12-2"), listOf("Conf", "Overall"))
        for (league in listOf("football/nfl", "basketball/nba", "basketball/wnba", "baseball/mlb")) {
            check(league, mapOf("wins" to "9", "losses" to "6", "winPercent" to ".600"), listOf("W", "L", "PCT"))
        }
    }

    @Test fun rugbySupportsEmbeddedStandingsAndCachedPreGameLadders() {
        val raw = javaClass.getResource("/sports/nrl-standings.json")!!.readText()
        val event = match("rugby-league/3", 289199, 289201)
        val ladder = Standings.parseEspn(SportsCatalog.league(event.leagueId)!!, raw)!!
        val section = cachedMatchTable(event, Sport.RUGBY_LEAGUE, ladder).single()
        assertEquals(listOf("P", "PD", "Pts"), section.columns)
        assertEquals(listOf("24", "+336", "42"), section.rows.first().values)
        assertEquals(listOf("Panthers", "Warriors"), section.rows.filter { it.highlighted }.map { it.team })
        val embedded = JSONObject().put("standings", JSONObject(raw))
        assertEquals(section, SportsExtras.parse(embedded, event, Sport.RUGBY).table.single())
        assertTrue(cachedMatchTable(event.copy(state = GameState.POST), Sport.RUGBY_LEAGUE, ladder).isEmpty())
        assertTrue(cachedMatchTable(event.copy(leagueId = "other"), Sport.RUGBY_LEAGUE, ladder).isEmpty())
        assertTrue(cachedMatchTable(event, Sport.CRICKET, ladder).isEmpty())
    }

    @Test fun aSharedConferenceDoesNotCombineDifferentDivisions() {
        fun group(name: String, vararg ids: Int) = StandingsGroup(name, null, ids.mapIndexed { i, id ->
            StandingsRow("$id", "Club $id", "", "", null, i + 1, emptyMap())
        })
        val groups = listOf(group("Conference", 1, 2, 3, 4), group("West", 1, 2), group("East", 3, 4))
        val event = match("basketball/nba", 2, 3)
        val sections = matchTableSections(event.sides, Sport.BASKETBALL, groups)
        assertEquals(listOf("West", "East"), sections.map { it.heading })
        assertEquals(listOf("Club 2", "Club 3"), sections.map { it.rows.single { row -> row.highlighted }.team })
    }
}
