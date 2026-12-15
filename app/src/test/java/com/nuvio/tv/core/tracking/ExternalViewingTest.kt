package com.nuvio.tv.core.tracking

import org.junit.Assert.*
import org.junit.Test

class ExternalViewingTest {
    private val episode = "tt1234567:1:2"
    @Test fun matchingRequiresATitleAndExactEpisode() {
        fun check(id: String? = episode, label: String = "Pilot", ad: Boolean = false, video: Boolean = true) =
            verifiedExternalTitle(id,label,1_800_000,ad,episode,video)
        assertEquals(episode,check()?.videoId)
        assertNull(check("tt1234567"))
        assertNull(check("tt1234567:1:3"))
        assertNull(check(null))
        assertNull(check(label = ""))
        assertNull(check(label = "Movie preview"))
        assertNull(check(label = "Trailer"))
        assertNull(check(ad = true))
        assertNull(check(video = false))
        assertNull(verifiedExternalTitle(episode,"Pilot",45_000,false,null,true))
    }
    @Test fun firstSampleSeekSessionGapAndPausedTimeDoNotComplete() {
        val clock = ViewingClock()
        assertFalse(clock.advance(910_000,1_000_000,true,0,90.0))
        assertFalse(clock.advance(200_000,1_000_000,true,2000,90.0))
        assertFalse(clock.advance(950_000,1_000_000,true,4000,90.0))
        assertFalse(clock.advance(899_000,1_000_000,false,6000,90.0))
        assertFalse(clock.advance(901_000,1_000_000,true,8000,90.0))
        assertFalse(clock.advance(990_000,1_000_000,true,97000,90.0))
    }
    @Test fun uninterruptedViewingCrossesOnceAndRespectsSourceThreshold() {
        for (boundary in listOf(80,90,95)) {
            val clock = ViewingClock()
            val completed = (0..100).filter { clock.advance(it * 10_000L,1_000_000,true,it * 10_000L,boundary.toDouble()) }
            assertEquals(listOf(boundary),completed)
        }
    }
}
