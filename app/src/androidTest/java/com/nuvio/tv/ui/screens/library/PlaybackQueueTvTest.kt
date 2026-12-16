package com.nuvio.tv.ui.screens.library

import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.compose.rememberNavController
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.core.playbackqueue.*
import com.nuvio.tv.ui.components.PlaybackQueueViewModel
import com.nuvio.tv.ui.navigation.LocalNavViewModelStoreOwner
import com.nuvio.tv.ui.navigation.rememberNavSessionViewModelStoreOwner
import com.nuvio.tv.ui.navigation.NuvioNavHost
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.MainActivity
import com.nuvio.tv.ui.components.PlaybackQueueButton
import com.nuvio.tv.ui.components.QueueEntryActions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackQueueTvTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun realTvPlayerAcknowledgesTheReservedMovie() = runBlocking {
        lateinit var repo: PlaybackQueueRepository
        compose.activityRule.scenario.onActivity { activity ->
            repo = ViewModelProvider(activity)[PlaybackQueueViewModel::class.java].repository
        }
        compose.waitUntil(15_000) { repo.state.value != null }
        val scoped = requireNotNull(repo.state.value)
        assumeTrue(scoped.owner.account.isEmpty() && scoped.queue.entries.isEmpty() &&
            scoped.queue.current == null && scoped.queue.pending == null)
        val fixture = File.createTempFile("queue-player-", ".mp4", compose.activity.cacheDir)
        val media = QueueMedia("movie", "queue-test-video", "queue-test-video", "Device movie")
        val ticket = PlaybackQueue.uuid()
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("thumbnail-test.mp4").use { source ->
                fixture.outputStream().use { source.copyTo(it) }
            }
            repo.update(scoped.owner) { it.enqueue(QueueAction(media), false, ticket).startQueue(ticket) }
            // The local file stands in for successful destination resolution. Navigation, rendering
            // and the acknowledgement below use the application's TV player and coordinator.
            check(repo.claimLaunch(scoped.owner, ticket))
            val confirmation = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                withTimeout(40_000) { repo.state.first { it?.queue?.current?.instance == ticket }!!.queue }
            }
            compose.activityRule.scenario.onActivity { activity ->
                activity.setContent {
                    val nav = rememberNavController()
                    val session = rememberNavSessionViewModelStoreOwner(nav)
                    CompositionLocalProvider(LocalNavViewModelStoreOwner provides session) {
                        NuvioTheme { NuvioNavHost(nav, startDestination = Screen.Library.route) }
                    }
                    LaunchedEffect(nav) {
                        nav.currentBackStackEntryFlow.first()
                        nav.navigate(Screen.Player.createRoute(Uri.fromFile(fixture).toString(), media.title,
                            contentId = media.contentId, contentType = media.type, contentName = media.title,
                            videoId = media.videoId, profileId = scoped.owner.profile, tvdbContext = "provider") + "&queueTicket=" + ticket)
                    }
                }
            }
            compose.waitUntil(40_000) { confirmation.isCompleted }
            val committed = confirmation.await()
            assertEquals(media.videoId, committed.current?.media?.videoId)
            assertEquals(ticket, committed.current?.explicitId)
            assertNull(committed.pending)
            assertTrue(committed.entries.isEmpty())

            // Keep the four-second clip on screen while navigating the real control row.
            compose.onRoot().performKeyInput { pressKey(Key.MediaPause) }
            val description = compose.activity.getString(com.nuvio.tv.R.string.playback_queue_title)
            val queue = compose.onNodeWithContentDescription(description)
            compose.waitUntil(5_000) {
                compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(description).assertDoesNotExist()
            val bounds = queue.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.center.y > compose.onRoot().fetchSemanticsNode().boundsInRoot.height * 0.75f)
            // The player focuses Play after the controls animate in. Walk the row
            // with the remote once that initial focus has actually arrived.
            val play = compose.activity.getString(com.nuvio.tv.R.string.cd_play)
            compose.waitUntil(5_000) {
                compose.onAllNodes(isFocused() and hasContentDescription(play)).fetchSemanticsNodes().isNotEmpty()
            }
            val focusedQueue = compose.onAllNodes(isFocused() and hasContentDescription(description))
            for (step in 1..10) {
                if (focusedQueue.fetchSemanticsNodes().isNotEmpty()) break
                compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
                compose.waitForIdle()
            }
            queue.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("Now playing").assertIsDisplayed()
            compose.onNodeWithText("No upcoming items").assertIsDisplayed()
            compose.onNodeWithText(compose.activity.getString(com.nuvio.tv.R.string.action_close)).assertIsFocused()
            // Android dispatches Back to the dialog window before the focused Compose node.
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Now playing").fetchSemanticsNodes().isEmpty() }
            queue.assertIsFocused()
        } finally {
            repo.update(scoped.owner) { q ->
                val cleaned = if (q.current?.instance == ticket) q.stop() else q.cancel(ticket)
                cleaned.remove(ticket)
            }
            fixture.delete()
        }
        Unit
    }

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
