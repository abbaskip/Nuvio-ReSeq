package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.EpgProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SportsScoreHudTest {
    private val now = 1_860_000_000_000L
    private val nba = "basketball/nba"
    private val ncaam = "basketball/mens-college-basketball"
    private val nfl = "football/nfl"

    private fun game(id: String, league: String, state: GameState = GameState.LIVE) =
        SportsEvent(id, league, now - 60_000L, true, state, id, null, null, null, null)

    @Test fun watchingChoiceWinsOverAChannelGuessAndOtherLiveGamesAreRanked() {
        val picked = game("picked", nba)
        val fresh = picked.copy(status = "Q4 · 1:18")
        val sameSport = game("basketball", ncaam)
        val followedBasketball = game("favorite-basketball", nba)
        val followedFootball = game("favorite-football", nfl)
        val other = game("baseball", "baseball/mlb")
        val ended = game("final", nba, GameState.POST)
        val replay = game("replay", nba).copy(source = EventSource.GUIDE)
        val hidden = game("hidden", "hockey/nhl")
        val follows = SportsFollows(leagues = setOf(nba, nfl))
        val scores = requireNotNull(sportsHudScores(picked, followedFootball,
            listOf(other, replay, ended, sameSport, followedBasketball, hidden, fresh, followedFootball),
            follows, SportsSettings(hiddenLeagues = setOf(hidden.leagueId), hideScores = true), now))
        assertEquals(listOf(fresh, followedBasketball, sameSport, followedFootball, other), scores.games)
        assertEquals(true, scores.hideScores)
    }

    @Test fun aProgrammeThatHasEndedGivesWayToTheCurrentFixture() {
        val old = game("old", nba).copy(source = EventSource.GUIDE, endMs = now,
            guideHits = listOf("channel" to EpgProgram(now - 120_000, now, "Old game")))
        val current = game("current", nba)
        assertEquals(listOf(current), sportsHudScores(old, current, emptyList(), SportsFollows(), SportsSettings(), now)?.games)
        assertNull(sportsHudScores(old, null, emptyList(), SportsFollows(), SportsSettings(), now))
    }
}
