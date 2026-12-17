package com.nuvio.tv.mobile

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.data.stash.*
import com.nuvio.tv.ui.screens.addon.*
import com.nuvio.tv.ui.screens.settings.StashBrowser
import com.nuvio.tv.ui.theme.LocalTouchSettings
import com.nuvio.tv.ui.theme.NuvioTheme
import fi.iki.elonen.NanoHTTPD
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MobileLibraryTouchTest {
    @get:Rule val compose = createAndroidComposeRule<MobileActivity>()

    private fun screen(touchLibrary: Boolean = false, content: @Composable () -> Unit) {
        // Compose's injected gestures alone don't switch a keyboard-first device to touch mode.
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                NuvioTheme {
                    MaterialTheme(colorScheme = mobileColorScheme(NuvioTheme.colors)) {
                        if (touchLibrary) CompositionLocalProvider(LocalTouchSettings provides true) { content() }
                        else content()
                    }
                }
            }
        }
    }

    private fun tap(text: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text).assertIsDisplayed().performTouchInput { click() }
        compose.waitForIdle()
    }

    @Test fun mediaServerSettingsOpenStashConnection() {
        screen { MobileSettings(false, {}) }
        compose.onNodeWithText("Media servers").performScrollTo().performTouchInput { click() }
        tap("Connect to Stash")
        tap("API key")
        compose.onNodeWithText("From Stash settings under Security").assertExists()
    }

    @Test fun catalogSettingsOpenPrivatePinGate() {
        screen { MobileSettings(false, {}) }
        compose.onNodeWithText("Catalog sources").performScrollTo().performTouchInput { click() }
        tap("Private Home")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Erase").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("1").assertIsDisplayed()
    }

    private class Library : NanoHTTPD("127.0.0.1", 0) {
        private val bytes = ByteBuffer.allocate(960044).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(960036).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(960000).array()
        override fun serve(session: IHTTPSession): Response {
            val json = when (session.uri) {
                "/graphql" -> """{"data":{"findScene":{"id":"one","details":"Example plot","performers":[{"name":"Example cast"}]}}}"""
                "/manifest.json" -> """{"id":"test","name":"Local library","version":"1","resources":["stream","player"],"catalogs":[{"id":"top","type":"movie","name":"Test row"}]}"""
                "/catalog/movie/top.json" -> """{"metas":[{"id":"one","type":"movie","name":"Sample clip"}]}"""
                "/stream/movie/one.json" -> """{"streams":[{"name":"Play sample","url":"http://127.0.0.1:$listeningPort/sample.wav"}]}"""
                "/sample.wav" -> return newFixedLengthResponse(Response.Status.OK, "audio/wav", bytes.inputStream(), bytes.size.toLong())
                else -> "{}"
            }
            return newFixedLengthResponse(Response.Status.OK, "application/json", json)
        }
    }

    private fun verifyControls() {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithContentDescription("Forward 10 seconds").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(PlayerSessionTracker.hasOpenSession)
        compose.onNodeWithContentDescription("Pause").performTouchInput { click() }
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
        compose.onNodeWithContentDescription("Forward 10 seconds").performTouchInput { click() }
        compose.waitUntil(5000) { compose.onAllNodesWithText("0:1", substring = true).fetchSemanticsNodes().isNotEmpty() }
        val slider = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress)
        compose.waitUntil(5000) { compose.onAllNodes(slider).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(slider).assertIsDisplayed().performTouchInput { click(center) }
        // The thumb position can round down to the previous second at some densities.
        compose.waitUntil(5000) {
            compose.onAllNodes(hasText("0:30") or hasText("0:29")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(slider).performTouchInput {
            swipe(center, center.copy(x = width * .75f), durationMillis = 350)
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("0:4", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Play").performTouchInput { click() }
        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
        compose.onNode(hasContentDescription("Back") and hasAnyAncestor(
            hasAnyDescendant(hasContentDescription("Forward 10 seconds"))
        )).performTouchInput { click() }
        compose.waitUntil(5000) { !PlayerSessionTracker.hasOpenSession }
    }

    @Test fun stashTouchOpensDetailsPlaysAndReturns() {
        val server = Library()
        server.start()
        try {
            val client = StashClient(StashConnection("http://127.0.0.1:" + server.listeningPort))
            val page = StashPage(1, listOf(StashItem("one", "Sample scene", paths = StashItem.Paths(stream = "/sample.wav"))))
            screen(touchLibrary = true) { StashBrowser(client, page, {}, {}) }
            tap("Sample scene")
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Example cast").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Example plot").assertExists()
            tap("Play")
            verifyControls()
            tap("Back")
            compose.onNodeWithText("Sample scene").assertIsDisplayed()
        } finally { server.stop() }
    }

    @Test fun privatePinTouchOpensCatalogueAndLocksAfterPlayback() {
        val server = Library()
        server.start()
        try {
            var session by mutableStateOf<PrivateSession?>(null)
            screen(touchLibrary = true) {
                PrivateWindow({ session = null }) {
                    val current = session
                    if (current == null) {
                        PrivateGate(null, { false }, { pin, create ->
                            check(create && pin == "1234")
                            listOf("http://127.0.0.1:" + server.listeningPort)
                        }, {}, { session = it })
                    } else PrivateBrowser(current, { session = null }) { _, _ -> error("Unexpected edit") }
                }
            }
            repeat(2) { for (digit in 1..4) tap(digit.toString()) }
            tap("Sample clip")
            tap("Play sample")
            verifyControls()
            tap("Back")
            tap("Lock and exit")
            compose.waitUntil(5000) { session == null }
        } finally { server.stop() }
    }
}
