package com.nuvio.tv.ui.screens.library

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.MainActivity
import com.nuvio.tv.core.playbackqueue.QueueMedia
import com.nuvio.tv.ui.components.PlaybackQueueButton
import com.nuvio.tv.ui.components.QueueEntryActions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackQueueTvTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun remoteAddsAndRemovesAnIdleEntry() {
        val title = "TV queue fixture"
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                Column {
                    QueueEntryActions(QueueMedia("movie", "queue-tv-fixture", "queue-tv-fixture", title), {})
                    PlaybackQueueButton()
                }
            }
        }
        fun select(node: SemanticsNodeInteraction) {
            node.performSemanticsAction(SemanticsActions.RequestFocus)
            node.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Add to queue").fetchSemanticsNodes().isNotEmpty() }
        select(compose.onNodeWithText("Add to queue"))
        select(compose.onNodeWithText("Playback queue"))
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title, substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Playback stopped").assertIsDisplayed()
        compose.onNodeWithText("Start queue").assertHasClickAction()
        select(compose.onNodeWithContentDescription("Remove $title from queue"))
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title, substring = true).fetchSemanticsNodes().isEmpty() }
    }
}
