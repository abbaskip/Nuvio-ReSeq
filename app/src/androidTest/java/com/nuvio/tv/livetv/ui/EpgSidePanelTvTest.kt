package com.nuvio.tv.livetv.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.nuvio.tv.livetv.model.EpgAssignment
import com.nuvio.tv.livetv.model.EpgChannelEntry
import com.nuvio.tv.livetv.model.EpgSourceChannels
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.ui.theme.NuvioTheme
import dev.chrisbanes.haze.HazeState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class EpgSidePanelTvTest {
    @get:Rule val compose = createComposeRule()

    private val guide = EpgSourceChannels("guide", "Guide", "guide", List(100) {
        EpgChannelEntry("id$it", listOf("Station ${it.toString().padStart(2, '0')}"), null)
    })
    private var sources by mutableStateOf(emptyList<EpgSourceChannels>())
    private var active by mutableStateOf(true)
    private var target by mutableStateOf("id75")
    private var picked: String? = null

    private fun open() {
        compose.setContent {
            NuvioTheme {
                val grid = remember { FocusRequester() }
                fun toGrid() {
                    active = false
                    grid.requestFocus()
                }
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.size(80.dp).testTag("grid").focusRequester(grid).onPreviewKeyEvent {
                        if (it.key == Key.DirectionRight && it.type == KeyEventType.KeyDown) {
                            active = true
                            true
                        } else false
                    }.focusable())
                    EpgSidePanel(
                        channel = LiveChannel(target, "playlist", "Playlist", target, null, null, null, "g", "Group", 1, ""),
                        sources = sources, current = EpgAssignment("guide", target), automatic = null,
                        loading = sources.isEmpty(), statusMessage = null, unassignedOnly = false,
                        onToggleUnassigned = {}, onFullScan = {}, style = LiveMenuStyle.CLASSIC,
                        hazeState = remember { HazeState() }, modifier = Modifier.align(Alignment.CenterEnd).height(340.dp),
                        onPick = { _, entry -> picked = entry.id; toGrid() },
                        onUnassign = {}, onAutomatic = {}, onLeft = ::toGrid, active = active
                    )
                }
            }
        }
    }

    private fun press(key: Key) = compose.onNode(isFocused()).performKeyInput { pressKey(key) }

    @Test fun lateSourcesAndRightReachOffscreenMatchWithoutStealingFocusAfterAssignment() {
        open()
        compose.onNodeWithText("Search").assertIsFocused()
        // Some TVs restore the channel grid when the channel menu window closes.
        compose.onNodeWithTag("grid").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText("Search").assertIsFocused()
        compose.runOnIdle { sources = listOf(guide) }
        compose.onNodeWithText("Station 75").assertIsFocused()
        press(Key.DirectionLeft)
        compose.onNodeWithTag("grid").assertIsFocused()
        compose.runOnIdle { target = "id99" }
        press(Key.DirectionRight)
        compose.onNodeWithText("Station 99").assertIsFocused()
        press(Key.DirectionDown)
        compose.onNodeWithText("Station 99").assertIsFocused()
        press(Key.DirectionCenter)
        compose.runOnIdle {
            assertEquals("id99", picked)
            sources = emptyList()
        }
        compose.onNodeWithTag("grid").assertIsFocused()
        press(Key.DirectionRight)
        compose.onNodeWithText("Search").assertIsFocused()
    }

    @Test fun canMoveBetweenListButtonsAndGuideFilters() {
        sources = listOf(guide, guide.copy(sourceId = "other", name = "Other", channels = emptyList()))
        open()
        compose.onNodeWithText("Station 75").assertIsFocused()
        press(Key.DirectionRight)
        compose.onNodeWithText("Search").assertIsFocused()
        press(Key.DirectionDown)
        compose.onNodeWithText("All guides").assertIsFocused()
        press(Key.DirectionDown)
        compose.onNodeWithText("Station 75").assertIsFocused()
    }
}
