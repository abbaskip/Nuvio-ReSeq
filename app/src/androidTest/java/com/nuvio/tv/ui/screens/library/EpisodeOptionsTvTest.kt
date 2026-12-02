package com.nuvio.tv.ui.screens.library

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.TvHiltTestActivity
import com.nuvio.tv.core.playbackqueue.QueueMedia
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EpisodeOptionsTvTest {
    @get:Rule val compose = createAndroidComposeRule<TvHiltTestActivity>()

    @Test fun episodeActionsKeepPlaybackAndHistoryReachableWithTheRemote() {
        val episode = com.nuvio.tv.domain.model.Video("episode", "Episode 9", null, null,
            season = 13, episode = 9, overview = "Fixture episode")
        var restarted = false
        var removed = false
        compose.setContent {
            NuvioTheme {
                com.nuvio.tv.ui.screens.detail.EpisodeOptionsOverlay(
                    episode = episode, queueMedia = QueueMedia("series", "show", "episode", "Show"),
                    isWatched = false, isPending = false, hasPreviousEpisodes = true, hasProgress = true,
                    onRemoveWatch = {}, lastWatchDate = "Dec 2", onRemovePartialWatch = { removed = true },
                    onDismiss = {}, onPlay = {}, onToggleWatched = {}, showOpenEpisodeComments = true,
                    showPlayManually = true, onStartFromBeginning = { restarted = true })
            }
        }
        fun downUntil(label: String) {
            repeat(10) {
                compose.waitForIdle()
                if (compose.onAllNodes(hasText(label) and isFocused()).fetchSemanticsNodes().isNotEmpty()) return
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
            }
            compose.onNodeWithText(label).assertIsFocused()
        }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Play") and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Remove partial watch").assertDoesNotExist()
        downUntil("Watch history")
        compose.onNodeWithText("Watch history").performKeyInput { pressKey(Key.DirectionCenter) }
        downUntil("Remove partial watch")
        compose.onNodeWithText("Remove partial watch").assertIsDisplayed().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertTrue(removed) }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Watch history") and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        downUntil("Start from beginning")
        compose.onNodeWithText("Start from beginning").assertIsDisplayed().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertTrue(restarted) }
    }
}
