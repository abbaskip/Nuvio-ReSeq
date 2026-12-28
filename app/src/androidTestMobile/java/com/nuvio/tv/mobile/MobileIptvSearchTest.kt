package com.nuvio.tv.mobile

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.nuvio.tv.IptvStorageTestEntryPoint
import com.nuvio.tv.TvHiltTestActivity
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.tv.livetv.ondemand.OnDemandViewModel
import com.nuvio.tv.livetv.storage.FixtureXtreamServer
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import dagger.hilt.android.EntryPointAccessors
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class MobileIptvSearchTest {
    @get:Rule val compose = createAndroidComposeRule<TvHiltTestActivity>()
    private val field get() = compose.onNode(hasSetTextAction())

    private fun awaitText(text: String) {
        compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun withPlaylist(source: PlaylistSource, block: (IptvStorageTestEntryPoint) -> Unit) {
        assumeTrue(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        val graph = EntryPointAccessors.fromApplication(compose.activity.applicationContext, IptvStorageTestEntryPoint::class.java)
        val prefs = graph.livePreferences()
        assumeTrue(runBlocking { prefs.currentPlaylists().isEmpty() })
        runBlocking { prefs.updatePlaylists { it + source } }
        try {
            block(graph)
        } finally {
            runBlocking { prefs.updatePlaylists { list -> list.filterNot { it.id == source.id } } }
        }
    }

    @Test fun channelSearchKeepsEditsWhileGuideResultsChange() {
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession) = newFixedLengthResponse(Response.Status.OK, "audio/x-mpegurl",
                "#EXTM3U\n#EXTINF:-1 group-title=\"Fixture\",Local News\nhttp://127.0.0.1:$listeningPort/news.ts")
        }
        server.start()
        try {
            withPlaylist(PlaylistSource("guide-search", "Fixture", "http://127.0.0.1:${server.listeningPort}/list.m3u")) { graph ->
                graph.liveRepository().refreshAll()
                val vm = compose.runOnUiThread { ViewModelProvider(compose.activity)[LiveTvViewModel::class.java] }
                compose.setContent { MaterialTheme { MobileGuide(vm, {}, {}, {}, {}) } }
                awaitText("Local News")
                compose.onNode(hasText("Search") or hasContentDescription("Search")).performClick()
                compose.onNodeWithText("No matching channels.").assertDoesNotExist()
                field.performTextInput("Loc")
                field.performTextInput("al ")
                field.performTextInput("Ne")
                field.assert(hasText("Local Ne"))
                awaitText("Local News")
                field.performTextInput("x")
                awaitText("No matching channels.")
                field.assert(hasText("Local Nex"))
                field.performTextClearance()
                compose.onNodeWithText("No matching channels.").assertDoesNotExist()
                field.performTextInput("News")
                awaitText("Local News")
            }
        } finally {
            server.stop()
        }
    }

    @Test fun librarySearchKeepsSpacesAndSeparateQueriesAcrossModes() {
        FixtureXtreamServer().use { server ->
            withPlaylist(PlaylistSource("library-search", "Fixture library", "", importLive = false, importVod = true,
                xtreamServer = server.base, xtreamUsername = "fixture", xtreamPassword = "fixture")) {
                val vm = compose.runOnUiThread { ViewModelProvider(compose.activity)[OnDemandViewModel::class.java] }
                compose.setContent { MaterialTheme { MobileIptvLibrary({}, {}, initialSearch = "Synth", vm = vm) } }
                vm.refreshNow()
                awaitText("Fixture library")
                field.assert(hasText("Synth"))
                field.performTextReplacement("Synthetic ")
                field.performTextInput("Movie")
                field.assert(hasText("Synthetic Movie"))
                awaitText("Fixture library")
                compose.onAllNodesWithText("Movies").onFirst().performClick()
                field.performTextInput("Synthetic")
                field.performTextInput(" ")
                field.assert(hasText("Synthetic "))
                field.performTextInput("Mov")
                field.assert(hasText("Synthetic Mov"))
                compose.waitUntil(10_000) { vm.ui.value.query == "Synthetic Mov" && vm.ui.value.items.isNotEmpty() }
                compose.onNodeWithText("Search all").performClick()
                field.assert(hasText("Synthetic Movie"))
                field.performTextClearance()
                awaitText("Search by movie or series title.")
            }
        }
    }
}
