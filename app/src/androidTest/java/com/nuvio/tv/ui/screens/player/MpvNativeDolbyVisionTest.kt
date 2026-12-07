package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.TvHiltTestActivity
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MpvNativeDolbyVisionTest {
    @Test fun ordinaryHevcUsesGpuWithEitherSetting() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val clip = File.createTempFile("mpv-hevc-", ".mkv", instrumentation.targetContext.cacheDir)
        try {
            instrumentation.context.assets.open("mpv-startup-hevc-dts.mkv").use { input ->
                clip.outputStream().use(input::copyTo)
            }
            checkPlayback(clip.path, true, "gpu")
            checkPlayback(clip.path, false, "gpu")
        } finally {
            clip.delete()
        }
    }

    @Test fun wideSdrUsesTheSurfaceColorSpaceWithEitherDolbyVisionSetting() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun fixture(name: String): File {
            val file = File.createTempFile("mpv-color-", ".mkv", instrumentation.targetContext.cacheDir)
            instrumentation.context.assets.open(name).use { input -> file.outputStream().use(input::copyTo) }
            return file
        }
        val wide = fixture("mpv-bt2020-sdr.mkv")
        val ordinary = fixture("mpv-startup-hevc-dts.mkv")
        try {
            for (nativeDv in listOf(false, true)) {
                ActivityScenario.launch(TvHiltTestActivity::class.java).use { scenario ->
                    lateinit var player: NuvioMpvSurfaceView
                    try {
                        scenario.onActivity {
                            player = NuvioMpvSurfaceView(it)
                            it.setContentView(player.createVideoLayout())
                            player.applyNativeDolbyVision(nativeDv)
                            player.setMedia(wide.path, emptyMap())
                            player.setPaused(false)
                        }
                        fun awaitTarget(file: File, primaries: String, transfer: String) {
                            val deadline = SystemClock.elapsedRealtime() + 20_000
                            var observed = ""
                            while (SystemClock.elapsedRealtime() < deadline) {
                                val ready = kotlinx.coroutines.runBlocking {
                                    player.mpv.result {
                                        observed = "${getPropertyString("target-prim")}/${getPropertyString("target-trc")}"
                                        getPropertyString("path") == file.path && observed == "$primaries/$transfer" &&
                                            getPropertyString("current-vo") == "gpu"
                                    }
                                }
                                if (ready == true) return
                                Thread.sleep(50)
                            }
                            fail("Expected $primaries/$transfer with native DV=$nativeDv, observed $observed")
                        }
                        awaitTarget(wide, "bt.709", "srgb")
                        scenario.onActivity { player.setMedia(ordinary.path, emptyMap()) }
                        awaitTarget(ordinary, "auto", "auto")
                    } finally {
                        scenario.onActivity { player.releasePlayer() }
                    }
                }
            }
        } finally {
            wide.delete()
            ordinary.delete()
        }
    }

    /** Supply -e dv5Clip PATH to a Profile 5 clip readable by the debug app on a DV-capable TV. */
    @Test fun profile5UsesTheDirectSurface() {
        val path = InstrumentationRegistry.getArguments().getString("dv5Clip")
        assumeNotNull(path)
        checkPlayback(requireNotNull(path), true, "mediacodec_embed")
    }

    private fun checkPlayback(path: String, enabled: Boolean, expectedOutput: String) {
        ActivityScenario.launch(TvHiltTestActivity::class.java).use { scenario ->
            lateinit var player: NuvioMpvSurfaceView
            try {
                scenario.onActivity { activity ->
                    player = NuvioMpvSurfaceView(activity)
                    activity.setContentView(player.createVideoLayout())
                    player.applyNativeDolbyVision(enabled)
                    player.setMedia(path, emptyMap())
                    player.setPaused(false)
                }
                val deadline = SystemClock.elapsedRealtime() + 20_000
                var output: String? = null
                var hwdec: String? = null
                var position = 0L
                while (SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity {
                        output = player.mpv.properties.string("current-vo")
                        hwdec = player.mpv.properties.string("hwdec-current")
                        position = player.currentPositionMs()
                    }
                    if (output == expectedOutput && position > 100) {
                        if (expectedOutput == "mediacodec_embed") assertEquals("mediacodec", hwdec)
                        return
                    }
                    Thread.sleep(50)
                }
                fail("Expected $expectedOutput, observed vo=$output hwdec=$hwdec positionMs=$position")
            } finally {
                scenario.onActivity { player.releasePlayer() }
            }
        }
    }
}
