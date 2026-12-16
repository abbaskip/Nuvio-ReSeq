package com.nuvio.tv.ui.screens.settings

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.player.formatTime
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

/** A single remote focus target remains available even while the controls are hidden. */
@Composable
internal fun IsolatedPlayerControls(player: Player, close: () -> Unit) {
    val focus = remember { FocusRequester() }
    var visible by remember { mutableStateOf(true) }
    var activity by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var seekable by remember { mutableStateOf(false) }
    fun reveal() {
        activity++
        visible = true
    }
    fun play() {
        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
        player.play()
    }
    fun toggle() {
        reveal()
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) player.pause() else play()
    }
    fun seek(delta: Long) {
        reveal()
        if (!player.isCurrentMediaItemSeekable) return
        val end = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        position = (player.currentPosition + delta).coerceIn(0L, end)
        player.seekTo(position)
    }
    LaunchedEffect(player) { focus.requestFocusAfterFrames() }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playing = player.isPlaying
                seekable = player.isCurrentMediaItemSeekable
                if (!player.playWhenReady || player.playbackState == Player.STATE_ENDED) visible = true
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(playing, activity) {
        if (playing) {
            delay(4_000)
            visible = false
        }
    }
    LaunchedEffect(player, visible) {
        while (visible) {
            position = player.currentPosition
            duration = player.duration
            seekable = player.isCurrentMediaItemSeekable
            delay(400)
        }
    }
    Box(Modifier.fillMaxSize().focusRequester(focus).onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        val down = key.action == KeyEvent.ACTION_DOWN
        val first = down && key.repeatCount == 0
        when (key.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_SPACE -> if (first) toggle()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) { reveal(); play() }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (first) { reveal(); player.pause() }
            KeyEvent.KEYCODE_MEDIA_STOP -> if (first) close()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> if (down) seek(-10_000)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (down) seek(10_000)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (first) reveal()
            else -> return@onPreviewKeyEvent false
        }
        true
    }.focusable(), contentAlignment = Alignment.BottomCenter) {
        if (visible) {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(
                listOf(Color.Transparent, Color.Black.copy(alpha = 0.90f))))
                .padding(horizontal = 48.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    if (seekable) TransportIcon(Icons.Default.Replay10, R.string.private_seek_back) { seek(-10_000) }
                    val pause = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                    TransportIcon(if (pause) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (pause) R.string.cd_pause else R.string.cd_play, primary = true, action = ::toggle)
                    if (seekable) TransportIcon(Icons.Default.Forward10, R.string.private_seek_forward) { seek(10_000) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(formatTime(position), color = Color.White)
                    if (duration > 0) {
                        Box(Modifier.weight(1f).height(4.dp).background(Color.White.copy(alpha = 0.30f), CircleShape)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth((position.toFloat() / duration).coerceIn(0f, 1f))
                                .background(NuvioTheme.colors.Secondary, CircleShape))
                        }
                        Text(formatTime(duration), color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun TransportIcon(icon: ImageVector, label: Int, primary: Boolean = false, action: () -> Unit) {
    Icon(icon, stringResource(label), tint = Color.White, modifier = Modifier.size(if (primary) 50.dp else 42.dp)
        .background(if (primary) NuvioTheme.colors.Secondary else Color.Black.copy(alpha = 0.52f), CircleShape)
        .focusProperties { canFocus = false }.clickable(onClick = action).padding(9.dp))
}
