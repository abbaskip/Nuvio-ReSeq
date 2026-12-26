package com.nuvio.tv.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.playbackqueue.OtherMedia
import com.nuvio.tv.launcher.TvSessions

// Exclude the position ticks used by the phone remote from the menu's state.
private data class Track(val token: String, val title: String, val playing: Boolean, val toggle: Boolean, val next: Boolean)
private enum class TrackControl { Toggle, Next, Title }

private fun OtherMedia.track() = Track(token, title.ifBlank { app }, playback.playing, playback.canPause, next)

@Composable
internal fun TopBarCenter(
    showBell: Boolean,
    contentFocus: FocusRequester,
    tabFocus: FocusRequester,
    modifier: Modifier = Modifier,
    tabs: @Composable () -> Unit
) {
    LifecycleResumeEffect(Unit) {
        TvSessions.refresh()
        onPauseOrDispose { }
    }
    val session = TvSessions.now.collectAsStateWithLifecycle()
    val track by remember(session) { derivedStateOf { session.value?.track() } }
    Layout(modifier = modifier.fillMaxWidth(), content = {
        Box { tabs() }
        TrackControls(track, contentFocus, tabFocus)
    }) { children, constraints ->
        // Profile and Settings occupy 16 + 34 dp each. Keep a 5 dp gutter on each side.
        val start = 55.dp.roundToPx()
        val end = start + if (showBell) 41.dp.roundToPx() else 0
        val width = constraints.maxWidth
        val available = (width - start - end).coerceAtLeast(0)
        val controls = children.getOrNull(1)
        val reserve = if (controls == null) 0 else 156.dp.roundToPx().coerceAtMost(available / 2)
        val tabWidth = if (controls == null) (width - 2 * end).coerceAtLeast(0) else available - reserve
        val menu = children.first().measure(constraints.copy(minWidth = 0, maxWidth = tabWidth))
        // Keep the tabs centered while there is room. For a crowded menu, shift them
        // only as far as needed and let their existing horizontal scroll take over.
        val menuStart = maxOf((width - menu.width) / 2, start + reserve)
        val playerWidth = (menuStart - start - 6.dp.roundToPx()).coerceIn(0, 224.dp.roundToPx())
        val player = controls?.measure(constraints.copy(minWidth = 0, maxWidth = playerWidth))
        val height = maxOf(menu.height, player?.height ?: 0)
        layout(width, height) {
            menu.placeRelative(menuStart, (height - menu.height) / 2)
            player?.placeRelative(start, (height - player.height) / 2)
        }
    }
}

@Composable
private fun TrackControls(
    track: Track?,
    contentFocus: FocusRequester,
    tabFocus: FocusRequester
) {
    var focused by remember { mutableStateOf<TrackControl?>(null) }
    // Check before removing the focused node. Its onFocusChanged will report
    // focus loss during removal, before a disposal callback could see it.
    val losingFocus = when (focused) {
        TrackControl.Toggle -> track?.toggle != true
        TrackControl.Next -> track?.next != true
        TrackControl.Title -> track == null
        null -> false
    }
    if (losingFocus) SideEffect {
        focused = null
        tabFocus.requestFocus()
    }
    if (track == null) return
    fun control(button: TrackControl) = Modifier.focusProperties { down = contentFocus }
        .onFocusChanged {
            if (it.isFocused) focused = button else if (focused == button) focused = null
        }
    Row(
        modifier = Modifier.background(Color.Black.copy(alpha = 0.72f), CircleShape).padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (track.toggle) {
            TopNavigationButton(
                label = stringResource(if (track.playing) R.string.cd_pause else R.string.cd_play),
                selected = false,
                onClick = { TvSessions.perform(track.token, if (track.playing) "pause" else "play") },
                modifier = control(TrackControl.Toggle),
                circular = true
            ) {
                Icon(if (track.playing) Icons.Default.Pause else Icons.Default.PlayArrow, null, Modifier.size(18.dp))
            }
        }
        if (track.next) {
            TopNavigationButton(
                label = stringResource(R.string.tv_next_track),
                selected = false,
                onClick = { TvSessions.perform(track.token, "next") },
                modifier = control(TrackControl.Next),
                circular = true
            ) {
                Icon(Icons.Default.SkipNext, null, Modifier.size(18.dp))
            }
        }
        TopNavigationButton(
            label = track.title,
            selected = false,
            onClick = { TvSessions.perform(track.token, "open") },
            modifier = control(TrackControl.Title).weight(1f, fill = false),
            role = Role.Button
        ) {
            key(track.token) {
                Text(
                    track.title,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, velocity = 32.dp),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
