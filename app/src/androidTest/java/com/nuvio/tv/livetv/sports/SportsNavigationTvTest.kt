package com.nuvio.tv.livetv.sports

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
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
import androidx.test.platform.app.InstrumentationRegistry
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

    @Test fun openingFollowsEarlierFixturesUntilTheViewerMoves() {
        val now = java.time.Instant.parse("2026-12-22T18:00:00+11:00").toEpochMilli()
        val tomorrow = SportsEvent("tomorrow", "basketball/nba", now + 12 * 3_600_000L, true,
            GameState.PRE, "Tomorrow game", null, null, null, null)
        val tonight = (1..6).map { i ->
            tomorrow.copy(id = "tonight-$i", title = "Tonight $i", startMs = now + i * 1_800_000L)
        }
        val games = mutableStateOf(listOf(tomorrow))
        val entry = mutableStateOf(0)
        val cursor = SportsRowCursor()
        val requests = mutableMapOf<String, FocusRequester>()
        val column = LazyListState()
        val row = LazyListState()
        val header = FocusRequester()
        compose.setContent {
            NuvioTheme {
                val page = SportsRows.build(games.value, SportsFollows(), now) { true }
                MyTeamsRows(page, loading = false, sport = null, follows = SportsFollows(), settings = SportsSettings(),
                    matches = emptyMap(), now = now, use24h = true, playingKey = null, videoOn = false,
                    videoSlot = {}, previewFocus = null, header = {
                        SportsAction("Filters", Modifier.focusRequester(header)) {}
                    }, columnState = column, rowState = { _, _ -> row },
                    requesterFor = { requests.getOrPut(it) { FocusRequester() } }, cursor = cursor, filtersFocus = header,
                    autoFocus = true, returning = false, onReturned = {}, entryRequest = entry.value,
                    onOpen = {}, onQuickWatch = {}, onPick = {})
            }
        }
        fun focused(game: SportsEvent) {
            compose.onNode(isFocused() and hasText(game.title)).assertExists()
            assertEquals("up", cursor.rowKey)
        }
        focused(tomorrow)
        compose.runOnIdle { games.value = tonight.drop(1) + tomorrow }
        focused(tonight[1])
        press(Key.DirectionRight)
        focused(tonight[2])
        compose.runOnIdle { games.value = tonight + tomorrow }
        focused(tonight[2])
        compose.runOnIdle { entry.value++ }
        focused(tonight.first())
    }

    @Test fun verticalMovesSkipEmptyRowsAndBackRestoresTheExactGameOrShow() {
        val cursor = SportsRowCursor()
        val requests = mutableMapOf<String, FocusRequester>()
        val states = mutableMapOf<String, LazyListState>()
        val column = LazyListState()
        val header = FocusRequester()
        val opened = mutableStateOf<SportsEvent?>(null)
        val returning = mutableStateOf<String?>(null)
        val rows = (0..6).map { i ->
            val games = if (i == 1) emptyList() else List(8) { j ->
                val name = "Game $i-$j"
                SportsEvent(name, "basketball/nba", 1000L, true, GameState.PRE, name, null, null, null, null,
                    source = if (i == 2) EventSource.GUIDE else EventSource.ESPN)
            }
            SportsRow("row$i", "Row $i", SportsRow.Kind.UPCOMING, events = games, startIndex = if (i == 2) 5 else 0)
        }
        val page = MyTeamsPage(listOf(rows.first().events.first()), rows)
        compose.setContent {
            NuvioTheme {
                val detail = opened.value
                if (detail != null) {
                    BackHandler {
                        returning.value = detail.id
                        opened.value = null
                    }
                    SportsAction("Details") {}
                } else MyTeamsRows(page, loading = false, sport = null, follows = SportsFollows(), settings = SportsSettings(),
                    matches = emptyMap(), now = 1L, use24h = true, playingKey = null, videoOn = false,
                    videoSlot = {}, previewFocus = null, header = {
                        SportsAction("Filters", Modifier.focusRequester(header)) {}
                    }, columnState = column, rowState = { key, start -> states.getOrPut(key) { LazyListState(start) } },
                    requesterFor = { requests.getOrPut(it) { FocusRequester() } }, cursor = cursor, filtersFocus = header,
                    autoFocus = true, returning = returning.value != null, returnEventId = returning.value,
                    onReturned = { returning.value = null }, entryRequest = 0,
                    onOpen = { opened.value = it }, onQuickWatch = {}, onPick = {})
            }
        }
        fun openAndBack(row: Int, card: Int) {
            val event = rows[row].events[card]
            compose.onNodeWithText(event.title).assertIsFocused()
            press(Key.DirectionCenter)
            compose.onNodeWithText("Details").assertExists()
            assertEquals(event.id, opened.value?.id)
            compose.runOnIdle {
                // The hub is removed during details. Even if another focus callback moved the
                // cursor or the old scroll positions are unavailable, the opened tile survives.
                cursor.selectHero()
                column.requestScrollToItem(0)
                states.getValue(rows[row].key).requestScrollToItem(0)
            }
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            compose.waitForIdle()
            compose.onNodeWithText(event.title).assertIsFocused()
            assertEquals(rows[row].key, cursor.rowKey)
            assertEquals(card, cursor.index(rows[row]))
        }

        compose.waitForIdle()
        assertEquals("row0", cursor.rowKey)
        repeat(5) { press(Key.DirectionRight) }
        assertEquals(5, cursor.index(rows.first()))
        press(Key.DirectionDown)
        assertEquals("row2", cursor.rowKey)
        press(Key.DirectionRight)
        assertEquals(6, cursor.index(rows[2]))
        openAndBack(row = 2, card = 6)
        repeat(5) { press(Key.DirectionDown) }
        assertEquals("row6", cursor.rowKey)
        press(Key.DirectionRight)
        openAndBack(row = 6, card = 1)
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
