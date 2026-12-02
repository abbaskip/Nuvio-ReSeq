package com.nuvio.tv.mobile

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.core.playbackqueue.QueueMedia
import com.nuvio.tv.ui.components.QueueEntryActions
import com.nuvio.tv.ui.components.PlaybackQueueButton
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackQueueTouchTest {
    @get:Rule val compose = createAndroidComposeRule<MobileActivity>()

    @Test fun explicitInsertionCanBeManagedBeforeAnyPlayerStarts() {
        val title = "Queue touch fixture"
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                MaterialTheme { Column {
                    QueueEntryActions(QueueMedia("movie", "queue-test-film", "queue-test-film", title), {})
                    PlaybackQueueButton()
                } }
            }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Add to queue").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Add to queue").performClick()
        compose.onNodeWithText("Playback queue").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title, substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Playback stopped").assertIsDisplayed()
        compose.onNodeWithText("Start queue").assertHasClickAction()
        compose.onNodeWithContentDescription("Remove $title from queue").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title, substring = true).fetchSemanticsNodes().isEmpty() }
    }
}
