package com.nuvio.tv.livetv.ui

import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.livetv.storage.SyntheticVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class LiveVideoTargetsTvTest {
    @get:Rule val compose = createComposeRule()

    @Test fun previewWaitsForRealBoundsAndSwitchesWithoutReloading() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clip = SyntheticVideo.create(context.cacheDir)
        val targets = LiveVideoTargets()
        val guide = mutableStateOf(true)
        val sports = mutableStateOf(false)
        val placed = mutableStateOf(false)
        val binds = mutableListOf<String>()
        val frames = AtomicInteger()
        val frameTime = AtomicLong()
        var rebuffers = 0
        val player = compose.runOnIdle {
            ExoPlayer.Builder(context).build().apply {
                addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        frameTime.set(SystemClock.elapsedRealtime())
                        frames.incrementAndGet()
                    }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (frames.get() > 0 && playbackState == Player.STATE_BUFFERING) rebuffers++
                    }
                })
                setMediaItem(MediaItem.fromUri(Uri.fromFile(clip)))
                repeatMode = Player.REPEAT_MODE_ONE
            }
        }
        try {
            compose.setContent {
                CompositionLocalProvider(LocalLiveVideoTargets provides targets) {
                    Box {
                        if (guide.value) LivePlayerSurface(player, Modifier.size(240.dp, 135.dp), true,
                            onAttached = { binds.add("guide") })
                        if (sports.value) LivePlayerSurface(player,
                            if (placed.value) Modifier.size(200.dp, 112.dp) else Modifier.size(1.dp),
                            true, onAttached = { binds.add("sports") })
                    }
                }
            }
            compose.runOnIdle { player.prepare(); player.play() }
            compose.waitUntil(15_000) { frames.get() >= 1 }
            compose.runOnIdle { sports.value = true }
            compose.runOnIdle { assertEquals(listOf("guide"), binds) }
            val start = SystemClock.elapsedRealtime()
            compose.runOnIdle { placed.value = true }
            compose.waitUntil(5_000) { frames.get() >= 2 }
            android.util.Log.i("LiveVideoTest", "Sports picture in " + (frameTime.get() - start) + "ms")
            compose.runOnIdle {
                assertEquals(listOf("guide", "sports"), binds)
                guide.value = false
            }
            compose.runOnIdle { guide.value = true }
            compose.waitUntil(5_000) { frames.get() >= 3 }
            compose.runOnIdle { sports.value = false }
            compose.runOnIdle {
                assertEquals(listOf("guide", "sports", "guide"), binds)
                assertTrue(player.isPlaying)
                assertEquals(0, rebuffers)
            }
        } finally {
            compose.runOnIdle { guide.value = false; sports.value = false }
            compose.runOnIdle { player.release() }
            clip.delete()
        }
    }
}
