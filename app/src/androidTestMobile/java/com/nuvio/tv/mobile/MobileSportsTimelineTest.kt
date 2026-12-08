package com.nuvio.tv.mobile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.livetv.sports.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MobileSportsTimelineTest {
    @get:Rule val compose = createComposeRule()

    private fun schedule(ready: Boolean): SportsPageLists {
        val start = 10 * 86_400_000L
        val now = start + 12 * 3_600_000L
        val league = "basketball/nba"
        fun game(title: String, offset: Long, state: GameState) =
            SportsEvent(title, league, now + offset, true, state, title, null, null, null, null)
        val events = (1..20).map { game("Result $it", -it * 60_000L, GameState.POST) } +
            game("Playing now", -30_000L, GameState.LIVE) + game("Next kickoff", 60_000L, GameState.PRE)
        return SportsPageLists.build(SportsPageRequest(0, CHIP_ALL, null),
            SportsPageFilters(SportsSettings(), SportsFollows(), setOf(league), emptyList()),
            SportsDisplayFeed(events, events, now), emptyMap(), start, start + 86_400_000L, true, ready, null, ready)
    }

    private fun openList(): androidx.compose.runtime.MutableState<SportsPageLists?> {
        val page = mutableStateOf<SportsPageLists?>(null)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth().height(340.dp)) {
                    MobileSportsEventList(page.value, 0, CHIP_ALL, "Guide updating", page.value?.timelineReady != true,
                        use24h = true, hideScores = false, tileWidth = 260.dp, open = {})
                }
            }
        }
        compose.runOnIdle { page.value = schedule(false) }
        compose.onNodeWithText("Next kickoff").assertIsDisplayed()
        return page
    }

    @Test fun provisionalKickoffAndConfirmedLiveGameBothLandAtTheTop() {
        val page = openList()
        val kickoffY = compose.onNodeWithText("Next kickoff", useUnmergedTree = true).getUnclippedBoundsInRoot().top
        compose.runOnIdle { page.value = schedule(true) }
        val live = compose.onNodeWithText("Playing now", useUnmergedTree = true)
        live.assertIsDisplayed()
        assertEquals(kickoffY.value, live.getUnclippedBoundsInRoot().top.value, 1f)
    }

    @Test fun matchingDoesNotMoveAViewerWhoScrolledBackToResults() {
        val page = openList()
        val list = compose.onNode(hasScrollAction())
        fun position() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val initial = position()
        list.performTouchInput { swipeDown() }
        compose.waitForIdle()
        val browsed = position()
        assertTrue(browsed < initial)
        compose.runOnIdle { page.value = schedule(true) }
        assertEquals(browsed, position(), 0.001f)
    }
}
