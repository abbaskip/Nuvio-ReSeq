package com.nuvio.tv.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.core.streams.StreamBadgePlacement
import com.nuvio.tv.core.torrent.*
import com.nuvio.tv.livetv.thumbs.SeekThumbSettings
import com.nuvio.tv.ui.screens.settings.*
import com.nuvio.tv.ui.theme.LocalTouchSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun MobileDebridSettings(vm: DebridSettingsViewModel = hiltViewModel()) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalTouchSettings provides true) { DebridSettingsContent(vm) }
    DisposableEffect(vm) { onDispose { vm.stopFormatterQrMode() } }
    state.formatterServerUrl?.let { MobileSettingsEditor(it, stringResource(R.string.debrid_formatter_title), vm::stopFormatterQrMode) }
}

@Composable
internal fun MobileBadgeSettings(vm: LayoutSettingsViewModel = hiltViewModel()) {
    val state by vm.streamBadgeUiState.collectAsStateWithLifecycle()
    val settings = state.settings
    SectionTitle("Source badges")
    TogglePreference("Show add-on logos", settings.showAddonLogo, vm::setShowAddonLogo)
    TogglePreference("Show file sizes", settings.showFileSizeBadges, vm::setShowFileSizeBadges)
    Row {
        StreamBadgePlacement.entries.forEach { placement ->
            Action(if (placement == StreamBadgePlacement.TOP) "Above title" else "Below title",
                selected = settings.badgePlacement == placement) { vm.setStreamBadgePlacement(placement) }
        }
    }
    Action("Edit badge rules") { vm.startStreamBadgeQrMode(localOnly = true) }
    state.serverError?.let { Label(it) }
    DisposableEffect(vm) { onDispose { vm.stopStreamBadgeQrMode() } }
    state.serverUrl?.let { MobileSettingsEditor(it, "Badge rules", vm::stopStreamBadgeQrMode) }
}

@Composable
internal fun MobilePreviewSettings(advanced: AdvancedSettingsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    LaunchedEffect(context) { withContext(Dispatchers.IO) { SeekThumbSettings.load(context) } }
    val previews by SeekThumbSettings.values.collectAsStateWithLifecycle()
    val state by advanced.uiState.collectAsStateWithLifecycle()
    SectionTitle("Player tools")
    TogglePreference("Show seek previews", previews.enabled) { enabled ->
        SeekThumbSettings.update(context) { it.copy(enabled = enabled) }
    }
    if (previews.enabled) {
        TogglePreference("Generate previews for 4K video", previews.include4k) { enabled ->
            SeekThumbSettings.update(context) { it.copy(include4k = enabled) }
        }
    }
    TogglePreference("Show playback issue report buttons", state.playbackIssueReportsEnabled) {
        advanced.onEvent(AdvancedSettingsEvent.SetPlaybackIssueReportsEnabled(it))
    }
}

@Composable
internal fun MobileP2pSettings(viewModel: PlaybackSettingsViewModel) {
    val torrentSettings by viewModel.torrentSettingsFlow.collectAsStateWithLifecycle(initialValue = TorrentSettingsData())
    val torrentCacheState by viewModel.torrentCacheState.collectAsStateWithLifecycle()
    val torrentState by viewModel.torrentState.collectAsStateWithLifecycle()
    var torrentCacheClearResult by remember { mutableStateOf<TorrentCacheClearResult?>(null) }
    var torrentCacheClearFailed by remember { mutableStateOf(false) }
    val torrentCacheClearAvailable = torrentState !is TorrentState.Connecting &&
        torrentState !is TorrentState.Streaming &&
        !torrentCacheState.isClearing
    val p2p = P2pSettingsUi(
        enabled = torrentSettings.p2pEnabled,
        hideStats = torrentSettings.hideTorrentStats,
        profile = torrentSettings.torrentProfile,
        cacheSize = torrentSettings.cacheSize,
        cacheSummary = torrentCacheSummary(
            cacheState = torrentCacheState,
            clearAvailable = torrentCacheClearAvailable,
            clearResult = torrentCacheClearResult,
            clearFailed = torrentCacheClearFailed
        ),
        cacheClearEnabled = torrentCacheClearAvailable
    )
    val scope = rememberCoroutineScope()
    val onUpdate: PlaybackSettingsUpdate = { block -> scope.launch { viewModel.block() } }
    var dialog by remember { mutableStateOf<PlaybackDialog?>(null) }
    SectionTitle("Peer-to-peer playback")
    CompositionLocalProvider(LocalTouchSettings provides true) {
        PlaybackP2pSection(p2p, onUpdate, { dialog = it }) {
            scope.launch {
                torrentCacheClearFailed = false
                torrentCacheClearResult = null
                runCatching { viewModel.clearTorrentCache() }
                    .onSuccess { torrentCacheClearResult = it }
                    .onFailure { torrentCacheClearFailed = true }
            }
        }
        P2pSettingsDialogs(dialog, p2p, onUpdate) { dialog = null }
    }
    if (dialog == PlaybackDialog.P2P_CONSENT) AlertDialog(
        onDismissRequest = { dialog = null },
        title = { Text(stringResource(R.string.p2p_consent_title)) },
        text = { Text(stringResource(R.string.p2p_consent_body), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { viewModel.setP2pEnabled(true); dialog = null }) {
            Text(stringResource(R.string.p2p_consent_enable))
        } },
        dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.p2p_consent_cancel)) } }
    )
}
