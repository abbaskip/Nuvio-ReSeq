package com.nuvio.tv.ui.screens.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.addon.QrCodeOverlay
import com.nuvio.tv.ui.theme.LocalTouchSettings

internal enum class UsenetSettingsSection(
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    val icon: ImageVector
) {
    PROVIDERS(R.string.usenet_section_providers, R.string.usenet_section_none, Icons.Default.Dns),
    INDEXERS(R.string.usenet_section_indexers, R.string.usenet_section_none, Icons.Default.Search),
    SEARCH(R.string.usenet_section_search, R.string.usenet_section_search_desc, Icons.Default.FilterList),
    PLAYBACK(R.string.usenet_section_playback, R.string.usenet_section_playback_desc, Icons.Default.Tune),
    DIAGNOSTICS(R.string.usenet_section_diagnostics, R.string.usenet_section_diagnostics_desc, Icons.Default.Insights)
}

@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
internal fun UsenetSettingsContent(
    initialFocusRequester: FocusRequester,
    sourcesViewModel: UsenetSourcesViewModel = hiltViewModel()
) {
    val touch = LocalTouchSettings.current
    DisposableEffect(sourcesViewModel) {
        onDispose {
            sourcesViewModel.stopPhoneSetup()
            sourcesViewModel.closeTune()
        }
    }
    val playback by sourcesViewModel.playback.collectAsStateWithLifecycle()
    val sources by sourcesViewModel.uiState.collectAsStateWithLifecycle()
    val indexerStatuses by sourcesViewModel.indexerStatuses.collectAsStateWithLifecycle()
    val stats by sourcesViewModel.stats.collectAsStateWithLifecycle()
    val phoneSetup by sourcesViewModel.phoneSetup.collectAsStateWithLifecycle()
    val providerTune by sourcesViewModel.providerTune.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    // Opens what still has to be set up; everything else starts closed.
    var expandedNames by rememberSaveable(sources.profileId, sources.loaded) {
        mutableStateOf(buildList {
            if (sources.loaded && sources.configuration.providers.isEmpty()) add(UsenetSettingsSection.PROVIDERS.name)
            if (sources.loaded && sources.configuration.indexers.isEmpty()) add(UsenetSettingsSection.INDEXERS.name)
        })
    }
    val expanded = UsenetSettingsSection.entries.filterTo(mutableSetOf()) { it.name in expandedNames }
    // The entry focus is requested once; before the sources load it lands on the playback header.
    val startedUnloaded = remember { !sources.loaded }
    var entryFocusPending by remember { mutableStateOf(startedUnloaded) }
    var playbackHasFocus by remember { mutableStateOf(false) }
    val toggle = { section: UsenetSettingsSection ->
        expandedNames = if (section.name in expandedNames) expandedNames - section.name else expandedNames + section.name
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().then(if (touch) Modifier.imePadding() else Modifier),
            contentPadding = if (touch) PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 20.dp)
                else PaddingValues(0.dp),
            verticalArrangement = Arrangement.spacedBy(if (touch) 8.dp else 14.dp)
        ) {
            item(key = "header") {
                val summary = stringResource(R.string.usenet_settings_summary)
                if (touch) {
                    androidx.compose.material3.Text(
                        text = summary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    SettingsDetailHeader(title = stringResource(R.string.usenet_title), subtitle = summary)
                }
            }
            item(key = "usenet_sources") {
                key(sources.profileId) {
                    if (sources.loaded) UsenetSourcesCard(sources.configuration,
                        update = { sourcesViewModel.update(it, sources.profileId) },
                        testIndexer = sourcesViewModel::test,
                        testProvider = sourcesViewModel::testProvider,
                        tuneProvider = sourcesViewModel::openTune,
                        setUpFromPhone = if (touch) null else sourcesViewModel::startPhoneSetup,
                        editLocalRanking = if (touch) sourcesViewModel::startLocalRankingEditor else null,
                        phoneSetupOpen = phoneSetup != null,
                        indexerStatuses = indexerStatuses,
                        globalSearchAgent = playback.searchAgent,
                        globalDownloadAgent = playback.downloadAgent,
                        initialFocusRequester = initialFocusRequester,
                        expanded = expanded,
                        onToggleSection = toggle,
                        takeEntryFocus = { entryFocusPending.also { entryFocusPending = false } && playbackHasFocus })
                    if (sources.error) Text(stringResource(R.string.usenet_sources_save_error))
                    providerTune?.let { tune ->
                        ProviderTuneDialog(tune, sources.configuration.providers.find { it.id == tune.providerId },
                            onStart = sourcesViewModel::startTune, onStop = sourcesViewModel::stopTune,
                            onApply = sourcesViewModel::applyTune, onDismiss = sourcesViewModel::closeTune)
                    }
                }
            }
            item(key = "usenet_settings") {
                Box(Modifier.onFocusChanged { playbackHasFocus = it.hasFocus }) {
                    UsenetSettingsSection(UsenetSettingsSection.PLAYBACK, expanded, toggle,
                        focusRequester = initialFocusRequester.takeUnless { sources.loaded }) {
                        SettingsToggleRow(
                            title = stringResource(R.string.usenet_self_hosted),
                            subtitle = "Allow Direct Usenet to connect to NNTP servers on your local network.",
                            checked = playback.allowPrivateNetwork,
                            onToggle = { sourcesViewModel.updatePlayback(playback.copy(allowPrivateNetwork = !playback.allowPrivateNetwork)) }
                        )
                        UsenetEngineSettings(playback, sourcesViewModel::updatePlayback)
                        SourceField("Search/API User-Agent", playback.searchUserAgent,
                            { value -> if (com.nuvio.tv.core.usenet.isValidUserAgent(value))
                                sourcesViewModel.updatePlayback(playback.copy(searchUserAgent = value)) })
                        SourceField("NZB download User-Agent", playback.downloadUserAgent,
                            { value -> if (com.nuvio.tv.core.usenet.isValidUserAgent(value))
                                sourcesViewModel.updatePlayback(playback.copy(downloadUserAgent = value)) })
                    }
                }
            }
            item(key = "usenet_diagnostics") {
                // Only the header: the reports stay separate lazy items so the remote can reach each one.
                val open = UsenetSettingsSection.DIAGNOSTICS in expanded
                val section = UsenetSettingsSection.DIAGNOSTICS
                SettingsCollapsibleHeader(
                    title = stringResource(section.title),
                    description = stringResource(section.description),
                    expanded = open,
                    onToggle = { toggle(section) },
                    icon = section.icon
                )
            }
            if (UsenetSettingsSection.DIAGNOSTICS in expanded) {
                usenetStatsCardItems(sources.configuration.indexers, sources.configuration.providers, stats,
                    onPeriod = sourcesViewModel::setStatsPeriod,
                    onContent = sourcesViewModel::setStatsContent,
                    onReset = sourcesViewModel::resetStats)
            }
        }
        if (!touch) SettingsVerticalScrollIndicators(state = listState)
        phoneSetup?.let { setup ->
            QrCodeOverlay(
                qrBitmap = setup.qrCode,
                serverUrl = setup.url,
                instruction = setup.lastSaved?.let { stringResource(R.string.usenet_phone_saved_on_tv, it) }
                    ?: stringResource(R.string.usenet_phone_qr_instruction),
                onClose = sourcesViewModel::stopPhoneSetup
            )
        }
    }
}

@Composable
internal fun UsenetSettingsSection(
    section: UsenetSettingsSection,
    expanded: Set<UsenetSettingsSection>,
    onToggle: (UsenetSettingsSection) -> Unit,
    description: String = stringResource(section.description),
    focusRequester: FocusRequester? = null,
    content: @Composable ColumnScope.() -> Unit
) = SettingsCollapsibleSection(
    title = stringResource(section.title),
    description = description,
    icon = section.icon,
    expanded = section in expanded,
    onToggle = { onToggle(section) },
    focusRequester = focusRequester,
    content = content
)
