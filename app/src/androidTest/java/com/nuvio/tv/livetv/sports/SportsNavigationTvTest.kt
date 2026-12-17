package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SportsNavigationTvTest {
    @get:Rule val compose = createComposeRule()

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test fun verticalMovesSkipEmptyRowsAndReturnToTheLastGame() {
        val cursor = SportsRowCursor()
        val requests = mutableMapOf<String, FocusRequester>()
        val states = mutableMapOf<String, LazyListState>()
        val column = LazyListState()
        val header = FocusRequester()
        val rows = (0..6).map { i ->
            val games = if (i == 1) emptyList() else List(8) { j ->
                val name = "Game $i-$j"
                SportsEvent(name, "basketball/nba", 1000L, true, GameState.PRE, name, null, null, null, null)
            }
            SportsRow("row$i", "Row $i", SportsRow.Kind.UPCOMING, events = games, startIndex = if (i == 2) 5 else 0)
        }
        val page = MyTeamsPage(listOf(rows.first().events.first()), rows)
        compose.setContent {
            NuvioTheme {
                MyTeamsRows(page, loading = false, sport = null, follows = SportsFollows(), settings = SportsSettings(),
                    matches = emptyMap(), now = 1L, use24h = true, playingKey = null, videoOn = false,
                    videoSlot = {}, previewFocus = null, header = {
                        SportsAction("Filters", Modifier.focusRequester(header)) {}
                    }, columnState = column, rowState = { key, start -> states.getOrPut(key) { LazyListState(start) } },
                    requesterFor = { requests.getOrPut(it) { FocusRequester() } }, cursor = cursor, filtersFocus = header,
                    autoFocus = true, returning = false, onReturned = {}, entryRequest = 0,
                    onOpen = {}, onQuickWatch = {}, onPick = {})
            }
        }
        compose.waitForIdle()
        assertEquals("row0", cursor.rowKey)
        repeat(5) { press(Key.DirectionRight) }
        assertEquals(5, cursor.index(rows.first()))
        press(Key.DirectionDown)
        assertEquals("row2", cursor.rowKey)
        press(Key.DirectionRight)
        assertEquals(6, cursor.index(rows[2]))
        repeat(5) { press(Key.DirectionDown) }
        assertEquals("row6", cursor.rowKey)
        repeat(4) { press(Key.DirectionUp) }
        assertEquals("row2", cursor.rowKey)
        assertEquals(6, cursor.index(rows[2]))
        press(Key.DirectionUp)
        assertEquals("row0", cursor.rowKey)
        assertEquals(5, cursor.index(rows.first()))
        press(Key.DirectionUp)
        assertEquals(null, cursor.rowKey)
        press(Key.DirectionUp)
        compose.onNodeWithText("Filters").assertIsFocused()
    }

    @Test fun followAndUnfollowLeaveTheSameTeamFocused() {
        val league = "taxonomy/cricket.franchise-t20-leagues.bbl"
        val names = listOf("Adelaide Strikers", "Brisbane Heat", "Hobart Hurricanes", "Melbourne Renegades",
            "Melbourne Stars", "Perth Scorchers", "Sydney Sixers", "Sydney Thunder")
        val teams = names.map { TeamInfo(league, it, it, it, "", null, null, null, null) }
        val follows = mutableStateOf(SportsFollows())
        val action = FocusRequester()
        val sport = FocusRequester()
        val grid = FocusRequester()
        compose.setContent {
            NuvioTheme {
                Column(Modifier.fillMaxSize()) {
                    SportsAction("Sport", Modifier.focusRequester(sport)) {}
                    SportsAction("Follow league", Modifier.focusRequester(action)) {}
                    TeamGrid(teams, follows.value, { t ->
                        follows.value = if (follows.value.isEmpty) SportsFollows(teams = listOf(
                            FollowedTeam(league, t.id, t.name, "", null, null))) else SportsFollows()
                    }, false, Modifier.weight(1f), action, sport, grid)
                }
            }
        }
        val first = compose.onNodeWithText(names.first())
        first.performSemanticsAction(SemanticsActions.RequestFocus)
        press(Key.DirectionDown)
        val fifth = compose.onNodeWithText(names[4])
        fifth.assertIsFocused()
        repeat(2) {
            press(Key.DirectionCenter)
            fifth.assertIsFocused()
            assertEquals(it == 1, follows.value.isEmpty)
        }
        press(Key.DirectionUp)
        first.assertIsFocused()
        press(Key.DirectionUp)
        compose.onNodeWithText("Follow league").assertIsFocused()
        first.performSemanticsAction(SemanticsActions.RequestFocus)
        press(Key.DirectionLeft)
        compose.onNodeWithText("Sport").assertIsFocused()
    }
}
