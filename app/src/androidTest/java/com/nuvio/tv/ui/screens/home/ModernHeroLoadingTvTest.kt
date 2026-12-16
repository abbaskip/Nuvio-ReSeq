package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.asStable
import fi.iki.elonen.NanoHTTPD
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModernHeroLoadingTvTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changingFocusShowsTheNewTitleAndDetailsWhileLogoIsStillLoading() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                started.countDown()
                release.await(10, TimeUnit.SECONDS)
                return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
            }
        }
        server.start()
        try {
            val first = HeroPreview("First title", null, "First description", "Movie", yearText = "2026",
                imdbText = null, genres = emptyList<String>().asStable(), poster = null, backdrop = null, imageUrl = null)
            val preview = mutableStateOf(first)
            compose.setContent {
                NuvioTheme {
                    HeroTitleBlock({ preview.value }, portraitMode = true, showImdbRatings = false)
                }
            }
            compose.onNodeWithText("First title").assertIsDisplayed()
            compose.runOnIdle {
                preview.value = first.copy(title = "Next title", description = "Next description",
                    logo = "http://127.0.0.1:${server.listeningPort}/slow-logo")
            }
            // Drive Compose frames so the new painter can enter composition.
            compose.waitUntil(5_000) { started.count == 0L }
            compose.onNodeWithText("Next title").assertIsDisplayed()
            compose.onNodeWithText("Next description").assertIsDisplayed()
            compose.onNodeWithText("First title").assertDoesNotExist()
        } finally {
            release.countDown()
            server.stop()
        }
    }
}
