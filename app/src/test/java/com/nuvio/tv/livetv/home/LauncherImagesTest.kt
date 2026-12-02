package com.nuvio.tv.livetv.home

import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class LauncherImagesTest {
    @Test fun logosKeepTheSameDownloadLimitForChunkedResponses() {
        val exact = ByteArray(3_000_000) { it.toByte() }
        assertArrayEquals(exact, LauncherImages.readLogoBytes(Buffer().write(exact)))
        assertNull(LauncherImages.readLogoBytes(Buffer().write(exact).writeByte(42)))
    }

    @Test fun logoDecodeIsBoundedForPanoramasAndPortraits() {
        assertEquals(1, LauncherImages.logoSampleSize(640, 360))
        for ((width, height) in listOf(12000 to 80, 2 to Int.MAX_VALUE, 8192 to 8192)) {
            val sample = requireNotNull(LauncherImages.logoSampleSize(width, height))
            val longEdge = (maxOf(width, height).toLong() + sample - 1) / sample
            assertTrue(longEdge in 512L..1024L)
        }
        assertNull(LauncherImages.logoSampleSize(-1, -1))
    }
}
