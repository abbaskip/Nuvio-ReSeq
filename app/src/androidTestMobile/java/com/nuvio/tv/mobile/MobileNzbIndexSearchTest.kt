package com.nuvio.tv.mobile

import android.content.ContextWrapper
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nuvio.tv.R
import com.nuvio.tv.core.usenet.*
import com.nuvio.tv.ui.screens.search.NzbIndexSearchViewModel
import fi.iki.elonen.NanoHTTPD
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MobileNzbIndexSearchTest {
    @get:Rule val compose = createAndroidComposeRule<MobileActivity>()

    @Test fun shortcutUsesCurrentTextAndKeepsFilenameSearchSeparate() {
        var iptvQuery: String? = null
        val activity = compose.activity
        val context = object : ContextWrapper(activity.applicationContext) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("test_nzbindex_$name", mode)
        }
        val sources = UsenetSourceSettings(context) { activity.profileManager }
        val config = UsenetSourceConfiguration(firstUseAccepted = true, nzbIndexEnabled = true,
            providers = listOf(UsenetProvider(name = "Test", host = "news.test")))
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                val name = when (session.parameters["q"]?.singleOrNull()) {
                    "A" -> "First.mkv"
                    "Second.mkv" -> "Second.1080p.mkv"
                    else -> return newFixedLengthResponse("""{"data":{"content":[]}}""")
                }
                return newFixedLengthResponse("""{"data":{"content":[{"id":"1","name":"$name"}]}}""")
            }
        }
        server.start()
        try {
            sources.clearAllProfiles()
            val index = NzbIndex(NzbIndexClient("http://127.0.0.1:${server.listeningPort}/api/".toHttpUrl(), 0))
            lateinit var model: NzbIndexSearchViewModel
            compose.activityRule.scenario.onActivity {
                it.setContent {
                    val catalog: MobileCatalogViewModel = hiltViewModel()
                    model = viewModel(key = "test-index") {
                        NzbIndexSearchViewModel(sources, UsenetSettings(context), index, context, activity.profileManager, MobileOfflineMedia(context))
                    }
                    MaterialTheme {
                        Box(Modifier.widthIn(max = 360.dp)) {
                            MobileSearch(catalog.layout, { _, _, _ -> }, {}, {}, { _, _ -> }, onIptvSearch = { iptvQuery = it }, nzbIndex = model)
                        }
                    }
                }
            }
            compose.onNodeWithText(NzbIndex.NAME).assertDoesNotExist()
            sources.update(config)
            compose.waitUntil(5000) { model.enabled.value }
            compose.onNode(hasSetTextAction()).performTextInput("A")
            compose.onNodeWithText(NzbIndex.NAME).assertIsDisplayed().performTouchInput { click() }
            compose.waitUntil(5000) { model.results.isNotEmpty() }
            compose.onNodeWithText("First.mkv").assertIsDisplayed().assertHasClickAction()
            val field = compose.onNodeWithText(context.getString(R.string.nzbindex_search_hint))
            field.performTextReplacement("Second.mkv")
            field.performImeAction()
            compose.waitUntil(5000) { model.results.firstOrNull()?.title == "Second.1080p.mkv" }
            compose.onNodeWithText("Second.1080p.mkv").assertIsDisplayed().assertHasClickAction()
            sources.update(config.copy(nzbIndexEnabled = false))
            compose.waitUntil(5000) { !model.enabled.value }
            compose.onNodeWithText(NzbIndex.NAME).assertDoesNotExist()
            compose.onNode(hasSetTextAction()).assert(hasText("A"))
            assertEquals("", model.query)
            compose.onNodeWithText("Search IPTV").performTouchInput { click() }
            compose.runOnIdle { assertEquals("A", iptvQuery) }
        } finally {
            server.stop()
            sources.clearAllProfiles()
        }
    }
}
