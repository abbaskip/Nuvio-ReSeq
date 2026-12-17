package com.nuvio.tv.ui.screens.settings

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import com.nuvio.tv.ui.theme.LocalTouchSettings
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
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
internal fun IsolatedPlayerControls(player: Player, close: () -> Unit, preview: @Composable (Long) -> Unit) {
    val touch = LocalTouchSettings.current
    val focus = remember { FocusRequester() }
    var scrub by remember(player) { mutableStateOf<Float?>(null) }
    var timeline by remember(player) { mutableStateOf<Long?>(null) }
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
    fun startTimeline(): Boolean {
        if (!player.isCurrentMediaItemSeekable || player.duration <= 0) return false
        duration = player.duration
        timeline = player.currentPosition.coerceIn(0L, duration)
        reveal()
        return true
    }
    fun finishTimeline(commit: Boolean) {
        val target = timeline ?: return
        timeline = null
        if (commit && player.isCurrentMediaItemSeekable && player.duration > 0) {
            position = target.coerceIn(0L, player.duration)
            player.seekTo(position)
        }
        reveal()
    }
    LaunchedEffect(player) { if (!touch) focus.requestFocusAfterFrames() }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playing = player.isPlaying
                seekable = player.isCurrentMediaItemSeekable
                if (!seekable) timeline = null
                if (!player.playWhenReady || player.playbackState == Player.STATE_ENDED) visible = true
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(playing, activity, scrub != null, timeline != null) {
        if (playing && scrub == null && timeline == null) {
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
    Box(Modifier.fillMaxSize().then(if (touch) Modifier.safeDrawingPadding() else Modifier)
        .focusRequester(focus).onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        val down = key.action == KeyEvent.ACTION_DOWN
        val first = down && key.repeatCount == 0
        when (key.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (first) {
                if (timeline == null) toggle() else finishTimeline(commit = true)
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> if (first) toggle()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) { reveal(); play() }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (first) { reveal(); player.pause() }
            KeyEvent.KEYCODE_MEDIA_STOP -> if (first) close()
            KeyEvent.KEYCODE_MEDIA_REWIND -> if (down) seek(-10_000)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (down) seek(10_000)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) {
                val direction = if (key.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                if (timeline == null && !first) startTimeline()
                val target = timeline
                if (target != null && duration > 0) {
                    timeline = (target + direction * isolatedTimelineStep(duration, key.repeatCount)).coerceIn(0L, duration)
                } else if (first) seek(direction * 10_000L)
            }
            KeyEvent.KEYCODE_DPAD_UP -> if (first) {
                if (timeline == null && !startTimeline()) reveal()
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (first) {
                if (timeline == null) reveal() else finishTimeline(commit = false)
            }
            else -> return@onPreviewKeyEvent false
        }
        true
    }.focusable(), contentAlignment = Alignment.BottomCenter) {
        if (touch) {
            Box(Modifier.fillMaxSize().pointerInput(player) {
                detectTapGestures(onTap = { if (visible) visible = false else reveal() })
            })
            if (visible) androidx.compose.material3.IconButton(onClick = close,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(Color.Black.copy(alpha = .56f), CircleShape)) {
                Icon(Icons.Default.Close, stringResource(R.string.action_back), tint = Color.White)
            }
        }
        if (visible) {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(
                listOf(Color.Transparent, Color.Black.copy(alpha = 0.90f))))
                .padding(horizontal = if (touch) 12.dp else 48.dp, vertical = if (touch) 10.dp else 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val previewPosition = timeline ?: scrub?.let { (it * duration).toLong() }
                if (previewPosition != null) preview(previewPosition)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    if (seekable) TransportIcon(Icons.Default.Replay10, R.string.private_seek_back) { seek(-10_000) }
                    val pause = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                    TransportIcon(if (pause) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (pause) R.string.cd_pause else R.string.cd_play, primary = true, action = ::toggle)
                    if (seekable) TransportIcon(Icons.Default.Forward10, R.string.private_seek_forward) { seek(10_000) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val displayed = timeline ?: scrub?.let { (it * duration).toLong() } ?: position
                    Text(formatTime(displayed), color = Color.White)
                    if (duration > 0) {
                        if (touch && seekable) {
                            androidx.compose.material3.Slider(
                                value = scrub ?: (position.toFloat() / duration).coerceIn(0f, 1f),
                                onValueChange = { scrub = it },
                                onValueChangeFinished = {
                                    scrub?.let {
                                        position = (it * duration).toLong().coerceIn(0L, duration)
                                        player.seekTo(position)
                                    }
                                    scrub = null
                                    reveal()
                                },
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            val fraction = (displayed.toFloat() / duration).coerceIn(0f, 1f)
                            val label = stringResource(R.string.cd_seek_bar)
                            Box(Modifier.weight(1f).height(if (timeline == null) 4.dp else 10.dp)
                                .background(Color.White.copy(alpha = 0.30f), CircleShape).semantics {
                                    contentDescription = label
                                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                                    if (!touch && seekable) setProgress { progress ->
                                        if (!startTimeline()) false else {
                                            timeline = (progress.coerceIn(0f, 1f) * duration).toLong()
                                            finishTimeline(commit = true)
                                            true
                                        }
                                    }
                                }) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction)
                                    .background(NuvioTheme.colors.Secondary, CircleShape))
                            }
                        }
                        Text(formatTime(duration), color = Color.White)
                    }
                }
                if (!touch && seekable && duration > 0) {
                    val seekBar = stringResource(R.string.cd_seek_bar)
                    if (timeline == null) Text("↑ $seekBar", color = Color.White)
                    else Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Text("← → $seekBar", color = Color.White)
                        Text("OK ${stringResource(R.string.action_apply)}", color = Color.White)
                        Text("↓ ${stringResource(R.string.action_cancel)}", color = Color.White)
                    }
                }
            }
        }
    }
}

internal fun isolatedTimelineStep(duration: Long, repeatCount: Int): Long =
    (duration / 100).coerceAtLeast(10_000L) * when {
        repeatCount >= 15 -> 5
        repeatCount >= 5 -> 2
        else -> 1
    }

@Composable
private fun TransportIcon(icon: ImageVector, label: Int, primary: Boolean = false, action: () -> Unit) {
    Icon(icon, stringResource(label), tint = Color.White, modifier = Modifier.size(if (primary) 50.dp else if (LocalTouchSettings.current) 48.dp else 42.dp)
        .background(if (primary) NuvioTheme.colors.Secondary else Color.Black.copy(alpha = 0.52f), CircleShape)
        .focusProperties { canFocus = false }.clickable(onClick = action).padding(9.dp))
}
