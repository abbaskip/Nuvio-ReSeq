package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.tv.livetv.model.EpgProgram
import io.mockk.mockk
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SportsProviderMappingsTest {
    @get:Rule val temp = TemporaryFolder()
    private val at = 1796357641L
    private val baseBody = """{"schema":2,"at":$at,"hosts":{"f":"free.austreams.online","a":"ausmate.online"},"teams":{},"leagues":{"local":{"n":"Local","s":"Local","sp":"CRICKET"}},"events":[
        {"i":"first","l":"local","lo":"NSW","s":$at,"n":"First game","c":[["f",7,98,1,$at,${at + 7200},"Events"]]},
        {"i":"next","l":"local","s":${at + 7200},"v":0,"n":"Second game","c":[["f",7,98,1,${at + 7200},${at + 14400},"Events"]]}
    ]}"""
    @Test fun mappedALeagueCardsKeepClubColoursAndBadgesWithoutChangingFixtureIdentity() {
        val badge = "https://a.espncdn.com/i/teamlogos/soccer/500/5321.png"
        val body = """{"schema":2,"at":$at,"hosts":{"f":"free.austreams.online"},
            "teams":{"soccer/aus.1:5321":["Adelaide Utd","Adelaide United FC","ADL",0,15352124,16777215,"$badge"],
                     "soccer/aus.1:5325":["CC Mariners","Central Coast Mariners","CCM",0,16121349,0,0]},
            "leagues":{"soccer/aus.1":{"n":"A-League Men","sp":"FOOTBALL","k":"T"}},
            "events":[{"i":"match","l":"soccer/aus.1","n":"Adelaide v Mariners","s":$at,
                "H":{"k":"soccer/aus.1:5321","s":"3"},"A":{"k":"soccer/aus.1:5325","s":"0"},
                "c":[["f",7,98,1,$at,${at + 7200},"Events"]]}]}"""
        fun fixture(raw: String) = parseMappingBase(Json.parseToJsonElement(raw).jsonObject)
            .merge(emptyList()).single()
        val game = fixture(body)
        val home = requireNotNull(game.home)
        val away = requireNotNull(game.away)
        assertEquals("5321", home.team.id)
        assertEquals("3", home.score)
        assertEquals(0xFFEA413CL, home.team.color)
        assertEquals(0xFFFFFFFFL, home.team.altColor)
        assertEquals(badge, home.team.logo)
        assertEquals(0xFFF5FE05L, away.team.color)
        assertEquals(0xFF000000L, away.team.altColor)
        assertNull(away.team.logo)
        val missing = fixture(body.replace("15352124,16777215", "-1,16777216")
            .replace(badge, "http://invalid.example/badge")).home!!.team
        assertNull(missing.color)
        assertNull(missing.altColor)
        assertNull(missing.logo)
    }

    private fun gzip(text: String) = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(text.toByteArray()) }
    }.toByteArray()
    private val channel = LiveChannel("source|event", "source", "Mine", "Event channel", null, null, null,
        "events", "Events", 1, "https://free.austreams.online/live/me/test/7.ts", mapOf("User-Agent" to "my playlist"))

    private fun success(body: String, tag: String) = MockResponse().addHeader("ETag", tag).setBody(Buffer().write(gzip(body)))
    private fun catalogue(version: Long, state: Int) = baseBody.replaceFirst(at.toString(), version.toString())
        .replaceFirst("\"i\":\"first\"", "\"i\":\"first\",\"t\":$state")
    private fun index(version: Long) = success("""{"at":$version,"base":$version,"dn":[],"ev":{}}""", "index-$version")

    @Test fun updatedCatalogueIsFetchedOnTheLiveTickAndSurvivesRestart() = runBlocking {
        var now = at * 1000
        MockWebServer().use { server ->
            val dir = temp.newFolder()
            val feed = SportsMappingFeed(dir, server.url("/sports/")) { now }
            server.enqueue(success(catalogue(at, 1), "initial"))
            server.enqueue(index(at))
            val initial = requireNotNull(feed.base())
            feed.availability()
            now += 30_000
            assertSame(initial, feed.base())
            assertEquals(GameState.LIVE, initial.records.getValue("first").event.state)
            assertEquals(2, server.requestCount)
            now += 30_000
            server.enqueue(index(at + 60))
            server.enqueue(success(catalogue(at + 60, 2), "final"))
            val updated = requireNotNull(feed.base())
            assertEquals(GameState.POST, updated.records.getValue("first").event.state)
            assertEquals(updated.at, feed.availability()?.base)
            val restarted = SportsMappingFeed(dir, server.url("/sports/")) { now }
            assertEquals(updated.at, restarted.base()?.at)
            assertEquals(4, server.requestCount)
            repeat(2) { server.takeRequest() }
            assertEquals("index-$at", server.takeRequest().getHeader("If-None-Match"))
            assertEquals("initial", server.takeRequest().getHeader("If-None-Match"))
        }
    }

    @Test fun laggingCatalogueCannotReplaceNewerDataOrBypassBackoff() = runBlocking {
        var now = at * 1000
        MockWebServer().use { server ->
            val feed = SportsMappingFeed(temp.newFolder(), server.url("/sports/")) { now }
            server.enqueue(success(catalogue(at, 1), "initial"))
            val initial = requireNotNull(feed.base())
            now += MAPPING_MINUTE
            server.enqueue(index(at + 60))
            server.enqueue(MockResponse().setResponseCode(304))
            assertSame(initial, feed.base())
            now += 30_000
            assertSame(initial, feed.base())
            assertEquals(3, server.requestCount)
            now += 30_000
            server.enqueue(MockResponse().setResponseCode(304))
            server.enqueue(success(catalogue(at - 60, 2), "older"))
            assertSame(initial, feed.base())
            now += MAPPING_MINUTE
            server.enqueue(index(at + 180))
            assertSame(initial, feed.base())
            assertEquals(6, server.requestCount)
            now += MAPPING_MINUTE
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(success(catalogue(at + 180, 2), "final"))
            assertEquals(GameState.POST, feed.base()?.records?.get("first")?.event?.state)
            assertEquals(8, server.requestCount)
        }
    }

    @Test fun bigBashKeepsOneDayPerMatchWithoutRemovingRealMultiDayCricket() {
        val start = 1797927300L // 22 December 2026, 7:15 pm in Sydney
        fun record(match: String, day: Int, offset: Int, league: String = "8044", state: Int = 0): String {
            val time = start + offset * 86400L
            return """{"i":"espn:cricket/$league:$match~d$day","l":"cricket/$league","s":$time,"m":${time + 30600},
                "n":"Match $match","t":$state,"u":"Day $day of 2 · Match $match · SCG","H":{"k":"home","s":"133/5"},
                "c":[["f",7,98,1,$time,${time + 14400},"Events"]]}"""
        }
        val body = """{"schema":2,"at":$start,"hosts":{"f":"free.austreams.online"},"teams":{"home":["Sydney Sixers"]},
            "leagues":{"cricket/8044":{"n":"Big Bash League","s":"BBL","sp":"CRICKET","m":240},
            "cricket/19430":{"n":"Test Matches","s":"TESTS","sp":"CRICKET"}},
            "events":[${record("1545506", 2, 1)},${record("1545506", 1, 0, state = 1)},
                ${record("1545507", 1, 1)},${record("1545507", 2, 2)},${record("1545504", 2, -1)},
                ${record("10", 2, 1, "19430")}]}"""
        val base = parseMappingBase(Json.parseToJsonElement(body).jsonObject)
        assertEquals(setOf("espn:cricket/8044:1545506~d1", "espn:cricket/8044:1545507~d1",
            "espn:cricket/19430:10~d2"), base.records.keys)
        val live = base.records.getValue("espn:cricket/8044:1545506~d1")
        assertEquals("133/5", live.event.home?.score)
        assertEquals("Match 1545506 · SCG", live.event.subtitle)
        assertEquals((start + 14400) * 1000, live.event.endMs)
        assertEquals(7L, live.links.single().stream.id)
        assertTrue(base.records.getValue("espn:cricket/19430:10~d2").event.subtitle!!.startsWith("Day 2"))
    }

    @Test fun bigBashUsesOnlyTheCricketAustraliaFixtureAndResolvesItsMappedChannels() {
        val start = 1798013700L // Adelaide Strikers v Sydney Thunder, 23 December 2026
        val now = (start + 900) * 1000
        val official = """{"fixtures":[{"id":40729,"name":"Match 10","gameTypeId":6,
            "competition":{"id":4691,"name":"KFC BBL|16"},"venue":{"name":"Adelaide Oval"},
            "startDateTime":"2026-12-23T08:15:00Z","endDateTime":"2026-12-23T12:45:00Z",
            "homeTeam":{"id":104,"name":"Adelaide Strikers Men","shortName":"STR"},
            "awayTeam":{"id":107,"name":"Sydney Thunder Men","shortName":"THU"},
            "isLive":true,"innings":[{"inningNumber":1,"battingTeamId":104,"runsScored":42,"numberOfWicketsFallen":1}]}]}"""
        val ca = CricketAustralia.parse(official, now).single()
        assertEquals("ca:40729", ca.id)
        assertEquals(4691, ca.caCompetitionId)
        assertEquals("Adelaide Strikers v Sydney Thunder", ca.title)
        assertEquals("42/1", ca.home?.score)
        assertEquals(GameState.LIVE, ca.state)

        fun row(id: String, time: Long, opponent: String = "thunder") =
            """{"i":"$id","l":"cricket/8044","s":$time,"n":"Mapped fixture","lo":"SA",
                "A":{"k":"strikers","s":"99/9"},"H":{"k":"$opponent"},
                "c":[["f",7,98,1,$time,${time + 14400},"Events"]]}"""
        val mappedId = "espn:cricket/8044:1545507~d1"
        val body = """{"schema":2,"at":${now / 1000},"hosts":{"f":"free.austreams.online"},
            "teams":{"strikers":["Adelaide Strikers"],"thunder":["Sydney Thunder"],"sixers":["Sydney Sixers"]},
            "leagues":{"cricket/8044":{"n":"Big Bash League","s":"BBL","sp":"CRICKET","k":"T","m":240}},
            "events":[${row(mappedId, start)},${row("different-id", start + 86400)},
                ${row("espn:cricket/8044:1545506~d2", start)},${row("other", start + 7200, "sixers")}]}"""
        val base = parseMappingBase(Json.parseToJsonElement(body).jsonObject)
        assertTrue(base.merge(emptyList()).isEmpty())
        val stale = ca.copy(id = "tsdb:4461:old", source = EventSource.THESPORTSDB, leagueId = "tsdb/4461")
        assertNull(SportsPageSnapshot.display(stale, now, now))
        val guide = stale.copy(id = "guide:airing", source = EventSource.GUIDE)
        val fixtures = CricketAustralia.merge(listOf(stale, guide), listOf(ca))
        assertEquals(listOf(guide, ca), base.merge(fixtures))
        assertSame(ca, base.merge(listOf(ca)).single())
        val record = requireNotNull(base.record(ca))
        assertEquals(mappedId, record.event.id)
        assertNull(base.record(ca.copy(startMs = ca.startMs + 4 * 3600_000)))
        assertNull(base.record(ca.copy(away = ca.home)))
        val inventory = MappingInventory(mapOf(MappingStream(FREE_HOST, 7) to listOf(channel)), emptyMap(), emptyMap(), SportsSettings())
        val up = MappingAvailability(now, base.at, emptySet())
        assertSame(channel, record.resolve(ca, inventory, base, up, now).single().channel)
        assertTrue(record.resolve(ca, inventory, base, up.copy(down = setOf(7)), now).isEmpty())
    }

    @Test fun sharingThePreviewChannelDoesNotMakeTomorrowsFixturePlayNow() {
        val live = parseMappingBase(Json.parseToJsonElement(catalogue(at, 1)).jsonObject).records.getValue("first").event
        val now = live.startMs + 60_000
        val tomorrow = live.copy(id = "tomorrow", state = GameState.PRE, startMs = live.startMs + 86_400_000)
        val channels = listOf(ChannelMatch(channel, 98, "Scheduled channel", null, null, false))
        val matches = mapOf(live.id to channels, tomorrow.id to channels)
        assertTrue(live.isPlayingOn(channel.key, matches, now))
        assertFalse(live.isPlayingOn("another channel", matches, now))
        assertFalse(tomorrow.isPlayingOn(channel.key, matches, now))
        assertFalse(live.copy(state = GameState.POST).isPlayingOn(channel.key, matches, now))
    }

    @Test fun staleProviderScoreLosesLiveBadgeButKeepsTheFixtureAndLinks() {
        val base = parseMappingBase(Json.parseToJsonElement(catalogue(at, 1)).jsonObject)
        val record = base.records.getValue("first")
        val event = record.event
        assertEquals(at * 1000, event.updatedAt)
        val expiry = at * 1000 + SportsPageSnapshot.SCORE_AGE
        assertSame(event, SportsEventListings.currentStatus(event, expiry))
        val pending = SportsEventListings.currentStatus(event, expiry + 1)
        assertTrue(pending.awaitingUpdate)
        assertEquals(GameState.PRE, pending.state)
        assertSame(record, base.record(pending))
        assertTrue(record.links.isNotEmpty())
        val final = event.copy(state = GameState.POST)
        assertSame(final, SportsEventListings.currentStatus(final, expiry + 1))
    }

    @Test fun metadataRequestsAreConditionalAndIsolated() = runBlocking {
        var now = at * 1000
        MockWebServer().use { server ->
            val feed = SportsMappingFeed(temp.newFolder(), server.url("/sports/")) { now }
            server.enqueue(success(baseBody, "base-tag"))
            server.enqueue(success("""{"at":$at,"base":$at,"dn":[7],"ev":{}}""", "live-tag"))
            assertNotNull(feed.base())
            assertNotNull(feed.availability())
            feed.base()
            feed.availability()
            assertEquals(2, server.requestCount)
            now += 11 * 60_000
            server.enqueue(MockResponse().setResponseCode(304))
            server.enqueue(MockResponse().setResponseCode(304))
            assertNotNull(feed.base())
            assertNotNull(feed.availability())
            for (i in 0..3) {
                val request = server.takeRequest()
                assertEquals(if (i % 2 == 0) "/sports/base.bin" else "/sports/live.bin", request.path)
                assertEquals(listOf("okhttp/5.3.2"), request.headers.values("User-Agent"))
                assertEquals(when(i) { 2 -> "base-tag"; 3 -> "live-tag"; else -> null }, request.getHeader("If-None-Match"))
                assertTrue(request.headers.names().all { it.lowercase() in setOf("user-agent","accept-encoding","if-none-match","host","connection") })
            }
            server.enqueue(MockResponse().setBody("ok"))
            com.nuvio.tv.livetv.player.LiveHttp.consume(server.url("/subscriber").toString(), channel.headers +
                ("Authorization" to "Bearer fixture")) { check(it.isSuccessful) }
            val subscriber = server.takeRequest()
            assertEquals(listOf("my playlist"), subscriber.headers.values("User-Agent"))
            assertEquals("Bearer fixture", subscriber.getHeader("Authorization"))
        }
    }

    @Test fun onlyConfiguredProviderAndAccountCanSupplyTheChannel() {
        val foreign = PlaylistSource("source", "Ausmate", "https://example.org/get.php?password=Austreams")
        assertNull(MappingSource.from(foreign))
        assertNull(MappingSource.from(foreign.copy(url="https://ausmate.online.example.org/list")))
        val source = foreign.copy(url = "https://FREE.AUSTREAMS.ONLINE/get.php?username=me&password=test")
        assertNull(MappingSource.from(source.copy(enabled=false)))
        val account = requireNotNull(MappingSource.from(source))
        assertEquals(MappingStream(FREE_HOST, 7), MappingInventory.stream(account, channel))
        assertNull(MappingInventory.stream(account.copy(host="ausmate.online"), channel))
        assertNull(MappingInventory.stream(account.copy(user="other"), channel))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun refreshOnlySubscribesWithAnEligiblePlaylistAndCancelsOnLastRemoval() = runTest {
        val unrelated = PlaylistSource("other", "Ausmate", "https://example.org/list?name=austreams")
        val free = PlaylistSource("free", "Free", "https://free.austreams.online/list")
        val primary = PlaylistSource("primary", "Primary", "", xtreamServer = "https://ausmate.online",
            xtreamUsername = "fixture", xtreamPassword = "fixture")
        val sources = MutableStateFlow(emptyList<PlaylistSource>())
        val eligible = sources.map { it.any { source -> MappingSource.from(source) != null } }.distinctUntilChanged()
        val viewing = MutableStateFlow(true)
        val ticks = MutableStateFlow(0L)
        var started = 0
        var cancelled = 0
        var clears = 0
        backgroundScope.launch {
            collectMappingUpdates(eligible, viewing, ticks, clear = { clears++ }) {
                started++
                try { awaitCancellation() } finally { cancelled++ }
            }
        }
        runCurrent()
        sources.value = listOf(unrelated, free.copy(enabled = false), primary.copy(importLive = false, importVod = true))
        ticks.value++
        runCurrent()
        assertEquals(0, ticks.subscriptionCount.value)
        assertEquals(0, started)
        sources.value = listOf(free)
        runCurrent()
        sources.value = listOf(free, primary)
        runCurrent()
        sources.value = listOf(primary)
        runCurrent()
        assertEquals(1, started)
        assertEquals(0, cancelled)
        sources.value = listOf(unrelated)
        runCurrent()
        assertEquals(1, cancelled)
        assertEquals(2, clears)
        ticks.value++
        runCurrent()
        assertEquals(0, ticks.subscriptionCount.value)
        assertEquals(1, started)
        sources.value = listOf(primary)
        runCurrent()
        assertEquals(2, started)
    }

    @Test fun savedLocalFiltersFallBackEvenIfTheLastPageHadLocalSports() {
        for (follows in listOf(SportsFollows(), SportsFollows(leagues = setOf("basketball/nba")))) {
            val fallback = if (follows.isEmpty) CHIP_ALL else CHIP_MINE
            val filters = SportsPageFilters(SportsSettings(), follows, emptySet(), emptyList(), listOf(Sport.CRICKET))
            for (saved in listOf(CHIP_LOCALS, CHIP_LOCAL_SPORT + Sport.CRICKET.name)) {
                assertEquals(fallback, null.displayChip(saved, follows))
                assertFalse(filters.showLocals(saved))
                assertEquals(fallback, filters.chip(saved))
                val eligible = filters.copy(localSports = emptyList(), hasMappingSource = true)
                assertTrue(eligible.showLocals(saved))
                assertEquals(saved, eligible.chip(saved))
            }
            assertEquals(CHIP_TV_NOW, filters.chip(CHIP_TV_NOW))
        }
    }

    @Test fun nuggetsLakersKeepsSpectrumAlongsideEventChannelsAndResolvesThePlayingGuideCard() {
        val start = 1_798_081_200_000L
        val now = start + 86 * 60_000L
        val nba = "basketball/nba"
        fun side(name: String, code: String, score: String, home: Boolean) =
            Side(TeamInfo(nba, code, name, name.substringAfterLast(' '), code, null, null, null, null), score, null, false, home)
        val game = SportsEvent("espn:basketball/nba:401910184", nba, start, true, GameState.LIVE,
            "Nuggets at Lakers", null, "Halftime", side("Denver Nuggets", "DEN", "71", false),
            side("Los Angeles Lakers", "LAL", "58", true), espnId = "401910184")
        val spectrum = LiveChannel("spectrum", "p", "Fixture", "US: Spectrum SportsNet Lakers",
            null, null, null, "sport", "Sports", 1, "https://example.invalid/live")
        val p = EpgProgram(start, start + 150 * 60_000L, "NBA Basketball : Denver Nuggets at Los Angeles Lakers Live")
        val air = SportsEvent("guide:game", nba, start, true, GameState.LIVE, p.title, null, null, null, null,
            source = EventSource.GUIDE, guideHits = listOf(spectrum.key to p))
        val events = listOf(air, game)
        val settings = SportsSettings()
        val mapped = listOf("NBA 13", "NBA Pass 24").map {
            ChannelMatch(spectrum.copy(key = it, name = it), 95, "Scheduled channel", null, "HD", false, mapped = true)
        }
        val local = SportsMatcher(mockk()).matchCurrent(SportsMatcher.Input(events, listOf(spectrum), emptyMap(),
            0, settings, now, includeGuide = false, currentGuidePrograms = air.guideHits)).matches
        val combined = mergeMappedChannels(local, mapOf(game.id to mapped), settings)
        val channels = combined.getValue(game.id)
        assertEquals(setOf("NBA 13", "NBA Pass 24", "spectrum"), channels.map { it.channel.key }.toSet())
        assertEquals(100, channels.single { it.channel == spectrum }.score)
        assertSame(local, mergeMappedChannels(local, emptyMap(), settings))
        val page = SportsPageLists.build(SportsPageRequest(0, CHIP_TV_NOW, air.id),
            SportsPageFilters(settings, SportsFollows(), setOf(nba), emptyList()), SportsDisplayFeed(events, events, now),
            combined, start, start + 86_400_000L, true, true, spectrum.key)
        assertEquals(game.sides, page.opened?.sides)
        assertEquals(channels, page.matches[air.id])
        for (order in listOf(listOf(air, game), listOf(game, air))) {
            val cards = SportsCurrentGuide.liveCards(events, order.associate { it.id to combined.getValue(it.id) }, now)
            assertEquals(game, cards.scored[spectrum.key])
            assertEquals(game, cards.resolve(cards.byChannel[spectrum.key]))
            val scores = sportsHudScores(cards.resolve(air), null, events, SportsFollows(), settings, now)
            assertEquals(listOf(game), scores?.games)
        }
    }

    @Test fun duplicateMappingsKeepProgrammeEvidenceAndRespectPicksBlocksAndConfidence() {
        val p = EpgProgram(10, 30, "Live game")
        val ch = LiveChannel("shared", "p", "Fixture", "Sports", null, null, null, "sport", "Sports", 1, "https://example.invalid")
        val scheduled = ChannelMatch(ch, 96, "Scheduled channel", null, "HD", false, mapped = true)
        val guide = ChannelMatch(ch, 92, "Guide", p, "HD", true)
        val pick = guide.copy(channel = ch.copy(key = "pick"), score = 200)
        val local = listOf(guide, pick, guide.copy(channel = ch.copy(key = "guess"), score = 55),
            guide.copy(channel = ch.copy(key = "blocked")))
        val mapped = listOf(scheduled, scheduled.copy(channel = ch.copy(key = "blocked")))
        val result = mergeFixtureChannels("game", local, mapped, SportsSettings(blocked = setOf("game|blocked")))
        assertEquals(listOf("pick", "shared"), result.map { it.channel.key })
        assertEquals(scheduled.copy(program = p, catchup = true), result.last())
        val stronger = guide.copy(score = 100)
        assertEquals(stronger.copy(mapped = true), mergeFixtureChannels("game", listOf(stronger),
            listOf(scheduled), SportsSettings()).single())
    }

    @Test fun alternativesKeepLocalAccountsAndHonorAnEventSpecificBlock() {
        val base = parseMappingBase(Json.parseToJsonElement(baseBody).jsonObject)
        val record = base.records.getValue("next")
        val second = channel.copy(key = "second|event", sourceId = "second", url = "https://free.austreams.online/live/other/user/7.ts")
        val sources = mapOf("source" to MappingSource(FREE_HOST, "me", "test"), "second" to MappingSource(FREE_HOST, "other", "user"))
        val index = MappingChannelIndex()
        val inventory = MappingInventory(index.build(sources, listOf(channel,second)), emptyMap(), emptyMap(), SportsSettings())
        assertEquals(setOf(channel,second), record.resolve(record.event, inventory, base, null, at * 1000).map { it.channel }.toSet())
        val blocked = inventory.copy(settings = SportsSettings(blocked = setOf("next|" + channel.key)))
        assertSame(second, record.resolve(record.event, blocked, base, null, at * 1000).single().channel)
        assertEquals(listOf(second), index.build(sources - "source", listOf(channel,second)).values.single())
    }

    @Test fun allEventsAndLocalFiltersKeepSeparateFixturesAndLiveCounts() {
        val event = parseMappingBase(Json.parseToJsonElement(baseBody).jsonObject).records.getValue("first").event
            .copy(leagueId = "basketball/nba", state = GameState.LIVE)
        val mainstream = event.copy(id = "mainstream", localRegion = null)
        val fixtures = listOf(event, mainstream)
        val feed = SportsDisplayFeed(fixtures, fixtures, at * 1000)
        val filters = SportsPageFilters(SportsSettings(), SportsFollows(leagues = setOf(event.leagueId)),
            setOf(event.leagueId), emptyList(), listOf(Sport.BASKETBALL), hasMappingSource = true)
        fun page(chip: String) = SportsPageLists.build(SportsPageRequest(0, chip, null), filters, feed, emptyMap(),
            at * 1000 - 1000, at * 1000 + 86400000, false, true, null)
        val all = page(CHIP_ALL)
        assertSame(mainstream, all.shown.single())
        assertEquals(1, all.liveCount)
        val locals = page(CHIP_LOCALS)
        assertSame(event, locals.shown.single())
        assertEquals(1, locals.liveCount) // The All Events badge stays visible when Locals is selected.
        assertSame(event, page(CHIP_LOCAL_SPORT + Sport.BASKETBALL.name).shown.single())
        assertTrue(page(CHIP_LOCAL_SPORT + Sport.CRICKET.name).shown.isEmpty())
    }

    @Test fun independentBroadcastWindowsAndFreeHostAvailability() {
        val base = parseMappingBase(Json.parseToJsonElement(baseBody).jsonObject)
        val first = base.records.getValue("first")
        val next = base.records.getValue("next")
        assertEquals(listOf("first"), base.merge(emptyList()).map { it.id })
        assertEquals("NSW", first.event.localRegion)
        val inventory = MappingInventory(mapOf(MappingStream(FREE_HOST,7) to listOf(channel)), emptyMap(), emptyMap(), SportsSettings())
        val now = at * 1000
        val up = MappingAvailability(now, base.at, emptySet())
        assertSame(channel, first.resolve(first.event, inventory, base, up, now).single().channel)
        assertSame(channel, next.resolve(next.event, inventory, base, null, now).single().channel)
        assertTrue(first.resolve(first.event, inventory, base, up.copy(down=setOf(7)), now).isEmpty())
        assertTrue(first.resolve(first.event, inventory, base, up.copy(base=0), now).isEmpty())
        assertTrue(first.resolve(first.event, inventory, base, up, now + 7200_000).isEmpty())
        assertTrue(first.resolve(first.event, MappingInventory(emptyMap(),emptyMap(),emptyMap(), SportsSettings()), base, up, now).isEmpty())
    }
}
