package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class CricketGuideRowsTest {
    private val hour = 3_600_000L
    private val date = LocalDate.of(2026, 12, 1)
    private fun at(day: LocalDate, h: Int) = day.atTime(h, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val start = at(date, 9)
    private val now = start + 2 * hour
    private val league = "cricket/19430"
    private fun side(name: String, abbr: String, home: Boolean) = Side(
        TeamInfo(league, abbr, name, name, abbr, null, null, null, null), "150/1", null, false, home)
    private val fixture = SportsEvent("nz-ind", league, at(date.minusDays(4), 9), true, GameState.OFF,
        "New Zealand v India", "2nd Test", "Rain Delay", side("India", "IND", false), side("New Zealand", "NZL", true),
        endMs = start + 8 * hour)
    private fun listing(key: String, title: String, description: String = "", minutesEarly: Int = 0): SportsEvent {
        val p = EpgProgram(start - minutesEarly * 60_000L, start + 6 * hour, title, description)
        return SportsEvent(key, league, p.startMs, true, GameState.LIVE, title, description, null, null, null,
            source = EventSource.GUIDE, guideHits = listOf(key to p), endMs = p.stopMs)
    }
    private val tnt = listing("TNT", "Live Test Cricket", minutesEarly = 15)
    private val ss = listing("SS", "Int CRI '26: NZL v IND 2nd Test D5",
        "'Test Series - New Zealand vs India 2nd Test Day 5'. LIVE From Hagley Oval - Christchurch, New Zealand.", 10)
    private val willow = listing("Willow", "Test Cricket : New Zealand vs. India", "2nd Test, Day 5.")
    private val generic = listing("fourth", "Test Cricket", "2nd Test, Day 5.")
    private fun channel(air: SportsEvent) = ChannelMatch(
        LiveChannel(air.id, "p", "Fixture", air.id, null, null, null, "sport", "Sports", 1, "https://example.invalid/live"),
        100, "Guide", air.guideHits.single().second, null, false)
    private val follows = SportsFollows(pins = listOf(league))
    private fun page(events: List<SportsEvent>, matches: Map<String,List<ChannelMatch>>, chip: String,
        settings: SportsSettings = SportsSettings(), open: String? = null) =
        SportsPageLists.build(SportsPageRequest(0, chip, open),
            SportsPageFilters(settings, follows, setOf(league), listOf(Sport.CRICKET)), SportsDisplayFeed(events, events, now),
            matches, at(date, 0), at(date.plusDays(1), 0), true, true, null)

    @Test fun fourDayFiveBroadcastsAppearOnOneRainDelayedFixtureWithoutOpeningAnyShow() {
        val magazine = listing("mag", "Test Cricket Preview", "New Zealand vs India")
        val replay = listing("repeat", "Test Cricket Highlights: New Zealand vs India")
        val rows = listOf(tnt, ss, willow, generic, magazine, replay)
        val matches = rows.associate { it.id to listOf(channel(it)) } +
            (fixture.id to listOf(channel(tnt).copy(score = 200)))
        for (chip in listOf(CHIP_MINE, CHIP_SPORT + Sport.CRICKET.name)) {
            val page = page(listOf(fixture) + rows, matches, chip)
            val teams = requireNotNull(page.teams)
            assertEquals(listOf(fixture), teams.rows.single { it.key == "up" }.events)
            assertEquals(listOf(fixture), teams.rows.single { it.kind == SportsRow.Kind.LEAGUE && !it.key.endsWith("|shows") }.events)
            assertEquals(setOf(magazine, replay), teams.rows.single { it.key == "onair" }.events.toSet())
            assertEquals(setOf(magazine, replay), teams.rows.single { it.key.endsWith("|shows") }.events.toSet())
            val channels = page.matches.getValue(fixture.id)
            assertEquals(setOf("TNT", "SS", "Willow", "fourth"), channels.map { it.channel.key }.toSet())
            assertEquals(200, channels.first { it.channel.key == "TNT" }.score)
            assertEquals("Rain Delay", teams.rows.single { it.key == "up" }.events.single().status)
        }
        val tvNow = page(listOf(fixture) + rows, matches, CHIP_TV_NOW, open = generic.id)
        assertEquals(rows.map { it.id }.toSet(), tvNow.shown.map { it.id }.toSet())
        assertEquals(generic.id, tvNow.opened?.id)
        assertEquals(fixture.title, tvNow.opened?.title)
    }

    @Test fun mappedCricketEventKeepsConfirmedSessionChannels() {
        val scheduled = channel(tnt).copy(mapped = true, program = null, score = 95)
        val matches = mapOf(fixture.id to listOf(scheduled), ss.id to listOf(channel(ss)))
        val coverage = CurrentCricketBroadcasts(listOf(fixture, ss), now).resolve(matches, SportsSettings())
        assertEquals(setOf(scheduled, channel(ss)), coverage.channels.getValue(fixture.id).toSet())
    }

    @Test fun oneMatchedChannelCannotClaimAnotherGamesBroadcastOnTheSameGuideCard() {
        val other = listing("other", "Test Cricket", "Live: England v Australia, 2nd Test, Day 5")
        val grouped = tnt.copy(guideHits = tnt.guideHits + other.guideHits)
        val raw = mapOf(grouped.id to listOf(channel(tnt), channel(other)), fixture.id to listOf(channel(tnt)))
        val coverage = CurrentCricketBroadcasts(listOf(fixture, grouped), now).resolve(raw, SportsSettings())
        assertTrue(coverage.fixtureByAiring.isEmpty())
        assertSame(raw, coverage.channels)
    }

    @Test fun anonymousOrContradictoryCoverageIsNotClaimedByGuessing() {
        val other = fixture.copy(id = "other", title = "England v Australia",
            home = side("England", "ENG", true), away = side("Australia", "AUS", false))
        val wrongDay = listing("wrong-day", "Test Cricket", "2nd Test, Day 3.")
        val wrongNumber = listing("wrong-test", "New Zealand vs India 1st Test", "Day 5")
        val differentTeams = listing("other-coverage", "Test Cricket", "England vs Australia, 2nd Test, Day 5.")
        fun linked(official: List<SportsEvent>, airs: List<SportsEvent>, settings: SportsSettings = SportsSettings()) =
            CurrentCricketBroadcasts(official + airs, now).resolve(airs.associate { it.id to listOf(channel(it)) }, settings).fixtureByAiring
        assertTrue(linked(listOf(fixture), listOf(generic)).isEmpty())
        assertEquals(setOf(ss.id), linked(listOf(fixture), listOf(ss, wrongDay, wrongNumber, differentTeams)).keys)
        assertEquals(setOf(ss.id), linked(listOf(fixture, other), listOf(ss, generic)).keys)
        assertTrue(linked(listOf(fixture), listOf(ss), SportsSettings(blocked = setOf("nz-ind|SS"))).isEmpty())
    }

    @Test fun thunderRenegadesAiringsUseTheLiveFixtureEvenWhenAnotherFeedHasEnded() {
        val bbl = CricketAustralia.BBL_ID
        val game = SportsEvent("ca:14", bbl, start, true, GameState.LIVE, "Sydney Thunder v Melbourne Renegades",
            "KFC BBL|16", "In Play", side("Melbourne Renegades", "REN", false), side("Sydney Thunder", "THU", true),
            source = EventSource.CRICKET_AUSTRALIA)
        val sky = listing("NZ: Sky Sport 1", "Big Bash League: BBL: Thunder v Renegades", minutesEarly = 45).copy(leagueId = bbl)
        val other = listing("other", "Big Bash League", "Sydney Thunder host the Melbourne Renegades at ENGIE Stadium.").copy(leagueId = bbl)
        val ended = sky.guideHits.single().second.copy(stopMs = now)
        val grouped = sky.copy(guideHits = sky.guideHits + ("ended" to ended))
        val matches = mapOf(sky.id to listOf(channel(sky), channel(sky).copy(
            channel = channel(sky).channel.copy(key = "ended"), program = ended)), other.id to listOf(channel(other)))
        fun coverage(vararg rows: SportsEvent) = CurrentCricketBroadcasts(listOf(game) + rows, now).resolve(matches, SportsSettings())
        assertEquals(game, coverage(sky).fixtureByAiring[sky.id])
        assertEquals(game, coverage(other).fixtureByAiring[other.id])
        val combined = coverage(grouped, other)
        assertEquals(setOf(sky.id, other.id), combined.fixtureByAiring.keys)
        assertEquals(setOf(sky.id, other.id), combined.channels.getValue(game.id).map { it.channel.key }.toSet())
    }

    @Test fun bigBashGuideVariantsShareTheLiveFixtureAndKeepEveryChannel() {
        val bbl = "taxonomy/cricket.franchise-t20-leagues.bbl"
        fun bashSide(name: String, home: Boolean) = side(name, name.substringAfter(' '), home).let {
            it.copy(team = it.team.copy(leagueId = bbl))
        }
        val stars = bashSide("Melbourne Stars", true)
        val strikers = bashSide("Adelaide Strikers", false)
        val game = SportsEvent("stars-strikers", bbl, start, true, GameState.LIVE, "Melbourne Stars v Adelaide Strikers",
            "Melbourne Cricket Ground", null, strikers, stars)
        val next = game.copy(id = "next-day", startMs = start + 24 * hour, state = GameState.PRE)
        val description = "LIVE coverage from the Big Bash League match between Melbourne Stars and Adelaide Strikers at MCG, Melbourne."
        fun air(key: String, title: String, synopsis: String = "", early: Int = 10) =
            listing(key, title, synopsis, early).copy(leagueId = bbl)
        val sky = air("sky", "Big Bash League", description)
        val skyUhd = air("sky-uhd", "Big Bash League : BBL: Stars v Strikers Live", description)
        val willow = air("willow", "Live: Big Bash League Cricket", "From Melbourne Cricket Ground in Melbourne, Victoria, Australia.", 0)
        val fox = air("fox", "BBL : Melbourne Stars v Adelaide Strikers Live",
            "The 2026-27 BBL season starts here for the Melbourne Stars against the Adelaide Strikers.", 0)
        val premier = air("sky-sports-plus", "Big Bash : Melbourne Stars v Adelaide Strikers Live")
        val replay = air("bbl-replay", "Big Bash League: Stars v Strikers Replay")
        val preview = air("bbl-preview", "Big Bash League Preview", description)
        val otherGame = air("other-game", "Big Bash League", "Live coverage between Sydney Thunder and Sydney Sixers.")
        val coverage = listOf(sky, skyUhd, willow, fox, premier)
        val shows = listOf(replay, preview, otherGame)
        val events = listOf(game, next) + coverage + shows
        val beforeChannelMatching = CurrentCricketBroadcasts(events, now).resolve(emptyMap(), SportsSettings())
        assertEquals(coverage.map { it.id }.toSet(), beforeChannelMatching.fixtureByAiring.keys)
        val feed = SportsDisplayFeed(events, events, now)
        val matches = (coverage + shows).associate { it.id to listOf(channel(it)) } +
            (game.id to listOf(channel(willow)))
        val filters = SportsPageFilters(SportsSettings(), SportsFollows(pins = listOf(bbl)), setOf(bbl), listOf(Sport.CRICKET))
        for (chip in listOf(CHIP_MINE, CHIP_SPORT + Sport.CRICKET.name)) {
            val page = SportsPageLists.build(SportsPageRequest(0, chip, game.id), filters, feed, matches,
                at(date, 0), at(date.plusDays(1), 0), true, true, null)
            val teams = requireNotNull(page.teams)
            assertEquals(game, page.opened)
            assertEquals(listOf(game, next), teams.rows.single { it.key == "up" }.events)
            assertEquals(shows.map { it.id }.toSet(), teams.rows.single { it.key.endsWith("|shows") }.events.map { it.id }.toSet())
            assertEquals(coverage.map { it.id }.toSet(), page.matches.getValue(game.id).map { it.channel.key }.toSet())
        }
        val noEvidence = CurrentCricketBroadcasts(listOf(game, willow), now).resolve(emptyMap(), SportsSettings())
        assertTrue(noEvidence.fixtureByAiring.isEmpty())
        val overlapping = next.copy(startMs = start + 30 * 60_000L,
            home = bashSide("Sydney Thunder", true), away = bashSide("Sydney Sixers", false))
        val atKickoff = CurrentCricketBroadcasts(listOf(game, overlapping, sky, willow), start).resolve(emptyMap(), SportsSettings())
        assertEquals(setOf(sky.id), atKickoff.fixtureByAiring.keys)
    }
}
