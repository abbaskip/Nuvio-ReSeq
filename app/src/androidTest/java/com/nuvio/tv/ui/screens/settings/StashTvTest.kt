package com.nuvio.tv.ui.screens.settings

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.tv.core.playbackqueue.*
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.data.stash.*
import com.nuvio.tv.ui.theme.NuvioTheme
import fi.iki.elonen.NanoHTTPD
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class StashTvTest {
    @get:Rule val compose = createComposeRule()

    private class Fixture : NanoHTTPD("127.0.0.1", 0) {
        private val bytes = ByteBuffer.allocate(960044).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(960036).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(960000).array()
        override fun serve(session: IHTTPSession): Response {
            if (session.uri == "/graphql") return newFixedLengthResponse(Response.Status.OK, "application/json",
                """{"data":{"findScene":{"id":"1","details":"Sample summary","performers":[{"name":"Sample cast"}]}}}""")
            return newFixedLengthResponse(Response.Status.OK, "audio/wav", bytes.inputStream(), bytes.size.toLong())
        }
        fun client() = StashClient(StashConnection("http://127.0.0.1:$listeningPort"))
    }

    @Test fun selectedSceneShowsCreditsAndFocusesPlay() {
        val server = Fixture()
        server.start()
        try {
            val client = server.client()
            val page = StashPage(1, listOf(StashItem("1", "Test title", paths = StashItem.Paths(stream = "/test.wav"))))
            compose.setContent { NuvioTheme { StashBrowser(client, page, {}, {}) } }
            compose.onNodeWithText("Test title").performSemanticsAction(SemanticsActions.RequestFocus)
                .performKeyInput { pressKey(Key.DirectionCenter) }
            compose.waitUntil(15_000) { compose.onAllNodesWithText("Sample cast").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Sample summary").assertIsDisplayed()
            compose.onNodeWithText("Sample cast").assertIsDisplayed()
            compose.onNodeWithText("Play").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNode(isFocused() and hasText("Back")).performKeyInput { pressKey(Key.DirectionCenter) }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Sample summary").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("Test title").assertIsFocused()
        } finally { server.stop() }
    }

    @Test fun remoteAndDpadShareTheSameIsolatedTimeline() {
        val server = Fixture()
        server.start()
        try {
            val client = server.client()
            val visible = mutableStateOf(true)
            val overlay = AtomicReference<StashRemote?>()
            val queue = PlaybackQueue()
            val destination = ConnectDestination({ queue }, { error("Unexpected queue update") },
                { ConnectIdentity("https://account.example.test", "subject", "profile", "tv", setOf("phone")) },
                { 1000L }, object : RemotePlayer {
                    override fun overlay() = overlay.get()
                    override fun setPaused(instance: String, paused: Boolean) = false
                    override fun seek(instance: String, positionMs: Long) = false
                    override fun stop(instance: String) = false
                })
            compose.setContent { NuvioTheme {
                if (visible.value) IsolatedPlayer(client.http, client.mediaUrl("/test.wav"), remote = { player ->
                    DisposableEffect(player) {
                        val remote = StashRemote(player, {}) { visible.value = false }
                        remote.start()
                        overlay.set(remote)
                        onDispose { overlay.set(null); remote.detach() }
                    }
                }) { visible.value = false }
            } }
            compose.waitUntil(15_000) { overlay.get()?.playback?.canSeek == true }
            val session = destination.attach("phone", CONNECT_MAJOR)
            val snapshot = session.snapshot!!
            val remote = overlay.get()!!
            assertEquals("Stash", snapshot.current?.title)
            assertFalse(ConnectFrames.json.encodeToString(snapshot).contains("test.wav"))
            fun send(op: RemoteOperation, pause: Boolean? = null, position: Long? = null): RemoteSnapshot {
                val request = RemoteCommand(session = session.session!!, epoch = snapshot.epoch, id = UUID.randomUUID().toString(),
                    operation = op, revision = snapshot.queueRevision, stateRevision = snapshot.revision,
                    instance = snapshot.instance, paused = pause, positionMs = position)
                val reply = destination.command("phone", request)
                assertEquals("applied", reply.result)
                return reply.snapshot!!
            }
            assertFalse(send(RemoteOperation.SET_PAUSED, true).playback.playing)
            compose.onNodeWithContentDescription("Play").assertIsDisplayed()
            assertEquals(20000L, send(RemoteOperation.SEEK, position = 20000).playback.position)
            val controls = compose.onNode(isFocused() and hasAnyDescendant(hasContentDescription("Forward 10 seconds")))
            controls.performKeyInput { pressKey(Key.DirectionRight) }
            compose.waitUntil(5000) { remote.playback.position in 29900L..30100L }
            controls.performKeyInput { pressKey(Key.DirectionLeft) }
            compose.waitUntil(5000) { remote.playback.position in 19900L..20100L }
            assertTrue(send(RemoteOperation.SET_PAUSED, false).playback.playing)
            send(RemoteOperation.STOP)
            compose.waitUntil(5000) { overlay.get() == null }
            assertFalse(remote.setPaused(false))
            assertFalse(PlayerSessionTracker.hasOpenSession)
            assertNull(destination.observe(session.session!!, "phone").snapshot!!.current)
        } finally { server.stop() }
    }
}
