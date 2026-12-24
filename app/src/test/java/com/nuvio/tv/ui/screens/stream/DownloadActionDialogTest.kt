package com.nuvio.tv.ui.screens.stream

import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class DownloadActionDialogTest {
    @Test fun openingHoldCannotActivateDownloadButNextPressCan() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            var downloads = 0
            controller.get().setContent {
                DownloadActionDialog(
                    title = "Source options",
                    detail = "Example",
                    actions = listOf("Download to TV" to { downloads += 1 }),
                    dismiss = {}
                )
            }
            val main = shadowOf(Looper.getMainLooper())
            main.idleFor(200, TimeUnit.MILLISECONDS)
            val dialog = requireNotNull(ShadowDialog.getLatestDialog())
            fun center(action: Int, repeat: Int = 0) {
                val now = SystemClock.uptimeMillis()
                dialog.dispatchKeyEvent(KeyEvent(now, now, action, KeyEvent.KEYCODE_DPAD_CENTER, repeat))
                main.idleFor(32, TimeUnit.MILLISECONDS)
            }
            // The initial down went to the source card before this dialog existed.
            center(KeyEvent.ACTION_DOWN, 1)
            center(KeyEvent.ACTION_DOWN, 2)
            center(KeyEvent.ACTION_UP)
            assertTrue(dialog.isShowing)
            assertEquals(0, downloads)

            center(KeyEvent.ACTION_DOWN)
            center(KeyEvent.ACTION_UP)
            assertEquals(1, downloads)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
