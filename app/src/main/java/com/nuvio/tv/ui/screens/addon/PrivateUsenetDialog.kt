@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.addon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import com.nuvio.tv.data.privatehome.*
import com.nuvio.tv.data.remote.dto.VideoDto
import com.nuvio.tv.ui.screens.settings.LibraryInput
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.IsolatedPlayer
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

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
    var results by remember { mutableStateOf<List<UsenetRelease>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<UsenetRelease?>(null) }
    val search = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val input = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    fun edit(text: String) {
        query = text
        results = emptyList()
        message = 0
    }
    fun back() {
        if (selected == null) close() else selected = null
    }
    PrivateWindow(::back) {
        LaunchedEffect(Unit) {
            if (!touch) (if (initial.isBlank()) input else search).requestFocusAfterFrames()
        }
        Column(Modifier.width(660.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.private_usenet_search), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.private_usenet_info), style = MaterialTheme.typography.bodyMedium)
            if (!loading && selected == null) {
                LibraryInput(query, ::edit, stringResource(R.string.private_usenet_query),
                    keyboardType = KeyboardType.Ascii, modifier = Modifier.focusRequester(input))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(if (touch) 6.dp else 14.dp)) {
                if (!loading && selected == null) {
                    PrivateButton(modifier = Modifier.focusRequester(search), enabled = query.isNotBlank(), onClick = {
                        loading = true
                        results = emptyList()
                        message = 0
                        scope.launch {
                            val found = privateRequest { usenet.search(query.trim(), video) }
                            results = found.orEmpty()
                            message = when {
                                found == null -> R.string.private_usenet_failed
                                found.isEmpty() -> R.string.private_usenet_empty
                                else -> 0
                            }
                            loading = false
                            if (!touch) (if (results.isEmpty()) search else first).requestFocusAfterFrames()
                        }
                    }) { Text(stringResource(R.string.private_usenet_search)) }
                    if (filename != null) {
                        PrivateButton(onClick = {
                            edit(filename.substringBeforeLast('.', filename))
                            if (!touch) scope.launch { search.requestFocusAfterFrames() }
                        }) { Text(stringResource(R.string.private_usenet_filename)) }
                    }
                }
                PrivateButton(onClick = ::back) { Text(stringResource(R.string.action_back)) }
            }
            when {
                loading -> Text(stringResource(R.string.private_loading))
                selected != null -> Text(stringResource(R.string.private_usenet_open))
                message != 0 -> Text(stringResource(message))
            }
            if (selected == null) {
                key(results) {
                    LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(results) { i, result ->
                            PrivateButton(onClick = { selected = result }, modifier = Modifier.fillMaxWidth()
                                .then(if (i == 0) Modifier.focusRequester(first) else Modifier)) {
                                Text(listOf(result.indexerName, result.title).filter { it.isNotBlank() }
                                    .joinToString(" · "), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        selected?.let { release ->
            PrivateReleasePlayer(client, usenet, release, video) { failed ->
                if (failed) message = R.string.private_play_error
                selected = null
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
