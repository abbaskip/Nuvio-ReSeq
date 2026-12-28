package com.nuvio.tv.ui.screens.search

import android.content.ContextWrapper
import android.view.KeyEvent
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.IptvStorageTestEntryPoint
import com.nuvio.tv.core.usenet.*
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import fi.iki.elonen.NanoHTTPD
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NzbIndexSearchTvTest {
    @get:Rule val compose = createComposeRule()

    @Test fun backFromPlayerRestoresDirectSearchViewportAndFocus() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext
        val context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("test_direct_nzbindex_$name", mode)
        }
        val profiles = EntryPointAccessors.fromApplication(app, IptvStorageTestEntryPoint::class.java).profileManager()
        val sources = UsenetSourceSettings(context) { profiles }
        val posts = (1..30).joinToString(",") { """{"id":"$it","name":"Film-$it.mp4","fileCount":1}""" }
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession) = newFixedLengthResponse("""{"data":{"content":[$posts]}}""")
        }
        server.start()
        try {
            sources.update(UsenetSourceConfiguration(firstUseAccepted = true, nzbIndexEnabled = true,
                providers = listOf(UsenetProvider(name = "Test", host = "news.test"))))
            val index = NzbIndex(NzbIndexClient("http://127.0.0.1:${server.listeningPort}/".toHttpUrl(), 0))
            lateinit var model: NzbIndexSearchViewModel
            compose.setContent {
                NuvioTheme {
                    val nav = rememberNavController()
                    NavHost(nav, startDestination = "search") {
                        composable("search") {
                            model = viewModel { NzbIndexSearchViewModel(sources, UsenetSettings(context), index, context, profiles, com.nuvio.tv.mobile.MobileOfflineMedia(context)) }
                            if (model.visible) {
                                NzbIndexSearchDialog(model, onOpen = { nav.navigate("player/${it.releaseGuid}") }, model::close)
                            }
                        }
                        composable("player/{id}") { BasicText("Playing ${it.arguments?.getString("id")}") }
                    }
                }
            }
            fun waitFor(matcher: SemanticsMatcher) = compose.waitUntil(10_000) {
                compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
            }
            fun press(key: Key) {
                compose.onNode(isFocused()).performKeyInput { pressKey(key) }
                compose.waitForIdle()
            }
            compose.waitUntil(5_000) { model.enabled.value }
            compose.runOnIdle { model.open("Film") }
            waitFor(hasText("Film-1.mp4") and isFocused())
            repeat(11) { press(Key.DirectionDown) }
            val row = compose.onNodeWithText("Film-12.mp4").assertIsFocused()
            val top = row.fetchSemanticsNode().boundsInRoot.top
            press(Key.DirectionCenter)
            waitFor(hasText("Playing 12"))
            compose.onNodeWithText("Film-12.mp4").assertDoesNotExist()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            waitFor(hasText("Film-12.mp4") and isFocused())
            assertEquals(top, row.fetchSemanticsNode().boundsInRoot.top, 1f)
            press(Key.DirectionDown)
            compose.onNodeWithText("Film-13.mp4").assertIsFocused()

            compose.runOnIdle { model.submit() }
            waitFor(hasText("Film-1.mp4") and isFocused())
        } finally {
            server.stop()
            sources.clearAllProfiles()
        }
    }
}
