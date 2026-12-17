package com.nuvio.tv.ui.screens.settings

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.Player
import com.nuvio.tv.core.playbackqueue.ConnectReceiverOwner
import com.nuvio.tv.core.playbackqueue.RemoteOverlay
import com.nuvio.tv.core.playbackqueue.RemotePlayback
import com.nuvio.tv.core.playbackqueue.RemoteRow
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay

/** Only a paired phone for the foreground profile can reach this instance via Connect.
 * The network worker reads an immutable sample, never ExoPlayer or the media item. */
internal class StashRemote(
    private val player: Player,
    private val changed: () -> Unit,
    private val close: () -> Unit
) : RemoteOverlay, Player.Listener {
    override val row = RemoteRow(UUID.randomUUID().toString(), "Stash", null, null)
    @Volatile override var playback = RemotePlayback()
        private set
    private val looper = player.applicationLooper
    private var active = false

    fun start() {
        active = true
        player.addListener(this)
        sample()
    }

    fun detach() {
        active = false
        player.removeListener(this)
    }

    fun sample() {
        if (!active) return
        val duration = player.duration.coerceAtLeast(0)
        playback = RemotePlayback(
            playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
            position = player.currentPosition.coerceAtLeast(0),
            duration = duration,
            canPause = true,
            canSeek = duration > 0 && player.isCurrentMediaItemSeekable
        )
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!active) return
        sample()
        changed()
    }

    private fun command(action: () -> Unit): Boolean {
        val task = FutureTask {
            if (!active) return@FutureTask false
            action()
            sample()
            true
        }
        if (Looper.myLooper() == looper) task.run()
        else Handler(looper).post(task)
        return runCatching { task.get(2, TimeUnit.SECONDS) }.getOrElse { task.cancel(false); false }
    }

    override fun setPaused(paused: Boolean) = command {
        if (paused) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
            player.play()
        }
    }

    override fun seek(positionMs: Long) = command {
        require(player.isCurrentMediaItemSeekable && player.duration > 0)
        player.seekTo(positionMs.coerceIn(0L, player.duration))
    }

    override fun stop() = command {
        player.pause()
        sample()
        detach()
        close()
    }
}

@Composable
internal fun StashRemoteControls(player: Player, receiver: ConnectReceiverOwner, close: () -> Unit) {
    val latestClose = rememberUpdatedState(close)
    val remote = remember(player, receiver) { StashRemote(player, receiver::overlayChanged) { latestClose.value() } }
    LifecycleResumeEffect(remote) {
        remote.start()
        val binding = receiver.attachOverlay(remote)
        onPauseOrDispose {
            binding.close()
            remote.detach()
        }
    }
    // Connect polls for progress once per second. State changes are pushed immediately.
    LaunchedEffect(remote) {
        while (true) {
            delay(1_000)
            if (remote.playback.playing) remote.sample()
        }
    }
}
