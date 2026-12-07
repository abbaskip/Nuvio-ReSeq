package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DdpAtmosTrackPreferenceTest {
    private val trueHd = TrackInfo(0, "Main", "eng", codec = "TrueHD", isSelected = true)
    private val atmos = TrackInfo(1, "Atmos", "en", codec = "eac3", isDdpAtmos = true)

    @Test
    fun recognizesAtmosFromTheCodecOrAnExplicitTrackLabel() {
        assertTrue(isDdpAtmosTrack("E-AC-3-JOC", ""))
        assertTrue(isDdpAtmosTrack("eac3", "Dolby Atmos"))
        assertFalse(isDdpAtmosTrack("E-AC-3", "5.1"))
        assertFalse(isDdpAtmosTrack("TrueHD", "Dolby Atmos"))
    }

    @Test
    fun picksOnlyTheSameLanguageAtmosAlternative() {
        val otherLanguage = atmos.copy(index = 2, language = "fr")
        val ordinaryDdp = atmos.copy(index = 3, isDdpAtmos = false)
        assertEquals(atmos, preferredDdpAtmosTrack(listOf(trueHd, otherLanguage, ordinaryDdp, atmos)))
        assertNull(preferredDdpAtmosTrack(listOf(trueHd, otherLanguage, ordinaryDdp)))
    }

    @Test
    fun leavesAnUnknownLanguageOrNonTrueHdSelectionAlone() {
        assertNull(preferredDdpAtmosTrack(listOf(trueHd.copy(language = "und"), atmos)))
        assertNull(preferredDdpAtmosTrack(listOf(trueHd.copy(codec = "DTS"), atmos)))
    }
}
