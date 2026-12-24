package com.nuvio.tv.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.core.player.StreamAutoPlayFallbackProgress
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.NightMode
import com.nuvio.tv.ui.screens.player.*

@Composable
internal fun MobileFallback(progress: StreamAutoPlayFallbackProgress, cancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(6.dp)) {
        Label(if (progress.remainingSeconds > 0) stringResource(R.string.autoplay_fallback_countdown, progress.remainingSeconds)
            else stringResource(R.string.autoplay_fallback_waiting), Modifier.weight(1f))
        Action(stringResource(R.string.autoplay_fallback_cancel), onClick = cancel)
    }
}

@Composable
internal fun MobileRecovery(state: PlayerUiState, send: (PlayerEvent) -> Unit) {
    if (state.showSwitchToMpvErrorAction && state.internalPlayerEngine != InternalPlayerEngine.MVP_PLAYER) {
        Action("Switch to MPV") { send(PlayerEvent.OnSwitchToMpvPlayer) }
    }
    if (state.canPlayWithoutAudio) Action("Play without audio") { send(PlayerEvent.OnPlayWithoutAudio) }
    IssueReport(state, send)
}

@Composable
private fun IssueReport(state: PlayerUiState, send: (PlayerEvent) -> Unit) {
    if (!state.playbackIssueReportsEnabled) return
    when (state.playbackIssueReportStatus) {
        PlaybackIssueReportStatus.Sending -> Label("Sending report…")
        PlaybackIssueReportStatus.Sent -> Label("Report sent " + state.playbackIssueReportId.orEmpty())
        else -> {
            state.playbackIssueReportError?.let { Label(it) }
            Action("Report playback issue") { send(PlayerEvent.OnReportPlaybackIssue) }
        }
    }
}

@Composable
internal fun MobilePlaybackTools(state: PlayerUiState, send: (PlayerEvent) -> Unit, close: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val target = if (state.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) "ExoPlayer" else "MPV"
        Action("Switch to $target for this video") {
            close()
            send(PlayerEvent.OnSwitchInternalPlayerEngine)
        }
        IssueReport(state, send)
        SectionTitle("Stream information")
        state.streamInfoData?.run {
            listOfNotNull(playerEngine, addonName, streamName, filename, fileSize?.let { "$it bytes" },
                videoCodec, videoDolbyVisionInfo, videoWidth?.let { "$it × $videoHeight" },
                videoFrameRate?.let { "$it fps" }, (fileBitrate ?: videoBitrate)?.let { "${it / 1000} kbps" },
                audioCodec, audioLanguage, audioChannels, audioSampleRate?.let { "$it Hz" },
                subtitleName, subtitleLanguage, subtitleCodec, subtitleSource, serverPlayback)
                .distinct().filter(String::isNotBlank).forEach { Label(it) }
        } ?: Label("No stream information available.")
    }
}

@Composable
internal fun AudioControls(state: PlayerUiState, send: (PlayerEvent) -> Unit) {
    Column {
        if (state.isAudioAmplificationAvailable) {
            Steps("Amplification", "${state.audioAmplificationDb} dB",
                { send(PlayerEvent.OnSetAudioAmplificationDb(state.audioAmplificationDb - 1)) },
                { send(PlayerEvent.OnSetAudioAmplificationDb(state.audioAmplificationDb + 1)) })
            TogglePreference("Remember amplification", state.persistAudioAmplification) {
                send(PlayerEvent.OnSetPersistAudioAmplification(it))
            }
        }
        if (state.isCenterMixAvailable) Steps("Centre mix", "${state.centerMixLevelDb} dB",
            { send(PlayerEvent.OnSetCenterMixLevelDb(state.centerMixLevelDb - 1)) },
            { send(PlayerEvent.OnSetCenterMixLevelDb(state.centerMixLevelDb + 1)) })
        if (state.isNightModeAvailable) {
            Label("Night mode")
            LazyRow { items(NightMode.entries) { mode ->
                Action(mode.name.lowercase().replace('_', ' '), selected = state.nightMode == mode) { send(PlayerEvent.OnSetNightMode(mode)) }
            } }
        }
    }
}

@Composable
internal fun SubtitleCuePicker(state: PlayerUiState, send: (PlayerEvent) -> Unit) {
    val back = { send(PlayerEvent.OnDismissSubtitleTimingDialog) }
    TouchSheet(back) {
        BrowseHeading("Subtitle sync", back)
        Label("Tap Capture when you hear a line, then select that line below.", small = true)
        Action("Capture now") { send(PlayerEvent.OnCaptureSubtitleAutoSyncTime) }
        state.subtitleAutoSyncCapturedVideoMs?.let { Label("Captured at " + mobilePlaybackTime(it)) }
        if (state.subtitleAutoSyncLoading) Label("Loading subtitles…")
        state.subtitleAutoSyncError?.let { Label(it) }
        if (state.subtitleAutoSyncCues.isEmpty() && !state.subtitleAutoSyncLoading) {
            Action("Reload subtitles") { send(PlayerEvent.OnReloadSubtitleAutoSyncCues) }
        }
        val cues = state.subtitleAutoSyncCues
        val list = rememberLazyListState()
        LaunchedEffect(state.subtitleAutoSyncCapturedVideoMs, cues) {
            val time = state.subtitleAutoSyncCapturedVideoMs ?: return@LaunchedEffect
            val index = cues.indexOfFirst { it.endTimeMs >= time - state.subtitleDelayMs }
            if (cues.isNotEmpty()) list.scrollToItem(((if (index < 0) cues.lastIndex else index) - 2).coerceAtLeast(0))
        }
        LazyColumn(state = list) {
            items(cues) { cue ->
                Action(mobilePlaybackTime(cue.startTimeMs) + "  " + cue.text, Modifier.fillMaxWidth()) {
                    send(PlayerEvent.OnApplySubtitleAutoSyncCue(cue.startTimeMs))
                }
            }
        }
    }
}

@Composable
internal fun SubtitleAppearance(state: PlayerUiState, send: (PlayerEvent) -> Unit) {
    val style = state.editableSubtitleStyle
    val fonts = rememberSubtitleFonts()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label("Font")
        LazyRow { items(subtitleFontIds(fonts)) { id ->
            Action(subtitleFontLabel(id, fonts), selected = id == style.fontId) { send(PlayerEvent.OnSetSubtitleFont(id)) }
        } }
        ColourOptions("Text colour", style.textColor) { send(PlayerEvent.OnSetSubtitleTextColor(it)) }
        if (style.outlineEnabled) ColourOptions("Outline colour", style.outlineColor) { send(PlayerEvent.OnSetSubtitleOutlineColor(it)) }
        ColourOptions("Background colour", style.backgroundColor, true) { send(PlayerEvent.OnSetSubtitleBackgroundColor(it)) }
        TogglePreference("Shadow", style.shadowEnabled) { send(PlayerEvent.OnSetSubtitleShadowEnabled(it)) }
        if (style.hdrStyleEnabled) Steps("HDR brightness", "${style.hdrBrightness}%",
            { send(PlayerEvent.OnSetSubtitleHdrBrightness((style.hdrBrightness - 10).coerceAtLeast(0))) },
            { send(PlayerEvent.OnSetSubtitleHdrBrightness((style.hdrBrightness + 10).coerceAtMost(100))) })
    }
}

@Composable
private fun ColourOptions(title: String, value: Int, background: Boolean = false, select: (Int) -> Unit) {
    Label(title)
    val colours = listOf("White" to -1, "Yellow" to -256, "Black" to -16777216, "Cyan" to -16711681, "Green" to -16711936)
    LazyRow {
        if (background) {
            item { Action("Clear", selected = value == 0) { select(0) } }
            item { Action("Dim", selected = value == 0x80000000.toInt()) { select(0x80000000.toInt()) } }
        }
        items(colours) { (label, colour) -> Action(label, selected = colour == value) { select(colour) } }
    }
}
