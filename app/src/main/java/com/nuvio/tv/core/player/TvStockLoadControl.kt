package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator

private const val MIB = 1024 * 1024

/** Keep space for transient allocations, including preference writes, on small TV heaps. */
@UnstableApi
internal class TvStockLoadControl(
    pool: DefaultAllocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    headroomBytes: () -> Long = ::javaHeadroomBytes,
    nanoTime: () -> Long = System::nanoTime
) : DefaultLoadControl(
    pool,
    DEFAULT_MIN_BUFFER_MS,
    DEFAULT_MAX_BUFFER_MS,
    DEFAULT_BUFFER_FOR_PLAYBACK_MS,
    DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    DEFAULT_TARGET_BUFFER_BYTES,
    DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS,
    /* backBufferDurationMs = */ 1_500,
    /* retainBackBufferFromKeyframe = */ true
) {
    private val pressure = PlaybackHeapGuard(
        pool, headroomBytes, nanoTime, maxOf(DEFAULT_BUFFER_FOR_PLAYBACK_MS, DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)
    )

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val load = super.shouldContinueLoading(parameters)
        return pressure.allowLoading(parameters) && load
    }
}

private fun javaHeadroomBytes(): Long {
    val runtime = Runtime.getRuntime()
    return runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
}

/** For Java-backed sample queues only. Never release samples still owned by a renderer. */
@UnstableApi
internal class PlaybackHeapGuard(
    private val pool: DefaultAllocator,
    private val headroomBytes: () -> Long = ::javaHeadroomBytes,
    private val nanoTime: () -> Long = System::nanoTime,
    private val startupMs: Int
) {
    private var lastCheckNs = Long.MIN_VALUE
    private var lowMemory = false
    private var critical = false

    fun allowLoading(parameters: LoadControl.Parameters): Boolean {
        val now = nanoTime()
        if (lastCheckNs == Long.MIN_VALUE || now - lastCheckNs >= 100_000_000L) {
            lastCheckNs = now
            val free = headroomBytes()
            lowMemory = free < (if (lowMemory) 80 else 64) * MIB
            critical = free < (if (critical) 40 else 24) * MIB
            if (lowMemory) {
                // Trimming every consumed segment forces fresh 64 KiB arrays on each refill.
                // Keep a small working set unless a single save could exhaust the heap.
                val spare = if (critical || free < 32 * MIB) 0 else 4 * MIB
                if (pool.availableBytes >= spare + 2 * MIB) {
                    pool.setTargetBufferSize(pool.totalBytesAllocated + spare)
                    pool.trim()
                }
            }
        }
        if (!lowMemory) return true
        // The loader must be allowed to reach both start and rebuffer thresholds.
        val limitMs = maxOf(startupMs, if (critical) 2_500 else 5_000)
        return parameters.bufferedDurationUs < limitMs * 1_000L * parameters.playbackSpeed
    }
}
