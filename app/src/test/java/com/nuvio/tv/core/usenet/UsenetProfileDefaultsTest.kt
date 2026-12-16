package com.nuvio.tv.core.usenet

import org.junit.Assert.assertEquals
import org.junit.Test

class UsenetProfileDefaultsTest {
    @Test fun lowMemoryDefaultRespectsSavedPreferences() {
        assertEquals("low-memory", UsenetSettings.resolveProfile(null, true))
        assertEquals("balanced", UsenetSettings.resolveProfile(null, false))
        for (saved in listOf("balanced", "throughput", "low-memory")) {
            assertEquals(saved, UsenetSettings.resolveProfile(saved, true))
            assertEquals(saved, UsenetSettings.resolveProfile(saved, false))
        }
    }
}
