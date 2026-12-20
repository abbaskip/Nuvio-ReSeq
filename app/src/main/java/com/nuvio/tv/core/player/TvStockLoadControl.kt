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
    private val pool: DefaultAllocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    private val headroomBytes: () -> Long = {
        val runtime = Runtime.getRuntime()
        runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
    },
    private val nanoTime: () -> Long = System::nanoTime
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
    private var lastCheckNs: Long? = null
    private var lowMemory = false

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val now = nanoTime()
        val previous = lastCheckNs
        if (previous == null || now - previous >= 250_000_000L) {
            lastCheckNs = now
            // The Onn needed 14 and 21 MiB allocations in quick succession during a save.
            // Leave room for ordinary heap churn too, and avoid flipping on each small GC.
            lowMemory = headroomBytes() < (if (lowMemory) 80 else 64) * MIB
            if (lowMemory && pool.availableBytes >= 2 * MIB) {
                // Consumed samples normally stay pooled. Release only idle segments in batches.
                pool.setTargetBufferSize(0)
                pool.trim()
            }
        }
        val load = super.shouldContinueLoading(parameters)
        // Keep enough playable media for startup, seeks and rebuffering at the current speed.
        return load && (!lowMemory || parameters.bufferedDurationUs < 5_000_000L * parameters.playbackSpeed)
    }
}
