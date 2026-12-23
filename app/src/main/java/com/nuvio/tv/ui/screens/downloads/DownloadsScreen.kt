package com.nuvio.tv.ui.screens.downloads

import android.os.Environment
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.LocalOpenSidebar
import com.nuvio.tv.R
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.mobile.MobileOfflineMedia
import com.nuvio.tv.mobile.OfflineFile
import com.nuvio.tv.ui.screens.stream.DownloadActionDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

@HiltViewModel
internal class DownloadsViewModel @Inject constructor(
    val media: MobileOfflineMedia, profiles: ProfileManager
) : ViewModel() {
    val profile = profiles.activeProfileId
}

@Composable
internal fun DownloadsScreen(onPlay: (String) -> Unit, vm: DownloadsViewModel = hiltViewModel()) {
    val profile by vm.profile.collectAsStateWithLifecycle()
    key(profile) { DownloadsForProfile(profile, vm.media, onPlay) }
}

@Composable
private fun DownloadsForProfile(profile: Int, media: MobileOfflineMedia, onPlay: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved by remember { media.observeSaved(profile) }.collectAsStateWithLifecycle(initialValue = null)
    val transfers by media.transfers.collectAsStateWithLifecycle()
    val entries = saved ?: return
    val pending = transfers.values.filter { status ->
        status.video.profile == profile && entries.none { it.downloadedVideo.key == status.video.key }
    }
    var remove by remember { mutableStateOf<OfflineFile?>(null) }
    val first = remember { FocusRequester() }
    val free by produceState<Long?>(null, entries, pending.size) {
        value = withContext(Dispatchers.IO) { context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.usableSpace }
    }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    fun error(message: Int) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    fun firstItem(firstRow: Boolean) = if (firstRow) Modifier.focusRequester(first) else Modifier
    val empty = entries.isEmpty() && pending.isEmpty()
    Column(Modifier.fillMaxSize().background(NuvioTheme.colors.Background)
        .padding(start = 56.dp, end = 48.dp, top = 28.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tv_downloads), style = MaterialTheme.typography.headlineMedium,
                color = NuvioTheme.colors.TextPrimary, modifier = Modifier.weight(1f))
            free?.let { Text(stringResource(R.string.tv_download_free, size(it)), color = NuvioTheme.extendedColors.textSecondary) }
        }
        if (empty) {
            Text(stringResource(R.string.tv_download_empty), color = NuvioTheme.extendedColors.textSecondary,
                modifier = Modifier.padding(vertical = 20.dp))
            Button(onClick = LocalOpenSidebar.current, modifier = firstItem(true)) { Text(stringResource(R.string.tv_download_close)) }
        }
        LazyColumn(contentPadding = PaddingValues(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(pending, key = { _, status -> status.video.key }) { index, status ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(status.video.label, color = NuvioTheme.colors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(status.text, color = NuvioTheme.extendedColors.textSecondary)
                    }
                    Button(onClick = {
                        if (status.active) status.job?.cancel()
                        else media.transfers.update { it - status.video.key }
                    }, modifier = firstItem(index == 0)) {
                        Text(stringResource(if (status.active) R.string.tv_download_cancel else R.string.tv_download_dismiss))
                    }
                }
            }
            itemsIndexed(entries, key = { _, entry -> entry.downloadedVideo.key }) { index, entry ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    entry.artwork?.let { AsyncImage(it, null, Modifier.size(46.dp, 68.dp)) }
                    Column(Modifier.weight(1f)) {
                        Text(entry.video.label, color = NuvioTheme.colors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(size(entry.length), color = NuvioTheme.extendedColors.textSecondary)
                    }
                    Button(onClick = {
                        scope.launch {
                            val route = withContext(Dispatchers.IO) { media.localRoute(entry.video) }
                            if (route != null) onPlay(route) else {
                                error(R.string.tv_download_missing)
                                media.changes.update { it + 1 }
                            }
                        }
                    }, modifier = firstItem(index == 0 && pending.isEmpty())) { Text(stringResource(R.string.tv_download_play)) }
                    Button(onClick = { remove = entry }) { Text(stringResource(R.string.tv_download_remove)) }
                }
            }
        }
    }
    LaunchedEffect(empty) { runCatching { first.requestFocus() } }
    remove?.let { entry ->
        DownloadActionDialog(stringResource(R.string.tv_download_confirm), entry.video.label, listOf(
            stringResource(R.string.tv_download_keep) to { remove = null },
            stringResource(R.string.tv_download_remove) to {
                remove = null
                scope.launch {
                    try { withContext(Dispatchers.IO) { media.remove(entry) } }
                    catch (_: IOException) { error(R.string.tv_download_delete_failed) }
                }
                Unit
            }
        ), dismiss = { remove = null })
    }
}
