package com.nuvio.tv.ui.screens.settings

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.livetv.tvheadend.HtspGrowingRecording
import com.nuvio.tv.livetv.tvheadend.HtspLiveDataSource
import com.nuvio.tv.livetv.tvheadend.HtspLiveSession
import com.nuvio.tv.livetv.tvheadend.HtspLiveState
import com.nuvio.tv.livetv.tvheadend.HtspRecordingSession
import com.nuvio.tv.livetv.tvheadend.TvheadendChannel
import com.nuvio.tv.livetv.tvheadend.TvheadendClient
import com.nuvio.tv.livetv.tvheadend.TvheadendDvrEntry
import com.nuvio.tv.livetv.tvheadend.TvheadendProgramme
import com.nuvio.tv.livetv.tvheadend.TvheadendServer
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.ambient.AmbientDialogEffect
import com.nuvio.tv.ui.screens.ambient.LocalAmbientIdleController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface TvheadendPlayback {
    data class Live(val channel: TvheadendChannel, val programme: TvheadendProgramme?) : TvheadendPlayback
    data class Recording(val entry: TvheadendDvrEntry) : TvheadendPlayback
}

@OptIn(UnstableApi::class)
@Composable
internal fun TvheadendPlayer(server: TvheadendServer, client: TvheadendClient, media: TvheadendPlayback, onBack: () -> Unit) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        AmbientDialogEffect(onBack)
        var useHttp by remember(media) { mutableStateOf(media is TvheadendPlayback.Recording && !media.entry.recording) }
        var attempt by remember(media) { mutableStateOf(0) }
        androidx.compose.runtime.key(media, useHttp, attempt) {
            TvheadendPlayerSession(server, client, media, useHttp, onBack,
                retry = { attempt++ }, switchTransport = { useHttp = !useHttp })
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun TvheadendPlayerSession(server: TvheadendServer, client: TvheadendClient, media: TvheadendPlayback,
    useHttp: Boolean, onBack: () -> Unit, retry: () -> Unit, switchTransport: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val transport = remember { (media as? TvheadendPlayback.Live)?.takeUnless { useHttp }?.let { HtspLiveSession(server, it.channel) } }
    val recordingSession = remember { if (media is TvheadendPlayback.Recording && !useHttp) HtspRecordingSession(server) else null }
    val shift = transport?.state?.collectAsStateWithLifecycle()?.value ?: HtspLiveState()
    val player = remember {
        ExoPlayer.Builder(context).setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1500, 5000, 700, 1000)
                .setTargetBufferBytes(6 * 1024 * 1024).build()).build()
    }
    val source = remember {
        when {
            transport != null -> ProgressiveMediaSource.Factory({ HtspLiveDataSource(transport) })
                .createMediaSource(MediaItem.fromUri("htsp://tvheadend/live.ts"))
            media is TvheadendPlayback.Recording && recordingSession != null -> ProgressiveMediaSource.Factory({ HtspGrowingRecording(recordingSession, media.entry) })
                .createMediaSource(MediaItem.fromUri("htsp://tvheadend/recording"))
            else -> {
                val url = when (media) {
                    is TvheadendPlayback.Live -> client.liveUrl(media.channel)
                    is TvheadendPlayback.Recording -> client.recordingUrl(media.entry.id)
                }
                ProgressiveMediaSource.Factory(OkHttpDataSource.Factory(client.http)).createMediaSource(MediaItem.fromUri(url.toString()))
            }
        }
    }
    var playing by remember { mutableStateOf(true) }
    var seekable by remember { mutableStateOf(false) }
    var seeking by remember { mutableStateOf(false) }
    var settingSpeed by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var recordPrompt by remember { mutableStateOf(false) }
    var recordingRequested by remember { mutableStateOf(false) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }
    var showTracks by remember { mutableStateOf(false) }
    val controlsFocus = remember { FocusRequester() }
    val overlayFocus = remember { FocusRequester() }
    DisposableEffect(player) {
        val busy = PlayerSessionTracker.open()
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { failed = true; controls = true }
            override fun onEvents(player: Player, events: Player.Events) {
                seekable = player.isCurrentMediaItemSeekable
                tracks = player.currentTracks
            }
        }
        player.addListener(listener)
        val worker = transport?.let { stream -> Thread(stream::run, "Tvheadend live playback").apply { isDaemon = true; start() } }
        player.setMediaSource(source)
        player.prepare()
        player.play()
        onDispose {
            transport?.close()
            recordingSession?.close()
            worker?.interrupt()
            player.removeListener(listener)
            player.release()
            busy.close()
        }
    }
    // Releasing the session on standby also releases the tuner and works with one-stream accounts.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onBack() }
    val ambient = LocalAmbientIdleController.current
    LaunchedEffect(player, ambient) {
        if (ambient != null) while (true) {
            if (player.isPlaying) ambient.onInteraction()
            delay(10_000)
        }
    }
    LaunchedEffect(transport, playing, seeking) {
        if (transport != null && playing && !seeking) while (true) {
            delay(3000)
            transport.checkPlaybackTimeout()
        }
    }
    LaunchedEffect(shift.error) {
        if (shift.error != null) controls = true
    }
    LaunchedEffect(controls, failed) {
        if (controls) controlsFocus.requestFocus() else overlayFocus.requestFocus()
    }

    val canPause = media is TvheadendPlayback.Recording || shift.timeshift

    fun setPaused(paused: Boolean) {
        if (!canPause || failed || seeking || settingSpeed || paused == !playing) return
        playing = !paused
        if (paused) player.pause() else player.play()
        if (shift.timeshift && transport != null) {
            settingSpeed = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { transport.speed(paused) }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { notice = "Tvheadend could not change playback speed." }
                finally { settingSpeed = false }
            }
        }
    }

    fun seek(deltaMs: Long) {
        if (failed || seeking || settingSpeed) return
        if (transport == null) {
            if (seekable) player.seekTo((player.currentPosition + deltaMs).coerceAtLeast(0))
            return
        }
        if (!shift.canSeek) return
        seeking = true
        notice = null
        player.stop()
        scope.launch {
            try {
                if (!transport.skip(deltaMs * 1000)) notice = "Tvheadend could not seek to that position."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice = "Tvheadend could not seek to that position." }
            seeking = false
            // Use a fresh source so decoder buffers and extractor timestamps are flushed.
            player.setMediaSource(ProgressiveMediaSource.Factory({ HtspLiveDataSource(transport) })
                .createMediaSource(MediaItem.fromUri("htsp://tvheadend/live.ts")))
            player.prepare()
            player.playWhenReady = playing
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.MediaPlayPause -> { setPaused(playing); true }
            Key.MediaPlay -> { setPaused(false); true }
            Key.MediaPause -> { setPaused(true); true }
            Key.MediaStop -> { onBack(); true }
            Key.MediaRewind -> { seek(-30_000); true }
            Key.MediaFastForward -> { seek(30_000); true }
            Key.MediaRecord -> if (media is TvheadendPlayback.Live) { if (!recordingRequested) recordPrompt = true; true } else false
            Key.DirectionCenter, Key.Enter -> if (!controls) { controls = true; true } else false
            else -> false
        }
    }) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { viewContext ->
            PlayerView(viewContext).apply {
                this.player = player
                keepScreenOn = true
                useController = false
                isFocusable = false
                descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            }
        }, onRelease = { it.player = null })
        if (!controls) {
            androidx.tv.material3.Button(onClick = { controls = true }, modifier = Modifier.align(Alignment.BottomEnd)
                .padding(12.dp).focusRequester(overlayFocus)) { Text("Controls") }
        } else Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.83f)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(when (media) { is TvheadendPlayback.Live -> media.channel.name; is TvheadendPlayback.Recording -> media.entry.title }, color = Color.White)
            val summary = shift.error ?: if (failed) "Tvheadend playback failed." else notice ?: when {
                seeking -> "Seeking on Tvheadend…"
                shift.canSeek -> "Server timeshift · ${shift.behindLive / 1_000_000} s behind live"
                shift.timeshift -> "Server timeshift · waiting for buffer"
                media is TvheadendPlayback.Live && useHttp -> "Live via HTTP"
                media is TvheadendPlayback.Recording -> "Recording on Tvheadend"
                else -> "Live on Tvheadend · server timeshift unavailable"
            }
            Text(summary, color = Color.White)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.tv.material3.Button(onClick = if (failed || shift.error != null) retry else if (!canPause) ({ controls = false }) else ({ setPaused(playing) }),
                    modifier = Modifier.focusRequester(controlsFocus)) {
                    Text(if (failed || shift.error != null) "Retry" else if (!canPause) "Hide controls" else if (playing) "Pause" else "Play")
                }
                if (shift.canSeek || (media is TvheadendPlayback.Recording && seekable)) {
                    androidx.tv.material3.Button(onClick = { seek(-30_000) }) { Text("−30 s") }
                    androidx.tv.material3.Button(onClick = { seek(30_000) }) { Text("+30 s") }
                }
                if (shift.canSeek && shift.behindLive > 2_000_000L) {
                    androidx.tv.material3.Button(onClick = { seek(7_200_000) }) { Text("Live edge") }
                }
                if (media is TvheadendPlayback.Live && !failed && !recordingRequested) {
                    androidx.tv.material3.Button(onClick = { recordPrompt = true }) { Text("Record") }
                }
                if (tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_TEXT }) {
                    androidx.tv.material3.Button(onClick = { showTracks = true }) { Text("Tracks") }
                }
                if (media is TvheadendPlayback.Live || (media is TvheadendPlayback.Recording && media.entry.recording)) {
                    androidx.tv.material3.Button(onClick = switchTransport) { Text(if (useHttp) "Use HTSP" else "Use HTTP") }
                }
                if (!failed && canPause) {
                    androidx.tv.material3.Button(onClick = { controls = false }) { Text("Hide") }
                }
                androidx.tv.material3.Button(onClick = onBack) { Text("Close") }
            }
        }
    }

    if (showTracks) TvheadendTracks(player, tracks) { showTracks = false }
    if (recordPrompt && media is TvheadendPlayback.Live) {
        val programme = media.programme?.takeIf { it.stop > System.currentTimeMillis() / 1000 }
        NuvioDialog(onDismiss = { recordPrompt = false }, title = "Record on Tvheadend",
            subtitle = programme?.title ?: "${media.channel.name} for the next hour") {
            SettingsDialogActionRow {
                SettingsDialogActionButton("Back", { recordPrompt = false })
                SettingsDialogActionButton("Record", {
                    recordPrompt = false
                    recordingRequested = true
                    scope.launch {
                        try {
                            if (programme?.recordingId?.isNotBlank() == true) {
                                notice = "This programme already has a Tvheadend recording."
                            } else if (programme != null) {
                                client.record(programme)
                                notice = "Recording requested on Tvheadend."
                            } else {
                                val now = System.currentTimeMillis() / 1000
                                client.record(media.channel, media.channel.name, now, now + 3600)
                                notice = "Recording requested on Tvheadend."
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { notice = tvheadendMessage(e); recordingRequested = false }
                    }
                })
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun TvheadendTracks(player: Player, tracks: Tracks, close: () -> Unit) {
    NuvioDialog(onDismiss = close, title = "Audio and subtitles") {
        LazyColumn(Modifier.heightIn(max = 300.dp)) {
            item {
                SettingsActionRow("Subtitles off", onClick = {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                    close()
                })
            }
            tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_TEXT }.forEach { group ->
                for (index in 0 until group.length) if (group.isTrackSupported(index)) item {
                    val format = group.getTrackFormat(index)
                    val type = if (group.type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitle"
                    val name = format.label ?: format.language ?: format.sampleMimeType ?: "Track ${index + 1}"
                    SettingsActionRow("$type · $name", if (group.isTrackSelected(index)) "Selected" else null, onClick = {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(group.type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
                        close()
                    })
                }
            }
        }
    }
}
