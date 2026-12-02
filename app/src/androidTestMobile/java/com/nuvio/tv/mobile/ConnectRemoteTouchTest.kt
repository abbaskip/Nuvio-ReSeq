package com.nuvio.tv.mobile

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.nuvio.tv.core.playbackqueue.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ConnectRemoteTouchTest {
    @get:Rule val compose = createAndroidComposeRule<MobileActivity>()

    @Test fun controlsSendTapHoldReleaseAndTransportFromThePanel() {
        val keys = mutableListOf<TvInput>()
        val seeks = mutableListOf<Long>()
        var pauses = 0
        var skips = 0
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent { MaterialTheme {
                TvRemotePanel("Living Room Onn Box", RemotePlayback(playing = true, canPause = true, canSeek = true),
                    { key, phase, id -> keys.add(TvInput(key, phase, id)) }, { seeks.add(it) }, { pauses++ }, { skips++ })
            } }
        }
        compose.onNodeWithText("Living Room Onn Box").assertIsDisplayed()
        for (label in listOf("Up", "Down", "Left", "Right", "OK", "Back", "Nuvio Home")) {
            compose.onNodeWithContentDescription(label).assertHasClickAction().performClick()
        }
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.onNodeWithContentDescription("Next").performClick()
        compose.onNodeWithContentDescription("Rewind 30 seconds").performClick()
        compose.onNodeWithContentDescription("Forward 30 seconds").performClick()
        compose.runOnIdle {
            assertEquals(TvKey.entries.toSet(), keys.map { it.key }.toSet())
            assertTrue(keys.chunked(2).all { (down, up) -> down.phase == KeyPhase.DOWN && up == down.copy(phase = KeyPhase.UP) })
            assertEquals(listOf(-30_000L, 30_000L), seeks)
            assertEquals(1, pauses)
            assertEquals(1, skips)
            keys.clear()
        }
        compose.mainClock.autoAdvance = false
        try {
            val right = compose.onNodeWithContentDescription("Right")
            right.performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(1100)
            right.performTouchInput { up() }
            compose.mainClock.advanceTimeByFrame()
        } finally { compose.mainClock.autoAdvance = true }
        compose.runOnIdle {
            assertEquals(KeyPhase.DOWN, keys.first().phase)
            assertEquals(KeyPhase.UP, keys.last().phase)
            assertTrue(keys.count { it.phase == KeyPhase.REPEAT } >= 2)
            assertEquals(1, keys.map { it.gesture }.distinct().size)
        }
    }
}
