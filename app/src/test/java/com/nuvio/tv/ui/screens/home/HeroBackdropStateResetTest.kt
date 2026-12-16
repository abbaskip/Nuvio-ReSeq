package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeroBackdropStateResetTest {
    @Test fun aNewProfileDropsBothBackdropReferences() {
        HeroBackdropState.update("fixture://previous-profile")
        assertEquals("fixture://previous-profile", HeroBackdropState.lastDisplayedUrl)
        HeroBackdropState.reset()
        assertNull(HeroBackdropState.consumeAndClear())
        assertNull(HeroBackdropState.lastDisplayedUrl)
    }
}
