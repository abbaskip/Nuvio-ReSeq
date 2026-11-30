package com.nuvio.tv.core.player

import com.nuvio.tv.data.simkl.simklPlaybackHadSession
import org.junit.Assert.*
import org.junit.Test

class ExternalTrackingStartTest {
    @Test fun `external return uses the launch position including after process recreation`() {
        assertEquals(85.0, externalStartPercent(850, 1000)!!, 0.0)
        assertFalse(simklPlaybackHadSession(false, externalStartPercent(850, 1000), 80.0))
        assertTrue(simklPlaybackHadSession(false, externalStartPercent(750, 1000), 80.0))
        assertTrue(simklPlaybackHadSession(false, externalStartPercent(0, null), 80.0))
    }

    @Test fun `a recovered launch without a position or duration cannot invent a new viewing`() {
        assertNull(externalStartPercent(-1, 1000))
        assertNull(externalStartPercent(800, null))
        assertFalse(simklPlaybackHadSession(false, externalStartPercent(800, 0), 80.0))
        assertEquals(100.0, externalStartPercent(1200, 1000)!!, 0.0)
    }
}
