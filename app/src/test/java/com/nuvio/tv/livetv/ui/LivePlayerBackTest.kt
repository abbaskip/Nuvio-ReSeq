package com.nuvio.tv.livetv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LivePlayerBackTest {
    @Test fun backWithAnUnobstructedPictureReturnsToTheHostPreview() {
        assertEquals(LivePlayerBackAction.EXIT_FULLSCREEN,
            livePlayerBackAction(listVisible = false, scoresFocused = false, controlsVisible = false))
    }

    @Test fun backDismissesOnlyTheTopmostOverlay() {
        assertEquals(LivePlayerBackAction.CLOSE_LIST,
            livePlayerBackAction(listVisible = true, scoresFocused = true, controlsVisible = true))
        assertEquals(LivePlayerBackAction.LEAVE_SCORES,
            livePlayerBackAction(listVisible = false, scoresFocused = true, controlsVisible = true))
        assertEquals(LivePlayerBackAction.HIDE_CONTROLS,
            livePlayerBackAction(listVisible = false, scoresFocused = false, controlsVisible = true))
    }
}
