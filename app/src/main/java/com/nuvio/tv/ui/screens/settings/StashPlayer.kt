package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.nuvio.tv.R
import com.nuvio.tv.data.stash.StashClient
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.ambient.AmbientDialogEffect
import com.nuvio.tv.ui.screens.ambient.LocalAmbientIdleController
import kotlinx.coroutines.delay

internal val LocalIsolatedCastControl = staticCompositionLocalOf<
    (@Composable (okhttp3.OkHttpClient, String, Map<String, String>, Player) -> Unit)?
> { null }

/** The paired remote gets a neutral label and transport state. No scene metadata leaves Stash. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun StashPlayer(client: StashClient, stream: String?, onBack: () -> Unit) {
    // A phone is a Connect controller. Local phone playback must not replace its paired TV session.
    if (com.nuvio.tv.ui.theme.LocalTouchSettings.current) {
        IsolatedPlayer(client.http, stream, onBack = onBack)
        return
    }
    val connect: com.nuvio.tv.ui.components.ConnectViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    IsolatedPlayer(client.http, stream, remote = { player ->
        StashRemoteControls(player, connect.receiver, onBack)
    }, onBack = onBack)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun IsolatedPlayer(
    http: okhttp3.OkHttpClient,
    stream: String?,
    headers: Map<String, String> = emptyMap(),
    secure: Boolean = false,
    remote: (@Composable (Player) -> Unit)? = null,
    onBack: () -> Unit
) {
    var failed by remember { mutableStateOf(false) }
    if (failed || stream == null) {
        NuvioDialog(onDismiss = onBack, title = stringResource(if (secure) R.string.private_play_error else R.string.stash_playback_error)) {
            SettingsDialogActionRow {
                SettingsDialogActionButton(stringResource(R.string.action_back), onBack)
            }
        }
        return
    }
    Dialog(onDismissRequest = onBack, properties = DialogProperties(
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
        securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit
    )) {
        AmbientDialogEffect(onBack)
        val context = LocalContext.current
        val player = remember(stream) {
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(http).setDefaultRequestProperties(headers)))
                .setAudioAttributes(AudioAttributes.DEFAULT, true)
                .build()
        }
        DisposableEffect(player) {
            val busy = com.nuvio.tv.core.player.PlayerSessionTracker.open()
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { failed = true }
            })
            player.setMediaItem(MediaItem.fromUri(stream))
            player.prepare()
            player.play()
            onDispose {
                busy.close()
                player.release()
            }
        }
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
        val ambient = LocalAmbientIdleController.current
        LaunchedEffect(player, ambient) {
            if (ambient != null) while (true) {
                if (player.isPlaying) ambient.onInteraction()
                delay(10_000L)
            }
        }
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize().background(Color.Black),
                factory = {
                    PlayerView(it).apply {
                        this.player = player
                        keepScreenOn = true
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                        useController = false
                        isFocusable = false
                        descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    }
                },
                onRelease = { it.player = null }
            )
            IsolatedPlayerControls(player, onBack) { position ->
                IsolatedSeekPreview(http, stream, headers, player.videoFormat, position)
            }
            LocalIsolatedCastControl.current?.let { control ->
                androidx.compose.foundation.layout.Box(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp)) {
                    control(http, stream, headers, player)
                }
            }
            remote?.invoke(player)
        }
    }
}
