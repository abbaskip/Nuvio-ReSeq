package com.nuvio.tv.livetv.sports

import org.junit.Assert.*
import org.junit.Test

class InternationalCricketTest {
    private val australia = InternationalCricket.teams.single { it.name == "Australia" }
    private val follows = SportsFollows(teams = listOf(FollowedTeam(australia.leagueId,
        australia.id, australia.name, australia.abbr, null, null)))
    private fun team(name: String, league: String = "cricket/19430") =
        TeamInfo(league, name.hashCode().toString(), name, name, "AUS", null, null, null, null)

    @Test fun `picker offers twelve unique countries without a network feed`() {
        assertEquals(12, InternationalCricket.teams.size)
        assertEquals(12, InternationalCricket.teams.map { it.id }.distinct().size)
        assertTrue(SportsCompetitions.hasTeams(australia.leagueId))
        assertEquals(1, SportsCatalog.browseOrdered(SportsSettings()).count { it.id == australia.leagueId })
    }

    @Test fun `one saved country matches all formats with different provider IDs`() {
        val restored = SportsFollows.fromJson(follows.toJson())
        listOf("Australia", "Australia Test", "Australia ODI", "Australia T20", "Australia (T20I)").forEach {
            assertTrue(it, restored.followsTeam(team(it)))
        }
        assertEquals(1, SportsRows.rowKeys(restored).size)
    }

    @Test fun `other countries sports and representative sides remain separate`() {
        listOf("England", "Australia Women", "Australia A", "Australia Under 19", "Australia Legends").forEach {
            assertFalse(it, follows.followsTeam(team(it)))
        }
        assertFalse(follows.followsTeam(team("Australia", "soccer/fifa.world")))
    }

    @Test fun `country follow loads test odi and t20 competitions`() {
        val related = SportsCatalog.relatedLeagues(australia.leagueId)
        assertTrue("cricket/19430" in related)
        assertTrue(related.any { it.contains("odi-internationals") })
        assertTrue(related.any { it.contains("t20-internationals") })
        assertFalse("cricket/8048" in related)
    }

    @Test fun `named fixtures with no provider IDs honor national and format-specific follows`() {
        val odi = "taxonomy/cricket.odi-one-day.odi-internationals"
        val t20 = "taxonomy/cricket.t20-internationals.t20-internationals"
        val country = follows.teams.single()
        val named = SportsEvent("odi", odi, 2000, true, GameState.PRE, "England v Australia Men’s ODI", null, null, null, null)
        assertTrue(country.playsIn(named))
        assertTrue(country.playsIn(named.copy(leagueId = t20, title = "Australia T20I vs. Netherlands")))
        assertFalse(country.playsIn(named.copy(title = "Australia A v England")))
        assertFalse(country.playsIn(named.copy(title = "England Women v Australia")))
        assertFalse(country.playsIn(named.copy(leagueId = "soccer/fifa.world")))
        val formatTeam = FollowedTeam(odi, "provider-1", "Australia ODI", "AUS", null, null)
        val side = Side(team("Australia ODI", odi).copy(id = "provider-1"), null, null, false, false)
        assertTrue(formatTeam.playsIn(named.copy(away = side)))
        assertFalse(formatTeam.playsIn(named.copy(leagueId = t20, away = side.copy(team = side.team.copy(leagueId = t20)))))
        val newLeague = League("tsdb/fixture-only", Sport.CRICKET, "Men’s ODI Internationals", "ODI", national = true)
        assertTrue(country.playsIn(named.copy(leagueId = newLeague.id), savedLeague = newLeague))
    }
    @Test fun `a busy main row includes the ODI shown in the cricket row`() {
        val odi = SportsEvent("odi", "cricket/19430", 2000, true, GameState.PRE,
            "Australia v England", null, null, Side(team("Australia ODI"), null, null, false, false), null)
        val others = (1..30).map { odi.copy(id = "other-$it", leagueId = "soccer/fifa.world", startMs = it.toLong()) }
        val events = others + odi
        for (sport in listOf(null, Sport.CRICKET)) {
            val page = SportsRows.build(events, follows, 0, sport) { true }
            assertTrue(odi in page.rows.single { it.kind == SportsRow.Kind.UPCOMING }.events)
        }
    }

    @Test fun `format fixtures share one My Sports country row`() {
        val events = listOf("Australia Test", "Australia ODI", "Australia T20").mapIndexed { i, name ->
            SportsEvent("match-$i", "cricket/19430", 1000L + i, true, GameState.PRE,
                name, null, null, Side(team(name), null, null, false, false), null)
        }
        val page = SportsRows.build(events, follows, 0) { isMine(it, follows) }
        assertEquals(3, page.heroes.size)
        val row = page.rows.single { it.kind == SportsRow.Kind.TEAM }
        assertEquals("Australia · Live", row.title)
        assertEquals(events, row.events)
    }
}
