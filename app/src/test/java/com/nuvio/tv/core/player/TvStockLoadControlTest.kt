package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.upstream.DefaultAllocator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@UnstableApi
class TvStockLoadControlTest {
    private val id = PlayerId.UNSET
    private val pool = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
    private var freeMiB = 112L
    private var timeNs = 0L
    private val control = TvStockLoadControl(pool, { freeMiB * 1024 * 1024 }, { timeNs })

    private fun buffered(seconds: Int, speed: Float = 1f) = LoadControl.Parameters(
        id, Timeline.EMPTY, MediaSource.MediaPeriodId("movie"), 0, seconds * 1_000_000L,
        speed, true, false, C.TIME_UNSET, C.TIME_UNSET
    )

    @Before fun prepare() {
        control.onPrepared(id)
        control.onTracksSelected(buffered(0), TrackGroupArray.EMPTY, emptyArray())
    }

    @After fun release() = control.onReleased(id)

    @Test fun limitsReadAheadAtObservedHeapPressureAndResumesAfterRecovery() {
        assertTrue(control.shouldContinueLoading(buffered(49)))
        assertFalse(control.shouldContinueLoading(buffered(50)))
        assertEquals(1_500_000L, control.getBackBufferDurationUs(id))
        freeMiB = 384 - 359L
        timeNs += 250_000_000
        assertFalse(control.shouldContinueLoading(buffered(49)))
        assertTrue(control.shouldContinueLoading(buffered(0)))
        assertTrue(control.shouldContinueLoading(buffered(4)))
        assertFalse(control.shouldContinueLoading(buffered(5)))
        assertTrue(control.shouldContinueLoading(buffered(9, 2f)))
        freeMiB = 70
        timeNs += 250_000_000
        assertFalse(control.shouldContinueLoading(buffered(12)))
        freeMiB = 90
        timeNs += 250_000_000
        assertTrue(control.shouldContinueLoading(buffered(12)))
    }

    @Test fun pressureReleasesConsumedSegmentsWithoutDiscardingQueuedSamples() {
        val active = pool.allocate()
        try {
            val consumed = List(2 * 1024 * 1024 / pool.individualAllocationLength) { pool.allocate() }
            consumed.forEach(pool::release)
            assertTrue(pool.availableBytes > 0)
            freeMiB = 25
            control.shouldContinueLoading(buffered(14))
            assertEquals(0, pool.availableBytes)
            assertEquals(pool.individualAllocationLength, pool.totalBytesAllocated)
        } finally {
            pool.release(active)
        }
    }

    @Test fun steadyPressureReusesConsumedSegmentsAndReleasesOnlyExcess() {
        val segmentCount = 4 * 1024 * 1024 / pool.individualAllocationLength
        val queued = pool.allocate()
        val consumed = List(segmentCount * 3) { pool.allocate() }
        consumed.forEach(pool::release)
        freeMiB = 45
        repeat(12) {
            timeNs += 250_000_000
            assertTrue(control.shouldContinueLoading(buffered(3)))
            assertEquals(4 * 1024 * 1024, pool.availableBytes)
            val next = List(segmentCount) { pool.allocate() }
            assertTrue(next.all { it in consumed })
            next.forEach(pool::release)
        }
        assertEquals(pool.individualAllocationLength, pool.totalBytesAllocated)
        pool.release(queued)
    }

    @Test fun criticalHeadroomLimitsBurstRefillsUntilRecovery() {
        freeMiB = 12
        assertTrue(control.shouldContinueLoading(buffered(2)))
        assertFalse(control.shouldContinueLoading(buffered(3)))
        assertTrue(control.shouldContinueLoading(buffered(4, 2f)))
        freeMiB = 30
        timeNs += 100_000_000
        assertFalse(control.shouldContinueLoading(buffered(3)))
        freeMiB = 50
        timeNs += 100_000_000
        assertTrue(control.shouldContinueLoading(buffered(3)))
    }

    @Test fun customRebufferThresholdRemainsReachableEvenAtDoubleSpeed() {
        val guard = PlaybackHeapGuard(pool, { 10L * 1024 * 1024 }, { timeNs }, startupMs = 8_000)
        assertTrue(guard.allowLoading(buffered(15, 2f)))
        assertFalse(guard.allowLoading(buffered(16, 2f)))
    }
}
