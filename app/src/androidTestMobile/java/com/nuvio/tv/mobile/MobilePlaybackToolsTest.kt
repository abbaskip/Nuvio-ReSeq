package com.nuvio.tv.mobile

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.core.player.StreamAutoPlayFallbackProgress
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.ui.screens.player.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MobilePlaybackToolsTest {
    @get:Rule val compose = createAndroidComposeRule<MobileActivity>()

    @Test fun touchControlsSendPlayerEvents() {
        val events = mutableListOf<PlayerEvent>()
        val state = PlayerUiState(
            internalPlayerEngine = InternalPlayerEngine.EXOPLAYER,
            showSwitchToMpvErrorAction = true, canPlayWithoutAudio = true
        )
        val cancel = compose.activity.getString(R.string.autoplay_fallback_cancel)
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                MaterialTheme {
                    Column(Modifier.widthIn(max = 360.dp)) {
                        MobileFallback(StreamAutoPlayFallbackProgress(4, .5f)) { events.add(PlayerEvent.OnCancelSourceAutoPlay) }
                        MobileRecovery(state) { events.add(it) }
                    }
                }
            }
        }
        compose.onNodeWithText("Report playback issue").assertDoesNotExist()
        listOf(cancel, "Switch to MPV", "Play without audio").forEach {
            compose.onNodeWithText(it).assertIsDisplayed().performTouchInput { click() }
        }
        compose.runOnIdle {
            assertEquals(listOf(PlayerEvent.OnCancelSourceAutoPlay, PlayerEvent.OnSwitchToMpvPlayer,
                PlayerEvent.OnPlayWithoutAudio), events)
        }
    }

    @Test fun subtitleSyncCapturesAndAppliesTheChosenLine() {
        val events = mutableListOf<PlayerEvent>()
        val state = PlayerUiState(showSubtitleTimingDialog = true,
            subtitleAutoSyncCues = listOf(SubtitleSyncCue(3250L, 4500L, "First line")))
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                MaterialTheme { SubtitleCuePicker(state) { events.add(it) } }
            }
        }
        compose.onNodeWithText("Capture now").performClick()
        compose.onNodeWithText("First line", substring = true).performClick()
        compose.runOnIdle {
            assertEquals(listOf(PlayerEvent.OnCaptureSubtitleAutoSyncTime, PlayerEvent.OnApplySubtitleAutoSyncCue(3250L)), events)
        }
    }
}
