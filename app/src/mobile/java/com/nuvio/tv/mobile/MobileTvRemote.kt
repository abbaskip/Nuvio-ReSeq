package com.nuvio.tv.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.nuvio.tv.core.playbackqueue.*
import kotlinx.coroutines.*
import java.util.UUID

@Composable
internal fun MobileTvRemote(tv: AttachedTv, controller: ConnectController) {
    val other = tv.state.other
    val media = other?.media
    fun send(action: String, position: Long? = null) {
        controller.send(controller.command(RemoteOperation.NAVIGATE, entry = action, before = media?.token, position = position)
            ?.takeIf { it.session == tv.session })
    }
    TvRemotePanel(tv.name, media?.playback ?: tv.state.playback, { key, phase, gesture ->
        controller.command(RemoteOperation.NAVIGATE)?.takeIf { it.session == tv.session }?.let {
            controller.send(it.copy(input = TvInput(key, phase, gesture)))
        }
    }, { if (media != null) send("seek", media.playback.position + it) else controller.seekFromPhone(it, relative = true) },
        { if (media != null) send(if (media.playback.playing) "pause" else "play")
          else controller.send(controller.command(RemoteOperation.SET_PAUSED, paused = tv.state.playback.playing)) },
        when {
            media?.next == true -> ({ send("next") })
            media == null && tv.state.showNext -> ({ controller.send(controller.command(RemoteOperation.NEXT)) })
            else -> null
        }) {
            if (media != null) {
                media.art?.let { coil3.compose.AsyncImage(it, null, Modifier.size(56.dp)) }
                Action("${media.app} · ${media.title} · ${media.playback.position / 1000}s") { send("open") }
                if (media.previous) Action("Previous") { send("previous") }
            }
            other?.favourites?.forEach { fav -> Action(fav.label) { send("app:" + fav.id) } }
        }
}

@Composable
internal fun TvRemotePanel(name: String, playback: RemotePlayback, send: (TvKey, KeyPhase, String) -> Unit,
    seek: (Long) -> Unit, playPause: () -> Unit, next: (() -> Unit)? = null, extras: @Composable () -> Unit = {}) {
    val keys = @Composable { key: TvKey, label: String, modifier: Modifier, content: @Composable () -> Unit ->
        RemoteButton(label, modifier, true, 125, { phase, id -> send(key, phase, id) }, content)
    }
    val p = playback
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(name)
        extras()
        Box(Modifier.size(206.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape).padding(5.dp)) {
            keys(TvKey.UP, "Up", Modifier.align(Alignment.TopCenter)) { Icon(Icons.Default.KeyboardArrowUp, null) }
            keys(TvKey.DOWN, "Down", Modifier.align(Alignment.BottomCenter)) { Icon(Icons.Default.KeyboardArrowDown, null) }
            keys(TvKey.LEFT, "Left", Modifier.align(Alignment.CenterStart)) { Icon(Icons.Default.KeyboardArrowLeft, null) }
            keys(TvKey.RIGHT, "Right", Modifier.align(Alignment.CenterEnd)) { Icon(Icons.Default.KeyboardArrowRight, null) }
            keys(TvKey.SELECT, "OK", Modifier.align(Alignment.Center).background(MaterialTheme.colorScheme.primaryContainer, CircleShape)) { Text("OK") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            keys(TvKey.BACK, "Back", Modifier) { Icon(Icons.Default.ArrowBack, null) }
            keys(TvKey.HOME, "Nuvio Home", Modifier) { Icon(Icons.Default.Home, null) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RemoteButton("Rewind 30 seconds", Modifier, p.canSeek, 450, { phase, _ ->
                if (phase == KeyPhase.DOWN || phase == KeyPhase.REPEAT) seek(-30_000)
            }) { Icon(Icons.Default.FastRewind, null) }
            val haptics = LocalHapticFeedback.current
            IconButton(enabled = p.canPause, onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                playPause()
            }) { Icon(if (p.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (p.playing) "Pause" else "Play") }
            RemoteButton("Forward 30 seconds", Modifier, p.canSeek, 450, { phase, _ ->
                if (phase == KeyPhase.DOWN || phase == KeyPhase.REPEAT) seek(30_000)
            }) { Icon(Icons.Default.FastForward, null) }
            if (next != null) IconButton(onClick = next) { Icon(Icons.Default.SkipNext, "Next") }
        }
    }
}

@Composable
private fun RemoteButton(label: String, modifier: Modifier, enabled: Boolean, repeatMs: Long,
    action: (KeyPhase, String) -> Unit, content: @Composable () -> Unit) {
    val dispatch by rememberUpdatedState(action)
    val feedback = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    val color = if (pressed) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent
    Box(modifier.size(56.dp).clip(CircleShape).background(color).semantics {
        role = Role.Button
        contentDescription = label
        if (!enabled) disabled() else onClick {
            val id = UUID.randomUUID().toString()
            dispatch(KeyPhase.DOWN, id)
            dispatch(KeyPhase.UP, id)
            true
        }
    }.pointerInput(label, enabled) {
        if (enabled) detectTapGestures(onPress = {
            val id = UUID.randomUUID().toString()
            pressed = true
            feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            dispatch(KeyPhase.DOWN, id)
            var released = false
            try {
                coroutineScope {
                    val repeats = launch {
                        delay(viewConfiguration.longPressTimeoutMillis)
                        feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        while (isActive) { dispatch(KeyPhase.REPEAT, id); delay(repeatMs) }
                    }
                    try { released = tryAwaitRelease() } finally { repeats.cancel() }
                }
            } finally {
                pressed = false
                dispatch(if (released) KeyPhase.UP else KeyPhase.CANCEL, id)
            }
        })
    }, contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides if (enabled) LocalContentColor.current else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)) { content() }
    }
}
