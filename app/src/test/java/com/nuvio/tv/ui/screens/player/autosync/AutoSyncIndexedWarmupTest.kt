package com.nuvio.tv.ui.screens.player.autosync

import com.nuvio.tv.ui.screens.player.SubtitleSyncCue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSyncIndexedWarmupTest {
    @Test fun cuePreparationLeavesTheCallerThreadAndReusesThePreparedTimeline() = runBlocking {
        val caller = Thread.currentThread()
        val reads = AtomicInteger()
        val cues = object : AbstractList<SubtitleSyncCue>() {
            override val size = 2_000
            override fun get(index: Int): SubtitleSyncCue {
                assertNotSame(caller, Thread.currentThread())
                reads.incrementAndGet()
                return SubtitleSyncCue(index * 2200L, index * 2200L + 900, "Dialogue $index")
            }
        }
        val timeline = IndexedEmbeddedTimeline(listOf(ReferenceTrack("English", "en", cues)),
            "warmup fixture", bytesDownloaded = 0, rangeRequests = 0, loadMs = 0)
        AutomaticSubtitleSync.warmIndexedReferences(timeline)
        val firstReads = reads.get()
        assertTrue(firstReads >= cues.size)
        AutomaticSubtitleSync.warmIndexedReferences(timeline)
        assertEquals(firstReads, reads.get())
    }
}
