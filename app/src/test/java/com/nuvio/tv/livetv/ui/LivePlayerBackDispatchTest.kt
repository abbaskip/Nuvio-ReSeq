package com.nuvio.tv.livetv.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class LivePlayerBackDispatchTest {
    @Test fun systemBackWithoutRemoteFocusLeavesTheEventOnScreen() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            val fullscreen = mutableStateOf(true)
            var route = "event"
            activity.setContent {
                BackHandler { route = "shows" }
                if (fullscreen.value) {
                    Box(Modifier.livePlayerBack(dialogOpen = false, listVisible = false) { fullscreen.value = false })
                }
            }
            val main = shadowOf(Looper.getMainLooper())
            main.idleFor(100, TimeUnit.MILLISECONDS)
            activity.onBackPressedDispatcher.onBackPressed()
            main.idleFor(100, TimeUnit.MILLISECONDS)
            assertFalse(fullscreen.value)
            assertEquals("event", route)
            activity.onBackPressedDispatcher.onBackPressed()
            assertEquals("shows", route)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
