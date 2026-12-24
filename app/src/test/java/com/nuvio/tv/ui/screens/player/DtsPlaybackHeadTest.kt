package com.nuvio.tv.ui.screens.player

import android.media.AudioFormat
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DtsPlaybackHeadTest {
    private val head = DtsPlaybackHead(48_000, 0L)

    @Test
    fun onlyDirectDtsUsesTheGuard() {
        fun config(encoding: Int, tunnel: Boolean = false, offload: Boolean = false) =
            AudioSink.AudioTrackConfig(encoding, 48_000, AudioFormat.CHANNEL_OUT_5POINT1, tunnel, offload, 48_000)

        assertTrue(config(AudioFormat.ENCODING_DTS).needsDtsClockGuard())
        assertFalse(config(AudioFormat.ENCODING_DTS, tunnel = true).needsDtsClockGuard())
        assertFalse(config(AudioFormat.ENCODING_DTS, offload = true).needsDtsClockGuard())
        assertFalse(config(AudioFormat.ENCODING_DTS_HD).needsDtsClockGuard())
        assertFalse(config(AudioFormat.ENCODING_E_AC3_JOC).needsDtsClockGuard())
        assertFalse(config(AudioFormat.ENCODING_DOLBY_TRUEHD).needsDtsClockGuard())
        assertFalse(config(AudioFormat.ENCODING_PCM_16BIT).needsDtsClockGuard())
    }

    @Test
    fun simulatedResetWithObservedOnnTimestampsDoesNotCreateAFalseWrap() {
        // Hardware frames and relative sample times from the 48 kHz DTS session.
        // The failing raw counter was not logged, so simulate a reset to zero.
        val time = 5_842_330_000_000L
        assertTrue(head.acceptRaw(280_431_616, time))
        assertFalse(head.acceptRaw(0, time + 505_000_000))
        head.acceptTimestamp(280_455_168, time + 490_365_000, time + 505_000_000)
        assertEquals(280_455_168, head.position)
        assertFalse(head.acceptRaw(0, time + 1_012_000_000))
        head.acceptTimestamp(280_479_744, time + 1_002_480_000, time + 1_012_000_000)
        assertEquals(280_479_744, head.position)
        assertTrue(head.acceptRaw(280_480_256, time + 1_023_000_000))
    }

    @Test
    fun jitterAndCorruptReadingsCannotAdvanceOrReversePlayback() {
        assertFalse(head.acceptRaw(-1, 0))
        assertTrue(head.acceptRaw(48_000, 1_000_000_000))
        assertFalse(head.acceptRaw(47_999, 1_005_000_000))
        assertFalse(head.acceptRaw(9_000_000, 1_010_000_000))
        head.acceptTimestamp(47_000, 1_010_000_000, 1_015_000_000)
        head.acceptTimestamp(9_000_000, 1_010_000_000, 1_015_000_000)
        head.acceptTimestamp(48_512, 500_000_000, 1_015_000_000)
        head.acceptTimestamp(48_512, 1_020_000_000, 1_015_000_000)
        assertEquals(48_000, head.position)
        assertTrue(head.acceptRaw(49_024, 1_022_000_000))
    }

    @Test
    fun stalledHeadRequiresEvidenceBeforeAdvancing() {
        assertTrue(head.acceptRaw(0, 10_000_000))
        assertFalse(head.acceptRaw(0, 500_000_000))
        assertEquals(0, head.position)
        head.acceptTimestamp(23_552, 490_000_000, 500_000_000)
        assertEquals(23_552, head.position)
    }

    @Test
    fun flushDiscardsOldPositionAndRecentPreSeekTimestamp() {
        assertTrue(head.acceptRaw(4_800, 100_000_000))
        head.reset(110_000_000)
        head.acceptTimestamp(4_800, 105_000_000, 115_000_000)
        assertEquals(0, head.position)
        assertTrue(head.acceptRaw(512, 125_000_000))
    }

    @Test
    fun normalUnsignedCounterWrapsExactlyOnce() {
        for (hour in 1..24) {
            val frames = hour * 3_600L * 48_000
            assertTrue(head.acceptRaw(frames.toInt(), hour * 3_600_000_000_000L))
        }
        assertTrue(head.acceptRaw(-16, 89_478_485_000_000L))
        assertTrue(head.acceptRaw(16, 89_478_486_000_000L))
        assertEquals(16, head.position)
        assertFalse(head.acceptRaw(-16, 89_478_487_000_000L))
    }
}
