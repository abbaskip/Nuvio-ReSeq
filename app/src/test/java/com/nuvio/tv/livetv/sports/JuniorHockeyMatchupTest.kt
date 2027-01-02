package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.data.EpgDatabase
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test

class JuniorHockeyMatchupTest {
    private val now = 1_798_767_000_000L
    private val league = requireNotNull(SportsCatalog.league("taxonomy/ice-hockey.international-ice-hockey.iihf-world-juniors"))
    private fun team(name: String, code: String) = TeamInfo(league.id, name, name, name, code, null, null, null, null)
    private val sweden = team("Sweden U20 Ice Hockey", "SUI")
    private val usa = team("USA U20 Ice Hockey", "UUI")
    private val fixture = SportsEvent("juniors", league.id, now, true, GameState.LIVE,
        "Sweden U20 Ice Hockey at USA U20 Ice Hockey", null, null,
        Side(sweden, null, null, false, false), Side(usa, null, null, false, true), source = EventSource.MAPPED)
    private fun channel(id: String, name: String) = LiveChannel(id, "playlist", "Test", name, null, null, null,
        "sports", "Canadian Sports", 1, "https://example.invalid/live/$id")

    @Test fun tsnGuideAndQuickChannelLookupFindTheSameJuniorFixture() {
        val programmes = mapOf(
            "one" to EpgProgram(now, now + 7_200_000, "IIHF World Junior Championship", "United States vs. Sweden"),
            "two" to EpgProgram(now, now + 7_200_000, "World Juniors: SWE v USA"),
            "other" to EpgProgram(now, now + 7_200_000, "World Juniors: SUI vs USA"),
            "age" to EpgProgram(now, now + 7_200_000, "U18 Hockey: USA vs Sweden"),
            "replay" to EpgProgram(now, now + 7_200_000, "Highlights: USA vs Sweden"),
            "late" to EpgProgram(now + 7_200_000, now + 9_000_000, "Sweden vs USA")
        )
        val db = mockk<EpgDatabase>()
        every { db.visitMatchPrograms(any(), any(), any(), any(), any(), any()) } answers {
            val words = arg<Collection<String>>(3)
            assertTrue(words.containsAll(listOf("united states", "usa", "sweden", "swe")))
            assertFalse("sui" in words)
            for ((key, p) in programmes) if (words.any { (p.title + " " + p.description).contains(it, true) })
                lastArg<(String, EpgProgram) -> Unit>()(key, p)
        }
        every { db.range(any(), any(), any(), any(), any()) } returns emptyMap()
        val matcher = SportsMatcher(db)
        val channels = programmes.keys.map { channel(it, "CA: TSN $it") } +
            listOf(channel("named", "CA: IIHF World Juniors - Sweden U20 @ U.S.A."),
                channel("wrong", "CA: USA vs Finland"), channel("prefix", "USA: Sweden vs Canada"))
        fun found(guide: Boolean) = matcher.match(SportsMatcher.Input(listOf(fixture), channels, emptyMap(),
            0, SportsSettings(), now, includeGuide = guide)).matches[fixture.id].orEmpty()
            .filter { it.sure }.map { it.channel.key }.toSet()
        assertEquals(setOf("named"), found(false))
        assertEquals(setOf("named", "one", "two"), found(true))
        val visible = matcher.visibleFixturePrograms(listOf(fixture), programmes.mapValues { listOf(it.value) }, 0, now) {}
        assertTrue(visible.map { it.first }.containsAll(listOf("one", "two")))
        val guide = fixture.copy(source = EventSource.GUIDE, title = "World Juniors", subtitle = "SWE vs USA", home = null, away = null)
        assertTrue(SportsEventIdentity.guideCoversFixture(guide, fixture, league))
        assertFalse(SportsEventIdentity.guideCoversFixture(guide.copy(subtitle = "SUI vs USA"), fixture, league))
    }

    @Test fun providerNamesAndCommonBroadcastSpellingsWorkInEitherOrder() {
        val mapped = League("mapped", Sport.HOCKEY, "Junior Ice Hockey World Championships", "JUNIOR ICE")
        val game = requireNotNull(JuniorHockeyMatchup.from(mapped, sweden, usa))
        for (title in listOf(fixture.title, "USA vs Sweden", "United States v Sweden", "USA U20 vs Sweden U20",
            "World Junior Hockey: Sweden at United States of America", "Team USA vs. Team Sweden",
            "SWE-USA", "U.S. vs Sweden", "U.S.A. vs SWE", "Sweden U-20s v US Juniors", "U20: SWE – USA",
            "World Juniors: Sweden and the United States"))
            assertEquals(title, 100, game.score(title, null))
        for (title in listOf("Sweden vs Finland", "Switzerland vs USA", "SUI vs UUI", "World Junior Hockey",
            "Sweden vs Canada, USA vs Finland", "USA vs Sweden U18", "Women's Hockey: SWE vs USA",
            "Soccer: USA vs Sweden", "USA and Sweden prepare for the finals", "USABLE vs SWE"))
            assertEquals(title, 0, game.score(title, null))
        assertEquals(0, game.score("U18 World Championship", "USA vs Sweden"))
        assertEquals(0, game.score("World Juniors", "Sweden vs Finland. USA beat Canada."))
    }

    @Test fun otherCountriesAndAgeGroupsStayScopedToJuniorHockey() {
        val hockey = League("international", Sport.HOCKEY, "International Hockey", "INT")
        val a = team("Canada Under-18 Ice Hockey", "CUI")
        val b = team("Czech Republic U18", "CRU")
        val game = requireNotNull(JuniorHockeyMatchup.from(hockey, a, b))
        assertEquals(100, game.score("CAN vs CZE", null))
        assertEquals(82, game.score("U-18 Ice Hockey", "Czechia vs Canada"))
        assertEquals(0, game.score("World Juniors: Canada vs Czechia", null))
        assertEquals(0, game.score("CAN U20 vs CZE U20", null))
        assertNull(JuniorHockeyMatchup.from(hockey.copy(sport = Sport.FOOTBALL), a, b))
        assertNull(JuniorHockeyMatchup.from(hockey, team("Canada", "CAN"), team("Czechia", "CZE")))
        assertNull(JuniorHockeyMatchup.from(league, team("Ottawa Senators", "OTT"), team("Toronto Maple Leafs", "TOR")))
    }
}
