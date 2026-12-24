package com.nuvio.tv.ui.screens.stream

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.debrid.cloudMagnet
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun Stream.canDownloadFile(): Boolean {
    if (isExternal() || isYouTube() || !behaviorHints?.clearKeys.isNullOrBlank()) return false
    if (serverTarget != null || usenet != null) return true
    val path = url?.toHttpUrlOrNull()?.encodedPath?.lowercase()
    if (path != null) return !path.endsWith(".m3u8") && !path.endsWith(".mpd")
    return isDirectDebrid() || (needsLocalDebridResolve() && debridCacheStatus?.state == StreamDebridCacheState.CACHED)
}

@Composable
internal fun SourceActions(
    stream: Stream, canPin: Boolean, downloadable: Boolean, vm: StreamScreenViewModel, dismiss: () -> Unit
) {
    val providers by vm.cloudDestinations.collectAsStateWithLifecycle(emptyList())
    var choosing by remember { mutableStateOf(false) }
    val cloud = remember(stream) { stream.cloudMagnet() != null }
    val actions = mutableListOf<Pair<String, () -> Unit>>()
    if (choosing) {
        providers.forEach { provider ->
            actions += provider.displayName to { dismiss(); vm.saveSource(stream, provider) }
        }
    } else {
        if (canPin) {
            actions += stringResource(R.string.tv_queue_add) to { dismiss(); vm.enqueueSource(stream, false) }
            actions += stringResource(R.string.tv_queue_next) to { dismiss(); vm.enqueueSource(stream, true) }
        }
        if (downloadable) actions += stringResource(R.string.tv_download_action) to { dismiss(); vm.saveSource(stream, null) }
        if (cloud && providers.isNotEmpty()) actions += stringResource(R.string.tv_cloud_action) to { choosing = true }
    }
    if (actions.isEmpty()) actions += stringResource(R.string.action_close) to dismiss
    DownloadActionDialog(
        title = stringResource(if (choosing) R.string.tv_cloud_action else R.string.tv_source_actions),
        detail = when {
            !cloud -> stringResource(R.string.tv_cloud_no_torrent)
            providers.isEmpty() -> stringResource(R.string.tv_cloud_setup)
            choosing -> stringResource(R.string.tv_cloud_scope)
            else -> stream.behaviorHints?.filename ?: stream.getDisplayNameOrNull() ?: stream.addonName
        },
        actions = actions,
        dismiss = { if (choosing) choosing = false else dismiss() }
    )
}

@Composable
internal fun DownloadActionDialog(
    title: String, detail: String, actions: List<Pair<String, () -> Unit>>, dismiss: () -> Unit
) {
    // The opening OK hold can repeat and finish in the dialog window. Require
    // a fresh press before activating a download or choosing a provider.
    key(title) {
        val first = remember { FocusRequester() }
        NuvioDialog(
            onDismiss = dismiss,
            title = title,
            width = 390.dp,
            contentPadding = 24.dp,
            contentSpacing = 12.dp,
            suppressFirstKeyUp = true
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(detail, color = NuvioTheme.extendedColors.textSecondary, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 5, overflow = TextOverflow.Ellipsis)
                actions.forEachIndexed { index, (label, action) ->
                    Button(onClick = action, modifier = Modifier.fillMaxWidth()
                        .then(if (index == 0) Modifier.focusRequester(first) else Modifier)) { Text(label) }
                }
            }
            LaunchedEffect(first) { first.requestFocus() }
        }
    }
}
