package com.nuvio.tv.core.player

import androidx.compose.ui.geometry.Rect
import com.nuvio.tv.MainDispatcherRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class BackgroundTrailerOpeningTest {
    @get:Rule val main = MainDispatcherRule()

    @Test fun disposedHomeCanHandTheSameTrailerToDetailsUntilItsAnimationEnds() {
        val controller = BackgroundTrailerController()
        controller.update("home", BackgroundTrailerRequest("clip", null, bounds = Rect(0f, 0f, 120f, 80f)))
        assertTrue(controller.beginTransfer("item", "clip", null, null))
        controller.release("home")
        controller.update("details", BackgroundTrailerRequest("clip", null))
        assertTrue(controller.isGrowing)
        controller.finishOpening()
        assertFalse(controller.isGrowing)
        controller.release("details")
        assertNull(controller.activeRequest)
    }

    @Test fun changingClipsDiscardsTheOldCardAndItsOpeningAnimation() {
        val controller = BackgroundTrailerController()
        controller.beginCardTransfer(TrailerHandoff("item", "old", null, null, true, null, Rect(0f, 0f, 90f, 60f), 1f))
        controller.update("details", BackgroundTrailerRequest("different", null))
        assertFalse(controller.isGrowing)
        assertNull(controller.takeCardHandoff("old"))
        assertEquals("different", controller.activeRequest?.videoUrl)
    }
}
