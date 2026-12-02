package com.nuvio.tv.ui.screens.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * Wraps a [Player] so that [getBufferedPercentage] never throws when
 * Media3 [MediaSession] internals call [androidx.media3.common.util.Util.percentInt].
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class SafeMediaSessionPlayer(
    player: Player,
    private val onStopPlayback: () -> Unit = {},
) : ForwardingPlayer(player) {
    override fun stop() {
        onStopPlayback()
        super.stop()
    }

    override fun getBufferedPercentage(): Int {
        return try {
            super.getBufferedPercentage().coerceIn(0, 100)
        } catch (_: IllegalArgumentException) {
            // Util.percentInt overflow — live stream with huge bufferedPosition
            100
        }
    }
}
