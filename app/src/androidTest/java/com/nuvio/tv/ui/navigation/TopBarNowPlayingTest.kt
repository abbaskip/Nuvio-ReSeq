package com.nuvio.tv.ui.navigation

import android.view.KeyEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.DrawerItem
import com.nuvio.tv.core.playbackqueue.OtherMedia
import com.nuvio.tv.core.playbackqueue.RemotePlayback
import com.nuvio.tv.launcher.TvSessions
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TopBarNowPlayingTest {
    @get:Rule val compose = createComposeRule()
    private val original = TvSessions.now.value
    private val song = OtherMedia(
        "track", "Music", "A long title that should scroll without pushing the menu or profile off screen",
        RemotePlayback(playing = true, canPause = true), next = true, previous = true
    )

    @After fun restoreSession() {
        TvSessions.now.value = original
    }

    private fun showMenu(width: Int, extraTabs: Int = 10) {
        TvSessions.now.value = song
        val items = listOf(DrawerItem(Screen.Search.route, "Search"), DrawerItem(Screen.Shows.route, "Shows")) +
            List(extraTabs) { DrawerItem("extra$it", "More sections $it") } + DrawerItem(Screen.Settings.route, "Settings")
        compose.setContent {
            NuvioTheme {
                Box(Modifier.width(width.dp)) {
                    TopNavigationScaffold(
                        route = Screen.Shows.route, rootRoutes = setOf(Screen.Shows.route),
                        modernHome = true, items = items, profileName = "Profile", profileColor = "#455566",
                        avatarUrl = null, onProfile = {}, onNavigate = {}, onExit = {}, status = {}
                    ) {
                        Box(Modifier.fillMaxSize().testTag("content").clickable {})
                    }
                }
            }
        }
        // Android can start each test activity in touch mode. Enter remote mode
        // before requesting focus on the top bar's clickable controls.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
        compose.waitForIdle()
    }

    private fun control(label: String) = compose.onNodeWithContentDescription(label)

    @Test fun longTitleStaysBetweenProfileAndScrollingTabs() {
        showMenu(560)
        val labels = listOf("Profile", "Pause", "Next track", song.title, "Search")
        val bounds = labels.map { control(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        bounds.zipWithNext().forEach { (a, b) ->
            assertTrue("Overlapping controls $a and $b", a.right <= b.left)
        }
        control("Profile").performSemanticsAction(SemanticsActions.RequestFocus)
        labels.zipWithNext().forEach { (from, to) ->
            control(from).performKeyInput { pressKey(Key.DirectionRight) }
            control(to).assertIsFocused()
        }
        control("Search").performKeyInput { pressKey(Key.DirectionLeft) }
        control(song.title).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("content").assertIsFocused()
    }

    @Test fun pauseTrackChangeAndSessionEndKeepTheRemoteUsable() {
        showMenu(960)
        control("Pause").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.runOnIdle {
            TvSessions.now.value = song.copy(playback = song.playback.copy(playing = false))
        }
        control("Play").assertIsFocused()
        compose.runOnIdle { TvSessions.now.value = song.copy(token = "new", title = "", next = false) }
        control("Pause").assertIsFocused()
        control("Next track").assertDoesNotExist()
        control("Music").assertIsDisplayed()
        compose.runOnIdle { TvSessions.now.value = null }
        control("Pause").assertDoesNotExist()
        control("Music").assertDoesNotExist()
        control("Shows").assertIsFocused()
    }

    @Test fun optionalActionsAndSessionChangesLeaveCenteredTabsInPlace() {
        showMenu(960, extraTabs = 0)
        control("Shows").performSemanticsAction(SemanticsActions.RequestFocus)
        val search = control("Search").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            TvSessions.now.value = song.copy(playback = RemotePlayback(playing = true), next = false)
        }
        control("Pause").assertDoesNotExist()
        control("Next track").assertDoesNotExist()
        control(song.title).assertIsDisplayed()
        compose.runOnIdle { TvSessions.now.value = null }
        control("Shows").assertIsFocused()
        org.junit.Assert.assertEquals(search, control("Search").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun reachingTheLastTrackRestoresFocusIfSkipDisappears() {
        showMenu(960)
        control("Next track").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.runOnIdle { TvSessions.now.value = song.copy(token = "last", next = false) }
        control("Next track").assertDoesNotExist()
        control("Shows").assertIsFocused()
    }
}
