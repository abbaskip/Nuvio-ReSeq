package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.usenet.UsenetTransferStats
import java.util.Locale

/** Observes samples already collected while the debug overlay is visible. */
internal class PlaybackStallMonitor {
    private var lastPosition: Long? = null
    private var lastSampleMs = 0L
    private var sinceMs: Long? = null
    private var seeking = false
    private var lastMissing = 0L
    private var lastErrors = 0L

    fun sample(player: PlayerSnapshot?, transfer: UsenetTransferStats?, nowMs: Long): DebugStat? {
        val previous = lastPosition
        val elapsed = nowMs - lastSampleMs
        lastPosition = player?.positionMs
        lastSampleMs = nowMs
        val missing = transfer?.providers.orEmpty().sumOf { it.missing }
        val errors = transfer?.providers.orEmpty().sumOf { it.failures }
        val newMissing = previous != null && missing > lastMissing
        val newErrors = previous != null && errors > lastErrors
        lastMissing = missing
        lastErrors = errors
        if (player == null || !player.playWhenReady) {
            sinceMs = null
            seeking = false
            return null
        }
        if (previous != null) {
            val moved = player.positionMs - previous
            if (moved < -2_000L || moved > elapsed + 2_000L) seeking = true
        }
        val frozen = player.ready && player.positionMs == previous
        if (!player.buffering && !frozen) {
            sinceMs = null
            if (player.ready) seeking = false
            return null
        }
        val start = sinceMs ?: nowMs.also { sinceMs = it }
        val seconds = (nowMs - start) / 1000.0
        val reason = when {
            transfer?.streamFailure != null -> "Usenet stream error"
            newMissing -> "missing articles"
            newErrors -> "provider errors"
            frozen -> "picture frozen, position not moving"
            seeking && transfer != null -> "loading the new position from the provider"
            seeking -> "loading the new position"
            transfer != null -> "waiting on the Usenet provider"
            else -> "waiting for data"
        }
        val loadingSeek = seeking && transfer?.streamFailure == null && seconds < 15
        val label = if (loadingSeek) "seeking" else "stalled"
        val severity = if (loadingSeek) DebugStatSeverity.WARNING else DebugStatSeverity.DANGER
        return DebugStat(label, String.format(Locale.US, "%.0fs  ·  %s", seconds, reason), severity)
    }
}
