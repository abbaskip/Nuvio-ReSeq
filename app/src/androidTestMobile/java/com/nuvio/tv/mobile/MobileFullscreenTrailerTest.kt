package com.nuvio.tv.mobile

import android.graphics.Color
import android.net.Uri
import android.view.TextureView
import android.view.inspector.WindowInspector
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.ui.PlayerView
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.livetv.storage.SyntheticVideo
import com.nuvio.tv.ui.screens.detail.MetaDetailsEvent
import com.nuvio.tv.ui.screens.detail.MetaDetailsUiState
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 30)
class MobileFullscreenTrailerTest {
    @get:Rule val compose = createAndroidComposeRule<MobileActivity>()

    @Test fun playTrailerRendersFullscreenAndBackReturnsToDetails() = playAndClose(shared = false)

    @Test fun individuallySelectedTrailerRendersFullscreenAndBackReturnsToDetails() = playAndClose(shared = true)

    private fun playAndClose(shared: Boolean) {
        val clip = SyntheticVideo.create(compose.activity.cacheDir)
        val media = Uri.fromFile(clip).toString()
        val visible = mutableStateOf(true)
        var closedBy: MetaDetailsEvent? = null
        try {
            compose.runOnUiThread {
                val activity = compose.activity
                activity.setContent {
                    activity.ProvidePlaybackServices {
                        NuvioTheme {
                            if (visible.value) MobileTrailer(MetaDetailsUiState(
                                isTrailerPlaying = !shared, trailerUrl = media.takeUnless { shared },
                                isSharedTrailerOverlayVisible = shared, sharedTrailerUrl = media.takeIf { shared }
                            )) { closedBy = it; visible.value = false }
                        }
                    }
                }
            }
            compose.waitUntil(20_000) {
                compose.runOnUiThread {
                    val playerView = WindowInspector.getGlobalWindowViews()
                        .firstNotNullOfOrNull { it.findViewById<PlayerView>(R.id.trailer_player_view) }
                        ?: return@runOnUiThread false
                    val bounds = compose.activity.windowManager.currentWindowMetrics.bounds
                    if (playerView.width < bounds.width() * 0.95 || playerView.height < bounds.height() * 0.95 ||
                        (playerView.player?.currentPosition ?: 0) < 250) return@runOnUiThread false
                    val bitmap = (playerView.videoSurfaceView as? TextureView)?.getBitmap(8, 8)
                        ?: return@runOnUiThread false
                    try { Color.red(bitmap.getPixel(4, 4)) > 12 } finally { bitmap.recycle() }
                }
            }
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.waitUntil(5_000) { !visible.value }
            compose.runOnIdle {
                assertEquals(if (shared) MetaDetailsEvent.OnDismissSharedTrailer else MetaDetailsEvent.OnTrailerEnded, closedBy)
            }
        } finally {
            compose.runOnUiThread { visible.value = false }
            clip.delete()
        }
    }
}
