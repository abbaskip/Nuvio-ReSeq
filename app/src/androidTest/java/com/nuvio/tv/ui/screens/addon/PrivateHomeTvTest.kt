package com.nuvio.tv.ui.screens.addon

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.profile.ProfileCipher
import com.nuvio.tv.core.usenet.*
import com.nuvio.tv.data.privatehome.PrivateAddonClient
import com.nuvio.tv.data.privatehome.PrivateUsenet
import fi.iki.elonen.NanoHTTPD
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlin.concurrent.thread
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PrivateHomeTvTest {
    @get:Rule val compose = createComposeRule()

    @Test fun backFromNzbIndexPlaybackKeepsScrolledResultAndRemoteFocus() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val clip = instrumentation.context.assets.open("thumbnail-test.mp4").use { it.readBytes() }
        // Serve the test clip as a single yEnc article on the emulator.
        val article = buildString {
            append("=ybegin line=128 size=${clip.size} name=Film.mp4\r\n")
            for (chunk in clip.asList().chunked(64)) {
                for (byte in chunk) {
                    val value = (byte.toInt() + 42) and 255
                    if (value in listOf(0, 10, 13, 46, 61)) append('=').append((value + 64).toChar())
                    else append(value.toChar())
                }
                append("\r\n")
            }
            append("=yend size=${clip.size}\r\n.\r\n")
        }.toByteArray(Charsets.ISO_8859_1)
        val news = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            val socket = try { news.accept() } catch (_: java.net.SocketException) { return@thread }
            socket.use {
                val output = it.getOutputStream()
                output.write("200 ready\r\n".toByteArray())
                if (it.getInputStream().bufferedReader().readLine() == "BODY <clip@fixture>") {
                    output.write("222 article\r\n".toByteArray())
                    output.write(article)
                }
            }
        }
        val posts = (1..30).joinToString(",") { """{"id":"$it","name":"Film-$it.mp4","fileCount":1}""" }
        val source = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response = newFixedLengthResponse(when (session.uri) {
                "/search" -> """{"data":{"content":[$posts]}}"""
                "/download/12.nzb" -> """<nzb><file subject='"Film.mp4" yEnc'><segments><segment bytes="${article.size}" number="1">clip@fixture</segment></segments></file></nzb>"""
                else -> ""
            })
        }
        val client = PrivateAddonClient()
        source.start()
        try {
            val provider = UsenetProvider(host = "127.0.0.1", port = news.localPort, tls = false, connections = 1)
            val config = UsenetSourceConfiguration(nzbIndexEnabled = true, providers = listOf(provider))
            val index = NzbIndex(NzbIndexClient("http://127.0.0.1:${source.listeningPort}/".toHttpUrl(), 0))
            val usenet = PrivateUsenet(config, UsenetConfiguration(allowPrivateNetwork = true),
                NewznabClient(object : NewznabStateStorage {
                    override fun load(): String? = null
                    override fun save(value: String) = Unit
                }), index)
            compose.setContent {
                NuvioTheme { PrivateUsenetDialog(client, usenet, "Film", null, null) {} }
            }
            fun press(key: Key) {
                compose.onNode(isFocused()).performKeyInput { pressKey(key) }
                compose.waitForIdle()
            }
            compose.onNode(hasText("Search Usenet") and hasClickAction()).assertIsFocused()
            press(Key.DirectionCenter)
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("Film-1.mp4") and isFocused()).fetchSemanticsNodes().isNotEmpty()
            }
            repeat(11) { press(Key.DirectionDown) }
            val row = compose.onNodeWithText("Film-12.mp4").assertIsFocused()
            val top = row.fetchSemanticsNode().boundsInRoot.top
            press(Key.DirectionCenter)
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription("Pause").fetchSemanticsNodes().isNotEmpty()
            }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.waitUntil(5_000) { !PlayerSessionTracker.hasOpenSession }
            assertEquals(top, row.assertIsFocused().fetchSemanticsNode().boundsInRoot.top, 1f)
            press(Key.DirectionDown)
            compose.onNodeWithText("Film-13.mp4").assertIsFocused()
        } finally {
            client.close()
            source.stop()
            news.close()
        }
    }

    @Test fun protectedValueCannotBeOpenedAsAnotherProfile() {
        val cipher = ProfileCipher("com.nuvio.tv.privatehome.instrumentation")
        val encrypted = cipher.encrypt(1, "sample-source")
        assertFalse(encrypted.contains("sample-source"))
        assertEquals("sample-source", cipher.decrypt(1, encrypted))
        assertTrue(runCatching { cipher.decrypt(2, encrypted) }.isFailure)
    }

    @Test fun localCataloguePlaysInAnIsolatedSessionAndClosesWithoutEvents() {
        val paths = CopyOnWriteArrayList<String>()
        val source = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                paths.add(session.uri)
                val json = when (session.uri) {
                    "/manifest.json" -> """{"id":"test","name":"Fixture","version":"1","resources":["stream","player"],"catalogs":[{"id":"top","type":"movie","name":"Test row"}]}"""
                    "/catalog/movie/top.json" -> """{"metas":[{"id":"one","type":"movie","name":"Sample clip"}]}"""
                    "/stream/movie/one.json" -> """{"streams":[{"name":"Play sample","url":"http://127.0.0.1:$listeningPort/silence.wav"}]}"""
                    "/silence.wav" -> {
                        val wav = ByteBuffer.allocate(960044).order(ByteOrder.LITTLE_ENDIAN)
                            .put("RIFF".toByteArray()).putInt(960036).put("WAVEfmt ".toByteArray())
                            .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000)
                            .putShort(2).putShort(16).put("data".toByteArray()).putInt(960000).array()
                        return newFixedLengthResponse(Response.Status.OK, "audio/wav", wav.inputStream(), wav.size.toLong())
                    }
                    else -> "{}"
                }
                return newFixedLengthResponse(Response.Status.OK, "application/json", json)
            }
        }
        source.start()
        try {
            val visible = mutableStateOf(true)
            val session = PrivateSession("1111", listOf("http://127.0.0.1:${source.listeningPort}"))
            compose.setContent {
                NuvioTheme {
                    if (visible.value) PrivateWindow({ visible.value = false }) {
                        PrivateBrowser(session, { visible.value = false }) { _, _ -> error("Unexpected edit") }
                    }
                }
            }
            fun choose(label: String) {
                compose.waitUntil(30_000) {
                    compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
                }
                val target = compose.onNodeWithText(label)
                target.performSemanticsAction(SemanticsActions.RequestFocus)
                target.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
                compose.waitForIdle()
            }
            choose("Sample clip")
            choose("Play sample")
            compose.waitUntil(15_000) { "/silence.wav" in paths }
            assertTrue(PlayerSessionTracker.hasOpenSession)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("Forward 10 seconds").fetchSemanticsNodes().isNotEmpty()
            }
            // Each nested TV dialog retains its own focus. Target the player's window.
            val controls = compose.onNode(isFocused() and hasAnyDescendant(hasContentDescription("Forward 10 seconds")))
            compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
            controls.performKeyInput { pressKey(Key.DirectionCenter) }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithContentDescription("Play").fetchSemanticsNodes().isNotEmpty()
            }
            controls.performKeyInput { pressKey(Key.DirectionRight) }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("0:1", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            controls.performKeyInput {
                pressKey(Key.DirectionUp)
                pressKey(Key.DirectionRight)
                pressKey(Key.DirectionRight)
            }
            compose.onNodeWithText("OK Apply").assertIsDisplayed()
            compose.onNodeWithText("0:3", substring = true).assertIsDisplayed()
            controls.performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("OK Apply").assertDoesNotExist()
            compose.onNodeWithContentDescription("Play").assertIsDisplayed()
            controls.performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
            assertFalse(PlayerSessionTracker.hasOpenSession)
            assertEquals(listOf("/manifest.json", "/catalog/movie/top.json", "/stream/movie/one.json", "/silence.wav"),
                paths.distinct())
        } finally {
            source.stop()
        }
    }

    @Test fun onlySelectedEpisodeSearchesWhileAddonIsStillLoading() {
        val queries = CopyOnWriteArrayList<String>()
        val releaseStream = java.util.concurrent.CountDownLatch(1)
        val source = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                val data = when (session.uri) {
                    "/manifest.json" -> """{"id":"test","name":"Fixture","version":"1","resources":["meta","stream"],"catalogs":[{"id":"top","type":"series","name":"Test row"}]}"""
                    "/catalog/series/top.json" -> """{"metas":[{"id":"one","type":"series","name":"Sample show"}]}"""
                    "/meta/series/one.json" -> """{"meta":{"id":"one","type":"series","name":"Sample show","videos":[{"id":"a","title":"First"},{"id":"b","title":"Second","season":1,"episode":2}]}}"""
                    "/stream/series/b.json" -> {
                        releaseStream.await(25, java.util.concurrent.TimeUnit.SECONDS)
                        """{"streams":[{"name":"Play sample","url":"http://127.0.0.1:$listeningPort/sample"}]}"""
                    }
                    "/api" -> if (session.parameters["t"]?.firstOrNull() == "caps") {
                        """<caps><searching><search available="yes" supportedParams="q"/></searching></caps>"""
                    } else {
                        queries.add(session.parameters["q"]?.firstOrNull().orEmpty())
                        """<rss><channel><item><title>Sample.Show.S01E02.1080p</title><enclosure type="application/x-nzb" url="http://127.0.0.1:$listeningPort/get?id=1" length="100"/></item></channel></rss>"""
                    }
                    else -> "{}"
                }
                return newFixedLengthResponse(data)
            }
        }
        source.start()
        try {
            val base = "http://127.0.0.1:${source.listeningPort}"
            val session = PrivateSession("1111", listOf(base))
            val indexer = UsenetIndexer(name = "Lab", apiUrl = "$base/api", apiKey = "sample")
            val config = UsenetSourceConfiguration(enabled = true, providers = listOf(UsenetProvider()), indexers = listOf(indexer))
            val usenet = PrivateUsenet(config, UsenetConfiguration(), NewznabClient(object : NewznabStateStorage {
                override fun load(): String? = null
                override fun save(value: String) = Unit
            }))
            compose.setContent {
                NuvioTheme { PrivateWindow({}) { PrivateBrowser(session, {}, usenet) { _, _ -> error("Edit") } } }
            }
            fun find(label: String): SemanticsNodeInteraction {
                try {
                    compose.waitUntil(15_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
                } catch (e: ComposeTimeoutException) {
                    throw AssertionError("Missing $label, queries $queries, roots " +
                        compose.onAllNodes(isRoot()).printToString(), e)
                }
                return compose.onNodeWithText(label)
            }
            fun select(target: SemanticsNodeInteraction) {
                target.performSemanticsAction(SemanticsActions.RequestFocus)
                target.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
                compose.waitForIdle()
            }
            select(find("Sample show"))
            val second = find("Second")
            assertTrue(queries.isEmpty())
            select(second)
            find("Lab · Sample.Show.S01E02.1080p").assertIsDisplayed()
            releaseStream.countDown()
            find("Play sample").assertIsDisplayed()
            assertEquals(listOf("Sample show S01E02"), queries.toList())
        } finally {
            releaseStream.countDown()
            source.stop()
        }
    }

    @Test fun remoteMustConfirmNewPinBeforeOpeningAndCanLockAgain() {
        var authentications = 0
        compose.setContent {
            NuvioTheme {
                var session by remember { mutableStateOf<PrivateSession?>(null) }
                val close = { session = null }
                PrivateWindow(close) {
                    val current = session
                    if (current == null) {
                        PrivateGate(
                            moving = null,
                            configured = { authentications != 0 },
                            authenticate = { pin, create ->
                                assertEquals("1111", pin)
                                assertTrue(create)
                                authentications++
                                emptyList()
                            },
                            close = close,
                            open = { session = it }
                        )
                    } else {
                        PrivateBrowser(current, close) { _, _ -> error("Unexpected edit") }
                    }
                }
            }
        }
        fun press(key: Key) {
            compose.onNode(isFocused()).performKeyInput { pressKey(key) }
            compose.waitForIdle()
        }
        compose.onNodeWithText("1").assertIsFocused()
        repeat(4) { press(Key.DirectionCenter) }
        compose.onNodeWithText("Enter the same PIN again").assertIsDisplayed()
        assertEquals(0, authentications)
        repeat(4) { press(Key.DirectionCenter) }
        compose.onNodeWithText("Add privately").assertIsFocused()
        press(Key.DirectionRight)
        compose.onNodeWithText("Lock and exit").assertIsFocused()
        press(Key.DirectionCenter)
        compose.onNodeWithText("Enter your Private Home PIN").assertIsDisplayed()
        compose.onNodeWithText("Add privately").assertDoesNotExist()
        assertEquals(1, authentications)
    }
}
