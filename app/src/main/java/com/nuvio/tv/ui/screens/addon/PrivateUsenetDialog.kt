@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.addon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.theme.LocalTouchSettings
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.usenet.UsenetPlayback
import com.nuvio.tv.core.usenet.UsenetRelease
import com.nuvio.tv.core.usenet.nzbIndexLabel
import com.nuvio.tv.data.privatehome.*
import com.nuvio.tv.data.remote.dto.VideoDto
import com.nuvio.tv.ui.screens.settings.LibraryInput
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.IsolatedPlayer
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

/** Each tab finishes independently and is discarded when the secure dialog closes. */
internal class PrivateReleaseTabs(val sources: List<PrivateUsenetSource>) {
    var source by mutableStateOf(sources.first())
    private val answers = mutableStateMapOf<PrivateUsenetSource, List<UsenetRelease>?>()
    val loading get() = source !in answers
    val failed get() = !loading && answers[source] == null
    val results get() = answers[source].orEmpty()

    suspend fun load(key: PrivateUsenetSource, search: suspend () -> List<UsenetRelease>) {
        answers[key] = privateRequest { search() }
    }

    @Composable
    fun Tabs() {
        if (sources.size == 1) {
            Text(source.label, style = MaterialTheme.typography.titleMedium)
            return
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (key in sources) {
                PrivateButton(onClick = { source = key }) {
                    val count = answers[key]?.size?.let { " ($it)" }.orEmpty()
                    Text((if (source == key) "✓ " else "") + key.label + count)
                }
            }
        }
    }
}

@Composable
internal fun PrivateReleaseLabel(result: UsenetRelease) {
    if (result.nzbIndexVideo == null) {
        Text(listOf(result.indexerName, result.title).filter(String::isNotBlank).joinToString(" · "),
            maxLines = 3, overflow = TextOverflow.Ellipsis)
    } else Column {
        Text(result.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(result.nzbIndexLabel(LocalContext.current), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun PrivateUsenetDialog(
    client: PrivateAddonClient,
    usenet: PrivateUsenet,
    title: String?,
    video: VideoDto?,
    filename: String?,
    close: () -> Unit
) {
    val touch = LocalTouchSettings.current
    val initial = remember { privateFileQuery(title, video) }
    var query by remember { mutableStateOf(initial) }
    var submitted by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val tabs = remember(usenet, submitted, attempt) { PrivateReleaseTabs(usenet.sources) }
    val loading = submitted != null && tabs.loading
    val results = tabs.results
    var message by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<UsenetRelease?>(null) }
    val search = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val input = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    fun edit(text: String) {
        query = text
        submitted = null
        message = 0
    }
    PrivateWindow(close) {
        LaunchedEffect(Unit) {
            if (!touch) (if (initial.isBlank()) input else search).requestFocusAfterFrames()
        }
        submitted?.let { term ->
            for (source in tabs.sources) LaunchedEffect(tabs, source) {
                tabs.load(source) { usenet.search(term, video, source = source) }
            }
            LaunchedEffect(tabs, loading) {
                if (!touch && !loading) (if (results.isEmpty()) search else first).requestFocusAfterFrames()
            }
        }
        Column(Modifier.width(660.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.private_usenet_search), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.private_usenet_info), style = MaterialTheme.typography.bodyMedium)
            if (!loading) {
                LibraryInput(query, ::edit, stringResource(R.string.private_usenet_query),
                    keyboardType = KeyboardType.Ascii, modifier = Modifier.focusRequester(input))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(if (touch) 6.dp else 14.dp)) {
                if (!loading) {
                    PrivateButton(modifier = Modifier.focusRequester(search), enabled = query.isNotBlank(), onClick = {
                        submitted = query.trim()
                        attempt++
                        message = 0
                    }) { Text(stringResource(R.string.private_usenet_search)) }
                    if (filename != null) {
                        PrivateButton(onClick = {
                            edit(filename.substringBeforeLast('.', filename))
                            if (!touch) scope.launch { search.requestFocusAfterFrames() }
                        }) { Text(stringResource(R.string.private_usenet_filename)) }
                    }
                }
                PrivateButton(onClick = close) { Text(stringResource(R.string.action_back)) }
            }
            if (submitted != null) tabs.Tabs()
            when {
                loading -> Text(stringResource(R.string.private_loading))
                message != 0 -> Text(stringResource(message))
                tabs.failed -> Text(stringResource(R.string.private_usenet_failed))
                submitted != null && results.isEmpty() -> Text(stringResource(R.string.private_usenet_empty))
            }
            key(results) {
                LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(results) { i, result ->
                        PrivateButton(onClick = { selected = result }, modifier = Modifier.fillMaxWidth()
                            .then(if (i == 0) Modifier.focusRequester(first) else Modifier)) {
                            PrivateReleaseLabel(result)
                        }
                    }
                }
            }
        }
        // Keep the list and its focused button mounted beneath the playback windows.
        selected?.let { release ->
            val cancel = { selected = null }
            PrivateWindow(cancel) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.private_usenet_open))
                    PrivateButton(onClick = cancel) { Text(stringResource(R.string.action_back)) }
                }
                PrivateReleasePlayer(client, usenet, release, video) { failed ->
                    if (failed) message = R.string.private_play_error
                    selected = null
                }
            }
        }
    }
}

@Composable
internal fun PrivateReleasePlayer(client: PrivateAddonClient, usenet: PrivateUsenet,
    release: UsenetRelease, video: VideoDto?, done: (Boolean) -> Unit) {
    var playing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(release) {
        val url = privateRequest { usenet.open(release, video) }
        if (url == null) {
            done(true)
            return@LaunchedEffect
        }
        try {
            playing = url
            awaitCancellation()
        } finally {
            playing = null
            UsenetPlayback.release(url)
        }
    }
    playing?.let { IsolatedPlayer(client.http, it, secure = true) { done(false) } }
}
