package com.nuvio.tv.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTitleCacheTest {
    @Test fun releaseForgetsBothRealAndPlaceholderTitles() {
        var calls = 0
        val cache = GuideTitleCache {
            calls++
            it == "TBA"
        }
        repeat(2) {
            assertTrue(cache.matches("TBA"))
            assertFalse(cache.matches("White Christmas"))
        }
        assertEquals(2, calls)
        assertEquals(2, cache.release())
        assertEquals(0, cache.release())
        assertFalse(cache.matches("White Christmas"))
        assertTrue(cache.matches("TBA"))
        assertEquals(4, calls)
    }

    @Test fun classificationOverlappingReleaseDoesNotRepopulateCache() {
        lateinit var cache: GuideTitleCache
        var calls = 0
        cache = GuideTitleCache {
            if (++calls == 1) cache.release()
            true
        }
        repeat(3) { assertTrue(cache.matches("TBA")) }
        assertEquals(2, calls)
    }
}
