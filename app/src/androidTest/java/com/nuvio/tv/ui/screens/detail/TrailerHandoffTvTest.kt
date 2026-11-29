package com.nuvio.tv.ui.screens.detail

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.semantics.SemanticsActions
import android.view.KeyEvent
import androidx.navigation.compose.rememberNavController
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.TvHiltTestActivity
import com.nuvio.tv.core.player.BackgroundTrailerController
import com.nuvio.tv.core.player.BackgroundTrailerRequest
import com.nuvio.tv.core.player.LocalTrailerPlayerPool
import com.nuvio.tv.core.player.TrailerPlayerPool
import com.nuvio.tv.livetv.ondemand.OnDemandPlayerEntryPoint
import com.nuvio.tv.livetv.storage.SyntheticVideo
import com.nuvio.tv.ui.components.BackgroundTrailerLayer
import com.nuvio.tv.ui.components.TrailerPlayer
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.navigation.DetailChildHost
import com.nuvio.tv.ui.navigation.LocalDetailChildClosedEpoch
import com.nuvio.tv.ui.navigation.LocalDetailChildOverlayVisible
import com.nuvio.tv.ui.navigation.navigateNestedDetail
import dagger.hilt.android.EntryPointAccessors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class TrailerHandoffTvTest {
    @get:Rule val compose = createAndroidComposeRule<TvHiltTestActivity>()

    @Test fun backFromMoreLikeThisRestoresTheSelectedPoster() {
        val movies = listOf("First", "Second").map { name ->
            MetaPreview(id = "fixture-$name", type = ContentType.MOVIE, name = name,
                poster = null, posterShape = PosterShape.LANDSCAPE, background = null, logo = null,
                description = null, releaseInfo = null, imdbRating = null, genres = emptyList())
        }
        val restoreId = mutableStateOf<String?>(null)
        val overlayVisible = java.util.concurrent.atomic.AtomicBoolean()
        compose.setContent {
            NuvioTheme {
                DetailChildHost(rememberNavController()) { nav ->
                    val overlay = LocalDetailChildOverlayVisible.current
                    val epoch = LocalDetailChildClosedEpoch.current
                    SideEffect { overlayVisible.set(overlay) }
                    MoreLikeThisSection(
                        items = movies, listState = rememberLazyListState(),
                        restoreItemId = restoreId.value.takeUnless { overlay },
                        restoreFocusToken = epoch,
                        onItemClick = {
                            restoreId.value = it.id
                            nav.navigateNestedDetail(it.id, "movie", "http://127.0.0.1:1")
                        }
                    )
                }
            }
        }
        val remote = InstrumentationRegistry.getInstrumentation()
        remote.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
        val secondPoster = compose.onNodeWithContentDescription("Second")
        secondPoster.performSemanticsAction(SemanticsActions.RequestFocus)
        secondPoster.assertIsFocused()
        remote.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil("The selected poster opens nested Details", 10000) { overlayVisible.get() }
        remote.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil("Back closes nested Details", 10000) { !overlayVisible.get() }
        secondPoster.assertIsFocused()
    }

    private fun withClip(test: (TrailerPlayerPool, String, AtomicInteger) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clip = SyntheticVideo.create(context.cacheDir)
        val graph = EntryPointAccessors.fromApplication(context, OnDemandPlayerEntryPoint::class.java)
        val pool = TrailerPlayerPool(
            context, graph.playerSettingsDataStore(), graph.trailerSettingsDataStore(),
            graph.liveTvPlaybackController(), graph.youTubeExtractor()
        )
        val transitions = AtomicInteger()
        try {
            compose.runOnIdle {
                pool.acquire()!!.addListener(object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (mediaItem != null) transitions.incrementAndGet()
                    }
                })
            }
            test(pool, android.net.Uri.fromFile(clip).toString(), transitions)
        } finally {
            compose.runOnUiThread { pool.release() }
            clip.delete()
        }
    }

    @Test fun homeCanDisposeBeforeDetailsWithoutRestartingTheVideo() {
        withClip { pool, url, transitions ->
            val controller = BackgroundTrailerController()
            compose.runOnIdle {
                controller.update("home", BackgroundTrailerRequest(url, null, muted = true))
            }
            compose.setContent {
                NuvioTheme {
                    CompositionLocalProvider(LocalTrailerPlayerPool provides pool) {
                        BackgroundTrailerLayer(controller)
                    }
                }
            }
            compose.waitUntil(15000) {
                compose.runOnUiThread { controller.isRendering(url) && pool.acquire()!!.currentPosition >= 350 }
            }
            val position = compose.runOnIdle {
                val playing = pool.acquire()!!.currentPosition
                assertTrue(controller.beginTransfer("title", url, null, null))
                controller.release("home")
                assertNull(controller.pendingTransfer("different title"))
                assertEquals(url, controller.pendingTransfer("title")?.videoUrl)
                playing
            }
            compose.runOnIdle {
                controller.update("details", BackgroundTrailerRequest(url, null, muted = true))
                assertNull(controller.pendingTransfer("title"))
                assertTrue(controller.isRenderingFor("details"))
            }
            compose.waitUntil(5000) {
                compose.runOnUiThread { pool.acquire()!!.currentPosition >= position + 250 }
            }
            assertEquals(1, transitions.get())
            compose.runOnIdle { controller.release("details"); assertNull(controller.activeRequest) }
        }
    }

    @Test fun switchingToAnotherTitleAndBackRendersEachClipOnTheRetainedPlayer() {
        withClip { pool, first, transitions ->
            val original = java.io.File(requireNotNull(android.net.Uri.parse(first).path))
            val other = java.io.File.createTempFile("second-title", ".mp4", original.parentFile)
            try {
                original.copyTo(other, overwrite = true)
                val second = android.net.Uri.fromFile(other).toString()
                val selected = mutableStateOf(first)
                compose.setContent {
                    Box(Modifier.fillMaxSize().background(Color.Magenta)) {
                        TrailerPlayer(selected.value, isPlaying = true, muted = true, onEnded = {},
                            trailerPlayerPool = pool, modifier = Modifier.fillMaxSize())
                    }
                }
                for ((index, url) in listOf(first, second, first).withIndex()) {
                    compose.runOnIdle { selected.value = url }
                    compose.waitUntil(15_000) {
                        compose.runOnUiThread {
                            val player = pool.acquire()!!
                            player.currentMediaItem?.localConfiguration?.uri.toString() == url &&
                                transitions.get() >= index + 1 && player.currentPosition >= 500
                        }
                    }
                    // The player can advance behind a transparent view. Check the displayed frame.
                    compose.waitUntil(5_000) {
                        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                        try {
                            val pixel = shot.getPixel(shot.width / 2, shot.height / 2)
                            val red = android.graphics.Color.red(pixel)
                            val green = android.graphics.Color.green(pixel)
                            green > 16 && kotlin.math.abs(red - green) < 15
                        } finally {
                            shot.recycle()
                        }
                    }
                }
            } finally {
                other.delete()
            }
        }
    }

    @Test fun focusedPosterTransfersItsPlayingClipToAnotherPlayerView() {
        withClip { pool, url, transitions ->
            val owner = mutableStateOf("poster")
            compose.setContent {
                NuvioTheme {
                    key(owner.value) {
                        TrailerPlayer(url, isPlaying = true, muted = true, onEnded = {}, trailerPlayerPool = pool)
                    }
                }
            }
            compose.waitUntil(15_000) {
                compose.runOnUiThread { pool.acquire()!!.currentPosition >= 350 }
            }
            val sourcePosition = compose.runOnIdle {
                val position = pool.acquire()!!.currentPosition
                assertTrue(pool.beginHandoff("title", url, null, null))
                owner.value = "details"
                position
            }
            compose.waitUntil(5_000) {
                compose.runOnUiThread {
                    pool.peekHandoff("title") == null && pool.acquire()!!.currentPosition >= sourcePosition + 250
                }
            }
            assertEquals(1, transitions.get())
        }
    }
}
