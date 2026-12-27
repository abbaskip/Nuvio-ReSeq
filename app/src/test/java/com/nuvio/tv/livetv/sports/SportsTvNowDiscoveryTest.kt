package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.data.EpgDatabase
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import io.mockk.*
import org.junit.Assert.*
import org.junit.Test

class SportsTvNowDiscoveryTest {
    private val now = 1_794_312_000_000L
    private val hour = 3_600_000L
    private val db = mockk<EpgDatabase> {
        every { fingerprint() } returns "committed-guide"
        every { contentRevision() } returns "unchanged-during-import"
    }
    private val channel = LiveChannel("506", "playlist", "Test", "AU: Fox Sports 506 HD",
        null, null, null, "sports", "Sports", 1, "https://example.invalid")

    @Test fun ambiguousCompetitionWordsRequireSportEvidenceDuringGuideDiscovery() {
        val listings = listOf(
            "Fussball: FC Vaduz vs FC Zurich" to "Brack Super League",
            "Stevie Nicks: Wild at Heart" to "A concert documentary about rising from the ashes.",
            "Super League" to "Championship coverage",
            "Basketball: Super League" to "Betfred Super League coverage follows later",
            "Betfred Super League" to "Live match",
            "Super League: Wigan Warriors v Leeds Rhinos" to "Round six",
            "The Ashes Cricket" to "England v Australia",
            "Stevie Nicks: Wild at Heart" to "How she rose from the ashes of a former band",
            "Super League" to "Live rugby coverage",
            "Super League" to "Betfred presents the round",
            "Fußball: Vaduz vs Zürich" to "Brack Super League")
        val channels = listings.indices.associate { it.toString() to channel.copy(key = it.toString()) }
        every { db.visitSportsPrograms(any(), any(), any(), any(), any()) } answers {
            listings.forEachIndexed { i, (title, desc) ->
                lastArg<(String, EpgProgram) -> Unit>().invoke(i.toString(), EpgProgram(now, now + hour, title, desc))
            }
        }
        val events = SportsMatcher(db).tvNowEvents(SportsCatalog.all, emptyList(), channels, 0, now)
        fun sport(i: Int) = events.firstOrNull { event -> event.guideHits.any { it.first == i.toString() } }
            ?.let { SportsCatalog.league(it.leagueId)?.sport }
        assertEquals(Sport.FOOTBALL, sport(0))
        assertNull(sport(1))
        assertNotEquals(Sport.RUGBY_LEAGUE, sport(2))
        assertEquals(Sport.BASKETBALL, sport(3))
        assertEquals(Sport.RUGBY_LEAGUE, sport(4))
        assertEquals(Sport.RUGBY_LEAGUE, sport(5))
        assertEquals(Sport.CRICKET, sport(6))
        assertNull(sport(7))
        assertEquals(Sport.RUGBY_LEAGUE, sport(8))
        assertEquals(Sport.RUGBY_LEAGUE, sport(9))
        assertEquals(Sport.FOOTBALL, sport(10))
    }

    @Test fun bothSkyListingsJoinTheSameCricketAustraliaFixtureAfterGuideDiscovery() {
        val bbl = CricketAustralia.BBL_ID
        val start = now - hour
        val match = CricketAustralia.parse("""{"fixtures":[{"id":14,"gameTypeId":6,
            "competition":{"name":"KFC BBL|16"},"gameStatusId":"InPlay",
            "startDateTime":"${java.time.Instant.ofEpochMilli(start)}",
            "homeTeam":{"id":107,"name":"Sydney Thunder Men"},
            "awayTeam":{"id":108,"name":"Melbourne Renegades Men"}}]}""", now).single()
        val programmes = mapOf(
            "NZ: Sky Sport 1" to EpgProgram(start - 45 * 60_000L, now + hour, "Big Bash League: BBL: Thunder v Renegades"),
            "second" to EpgProgram(start, now + hour, "Big Bash League",
                "Sydney Thunder welcome Melbourne Renegades to ENGIE Stadium."),
            "ambiguous" to EpgProgram(start - 20 * 60_000L, now + hour, "Big Bash League",
                "Sydney Thunder, Melbourne Renegades, Sydney Sixers.")
        )
        val channels = programmes.keys.associateWith { channel.copy(key = it, name = it) }
        every { db.visitSportsPrograms(any(), any(), any(), any(), any()) } answers {
            programmes.forEach { (key, programme) -> lastArg<(String, EpgProgram) -> Unit>()(key, programme) }
        }
        val matcher = SportsMatcher(db)
        val rows = matcher.tvNowEvents(CricketAustralia.leagues, emptyList(), channels, 0, now)
        assertEquals(3, rows.size)
        assertTrue(rows.all { it.leagueId == bbl })
        val found = matcher.matchCurrent(SportsMatcher.Input(rows, channels.values.toList(), emptyMap(), 0,
            SportsSettings(), now, includeGuide = false), {}).matches
        val coverage = CurrentCricketBroadcasts(rows + match, now).resolve(found, SportsSettings())
        assertEquals(2, coverage.fixtureByAiring.size)
        assertEquals(setOf("NZ: Sky Sport 1", "second"), coverage.channels.getValue(match.id).map { it.channel.key }.toSet())
    }

    @Test fun aSnookerScoreboardInAnEpisodeDescriptionDoesNotMakeItSportsCoverage() {
        val programmes = listOf(
            "The Repair Shop" to "The team restores a treasured snooker scoreboard.",
            "Antiques Roadshow" to "A vintage snooker score board is valued.",
            "Snooker" to "The scoreboard tells the story.",
            "World Championship" to "Live snooker coverage from the Crucible."
        )
        val channels = programmes.indices.associate { "$it" to channel.copy(key = "$it") }
        every { db.visitSportsPrograms(any(), any(), any(), any(), any()) } answers {
            programmes.forEachIndexed { i, (title, desc) ->
                lastArg<(String, EpgProgram) -> Unit>()("$i", EpgProgram(now, now + hour, title, desc))
            }
        }
        val matcher = SportsMatcher(db)
        val expected = setOf("Snooker", "World Championship")
        val leagues = SportsCatalog.all.filter { it.sport == Sport.SNOOKER }
        assertEquals(expected, matcher.tvNowEvents(leagues, emptyList(), channels, 0, now).map { it.title }.toSet())
        assertEquals(expected, matcher.guideEvents(now, now + hour, leagues, emptyList(), channels, 0, now).map { it.title }.toSet())
    }

    @Test fun repeatedSchedulesRetainEveryAiringAndChannelWhileSharingProgrammeValues() {
        val channels = (0..10000).associate { i -> "$i" to channel.copy(key = "$i", name = "Fixture Cricket $i") }
        val first = EpgProgram(now, now + hour, "Australia vs England - Live Test Cricket", "Test cricket coverage")
        every { db.visitSportsPrograms(now, now + 2 * hour, Long.MIN_VALUE, any(), any()) } answers {
            val collect = lastArg<(String, EpgProgram) -> Unit>()
            for (key in channels.keys) {
                collect(key, first.copy())
                collect(key, first.copy(startMs = now + hour, stopMs = now + 2 * hour))
            }
            collect("0", first.copy()) // The existing channel/start duplicate rule remains intact.
        }
        val events = SportsMatcher(db, limits=SportsMatchLimits.UNCAPPED).guideEvents(now, now + 2 * hour, SportsCatalog.all,
            emptyList(), channels, 0, now)
        assertEquals(2, events.size)
        events.forEach { event ->
            // The released loop-channel rule deliberately excludes the channel named "247".
            assertEquals(channels.keys.filterNot { it == "247" }, event.guideHits.map { it.first })
            assertSame(event.guideHits.first().second, event.guideHits.last().second)
        }
    }

    @Test fun longReplaysAndUnconfirmedSessionsRemainCurrentTvEvenWithoutALiveFixture() {
        val programmes = listOf(
            EpgProgram(now - 8 * hour, now + hour, "Replay: Snooker: Ronnie O'Sullivan v Judd Trump"),
            EpgProgram(now - 8 * hour, now + hour, "Replay: Tennis: Australian Open"),
            EpgProgram(now - 8 * hour, now + hour, "PGA Tour Golf: Hero World Challenge"))
        val channels = programmes.indices.associate { "$it" to channel.copy(key = "$it") }
        every { db.visitSportsPrograms(now - 30 * hour, now + 1, now, any(), any()) } answers {
            programmes.forEachIndexed { i, programme -> lastArg<(String, EpgProgram) -> Unit>().invoke("$i", programme) }
        }
        val found = SportsMatcher(db).tvNowEvents(SportsCatalog.all, emptyList(), channels, 0, now)
        assertEquals(found.map { it.title }.toString(), 3, found.size)
        assertEquals(2, found.count { it.isReplay })
        assertTrue(found.all { it.source == EventSource.GUIDE })
        assertTrue(SportsEventListings.allEvents(found, now - hour, now + hour, now).isEmpty())
        verify(exactly = 0) { db.visitPrograms(any(), any(), any()) }
    }

    @Test fun currentSportsIncludeLongBowlsSessionsReplaysAndUnconfirmedCoverageWithoutFixtures() {
        val programmes = listOf(
            EpgProgram(now - 10 * hour, now + hour, "Live: Bowls Premier League: BPL 24 day 1"),
            EpgProgram(now - hour, now + hour, "NBA Replay: Lakers vs Celtics"),
            EpgProgram(now - hour, now + hour, "Premier League Highlights"),
            EpgProgram(now - hour, now + hour, "Formula 1: Singapore Grand Prix"),
            EpgProgram(now - hour, now + hour, "MasterChef"))
        val keys = listOf("506", "nba", "football", "f1", "cooking")
        val channels = keys.associateWith { channel.copy(key = it) }
        every { db.visitSportsPrograms(now - 30 * hour, now + 1, now, any(), any()) } answers {
            programmes.forEachIndexed { i, programme -> lastArg<(String, EpgProgram) -> Unit>().invoke(keys[i], programme) }
        }
        val found = SportsMatcher(db).tvNowEvents(SportsCatalog.all, emptyList(), channels, 0, now)
        assertEquals(found.map { it.title }.toString(), 4, SportsEventListings.tvNow(found, now).size)
        assertEquals("LIVE", found.single { it.title.contains("Bowls") }.liveLabel)
        assertEquals("REPLAY", found.single { it.title.contains("NBA") }.liveLabel)
        assertEquals("REPLAY", found.single { it.title.contains("Highlights") }.liveLabel)
        assertEquals("ON AIR", found.single { it.title.contains("Formula 1") }.liveLabel)
        assertTrue(SportsEventListings.allEvents(found, now - hour, now + hour, now).isEmpty())
        verify(exactly = 0) { db.visitPrograms(any(), any(), any()) }
        val matches = SportsMatcher(db).match(SportsMatcher.Input(found, channels.values.toList(), emptyMap(), 0,
            SportsSettings(), now, includeGuide = false)).matches
        assertEquals("506", matches[found.single { it.title.contains("Bowls") }.id]!!.single().channel.key)
    }

    @Test fun currentReadIgnoresAnEmptyWholeDayCacheAndHonorsGuideOffsetAndProgrammeChanges() {
        every { db.visitSportsPrograms(any(), any(), any(), any(), any()) } just Runs
        val matcher = SportsMatcher(db)
        assertTrue(matcher.guideEvents(now - 12 * hour, now + 12 * hour, SportsCatalog.all,
            emptyList(), mapOf("506" to channel), hour, now).isEmpty())
        var title = "Live: Bowls Premier League: BPL 24 day 1"
        var start = now - 11 * hour
        every { db.visitSportsPrograms(now - 31 * hour, now - hour + 1, now - hour, any(), any()) } answers {
            lastArg<(String, EpgProgram) -> Unit>().invoke("506", EpgProgram(start, now + hour, title))
        }
        fun read() = matcher.tvNowEvents(SportsCatalog.all, emptyList(), mapOf("506" to channel), hour, now).single()
        val bowls = read()
        assertEquals(now - 10 * hour, bowls.startMs)
        assertEquals(now + 2 * hour, bowls.endMs)
        title = "NBA Replay: Lakers vs Celtics"
        start = now - 2 * hour
        assertTrue(read().title.contains("NBA"))
        verify(exactly = 2) { db.visitSportsPrograms(now - 31 * hour, now - hour + 1, now - hour, any(), any()) }
    }
}
