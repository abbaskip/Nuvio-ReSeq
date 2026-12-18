package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SportsScoreHudTvTest {
    @get:Rule val compose = createComposeRule()

    @Test fun dpadBrowsesLiveScoresAndDropsBackToTheCurrentGame() {
        val league = "taxonomy/cricket.franchise-t20-leagues.bbl"
        fun side(name: String, score: String?, home: Boolean) = Side(
            TeamInfo(league, name, name, name, name.take(3), null, null, null, null), score, null, false, home)
        val live = SportsEvent("game", league, 1, true, GameState.LIVE, "Stars v Strikers", null, "In Play",
            side("Adelaide Strikers", "155/5 (20 ov)", false), side("Melbourne Stars", "40/3 (14.5 ov)", true))
        val race = SportsEvent("race", "racing/f1", 2, true, GameState.LIVE, "Grand Prix", null, "Lap 18/50", null, null)
        val scores = SportsHudScores(listOf(live, race), hideScores = false)
        val hiding = mutableStateOf(false)
        val returnsToControls = mutableStateOf(0)
        compose.setContent {
            val remote = remember { FocusRequester() }
            val cursor = remember { SportsScoreHudFocus() }
            val page = if (hiding.value) SportsHudScores(scores.games, true) else scores
            NuvioTheme {
                Box(Modifier.fillMaxSize().focusRequester(remote).onPreviewKeyEvent { ev ->
                    val browsing = cursor.gameId != null
                    when {
                        cursor.handle(ev, page) -> {
                            if (browsing && cursor.gameId == null) returnsToControls.value++
                            true
                        }
                        ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp -> cursor.enter(page)
                        else -> false
                    }
                }.focusable()) { SportsScoreHud(page, cursor, use24h = true) }
            }
            LaunchedEffect(Unit) { remote.requestFocus() }
        }
        fun press(key: Key) = compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.onNodeWithText("155/5 (20 ov)").assertIsDisplayed()
        compose.onNodeWithText("40/3 (14.5 ov)").assertIsDisplayed()
        press(Key.DirectionUp)
        press(Key.DirectionRight)
        compose.onNodeWithText("Grand Prix").assertIsDisplayed()
        compose.onNodeWithText("Lap 18/50").assertIsDisplayed()
        press(Key.DirectionDown)
        compose.onNodeWithText("Melbourne Stars").assertIsDisplayed()
        assertEquals(1, returnsToControls.value)
        compose.runOnIdle { hiding.value = true }
        compose.onNodeWithText("Melbourne Stars").assertIsDisplayed()
        compose.onNodeWithText("40/3 (14.5 ov)").assertDoesNotExist()
    }
}
