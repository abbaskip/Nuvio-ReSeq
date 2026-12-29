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
import com.nuvio.tv.ui.screens.search.UsenetSearchViewModel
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
                if (session.uri == "/newznab") {
                    return when (session.parameters["t"]?.singleOrNull()) {
                        "caps" -> newFixedLengthResponse("""<caps><searching><search available="yes" supportedParams="q"/></searching></caps>""")
                        else -> newFixedLengthResponse("""<rss><channel><item><title>Indexer.Film.1080p</title><link>/get</link></item></channel></rss>""")
                    }
                }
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
            lateinit var model: UsenetSearchViewModel
            compose.activityRule.scenario.onActivity {
                it.setContent {
                    val catalog: MobileCatalogViewModel = hiltViewModel()
                    model = viewModel(key = "test-index") {
                        val client = NewznabClient(SharedPreferencesNewznabStateStorage(context))
                        UsenetSearchViewModel(sources, UsenetSettings(context), DirectUsenetSearch(index, client),
                            context, activity.profileManager, MobileOfflineMedia(context))
                    }
                    MaterialTheme {
                        Box(Modifier.widthIn(max = 360.dp)) {
                            MobileSearch(catalog.layout, { _, _, _ -> }, {}, {}, { _, _, _ -> }, onIptvSearch = { iptvQuery = it }, usenetSearch = model)
                        }
                    }
                }
            }
            compose.onNodeWithText(context.getString(R.string.search_usenet)).assertDoesNotExist()
            sources.update(config)
            compose.waitUntil(5000) { model.enabled.value }
            compose.onNode(hasSetTextAction()).performTextInput("A")
            compose.onNodeWithText(context.getString(R.string.search_usenet)).assertIsDisplayed().performTouchInput { click() }
            compose.waitUntil(5000) { model.results.isNotEmpty() }
            compose.onNodeWithText("First.mkv").assertIsDisplayed().assertHasClickAction()
            val field = compose.onNodeWithText(context.getString(R.string.nzbindex_search_hint))
            field.performTextReplacement("Second.mkv")
            field.performImeAction()
            compose.waitUntil(5000) { model.results.firstOrNull()?.title == "Second.1080p.mkv" }
            compose.onNodeWithText("Second.1080p.mkv").assertIsDisplayed().assertHasClickAction()
            compose.onNodeWithText("Second.1080p.mkv").performTouchInput { longClick() }
            val download = hasText(context.getString(R.string.network_download_label)) and hasClickAction()
            compose.onNode(download).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.action_cancel)).performClick()
            val other = UsenetIndexer(name = "Test index", apiUrl = "http://127.0.0.1:${server.listeningPort}/newznab")
            sources.update(config.copy(enabled = true, indexers = listOf(other)))
            compose.waitUntil(5000) { model.indexers.size == 2 && !model.visible }
            compose.onNodeWithText(context.getString(R.string.search_usenet)).performTouchInput { click() }
            compose.onNodeWithText(context.getString(R.string.usenet_all_indexers)).assertIsSelected()
            compose.onNodeWithText("Test index").performScrollTo().performTouchInput { click() }
            compose.onNodeWithText("Test index").assertIsSelected()
            compose.onNodeWithText(context.getString(R.string.nzbindex_search_hint)).performImeAction()
            compose.waitUntil(5000) { model.results.singleOrNull()?.title == "Indexer.Film.1080p" }
            compose.onNodeWithText("Indexer.Film.1080p").performTouchInput { longClick() }
            compose.onNode(download).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.action_cancel)).performClick()
            sources.update(config.copy(nzbIndexEnabled = false))
            compose.waitUntil(5000) { !model.enabled.value }
            compose.onNodeWithText(context.getString(R.string.search_usenet)).assertDoesNotExist()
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
