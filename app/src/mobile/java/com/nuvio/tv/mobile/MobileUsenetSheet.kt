package com.nuvio.tv.mobile

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.core.usenet.directId
import com.nuvio.tv.core.usenet.UsenetRelease
import com.nuvio.tv.core.usenet.directLabel
import com.nuvio.tv.ui.screens.search.UsenetIndexerRow
import com.nuvio.tv.ui.screens.search.UsenetSearchPosition
import com.nuvio.tv.ui.screens.search.UsenetSearchViewModel

@Composable
internal fun MobileUsenetSheet(model: UsenetSearchViewModel, onPlay: (String, String, String) -> Unit) {
    var opening by remember(model.results) { mutableStateOf<UsenetRelease?>(null) }
    var actions by remember(model.results) { mutableStateOf<UsenetRelease?>(null) }
    val list = remember(model.results) {
        LazyListState(model.position.firstVisibleIndex, model.position.scrollOffset)
    }
    LaunchedEffect(opening) {
        val release = opening ?: return@LaunchedEffect
        model.play(release, onPlay)
        opening = null
    }
    TouchSheet(model::close) {
        val keyboard = LocalSoftwareKeyboardController.current
        fun submit() {
            keyboard?.hide()
            model.submit()
        }
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BrowseHeading(stringResource(R.string.search_usenet)) {
                if (opening != null) opening = null else model.close()
            }
            if (opening != null) {
                Label(stringResource(R.string.usenet_opening))
                return@Column
            }
            OutlinedTextField(model.query, model::edit, Modifier.fillMaxWidth(),
                singleLine = true, shape = RectangleShape,
                label = { Label(stringResource(R.string.nzbindex_search_hint), lines = 1) },
                trailingIcon = {
                    IconButton(onClick = ::submit, enabled = model.query.isNotBlank() && !model.loading) {
                        Icon(Icons.Default.Search, stringResource(R.string.nav_search))
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }))
            UsenetIndexerRow(model) { name, selected, toggle ->
                FilterChip(selected = selected, onClick = toggle, label = { Text(name, maxLines = 1) },
                    modifier = Modifier.widthIn(max = 220.dp))
            }
            if (model.loading) Label(stringResource(R.string.nzbindex_searching))
            model.message?.let { Label(it) }
            LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 12.dp)) {
                itemsIndexed(model.results, key = { _, item -> item.directId() }) { i, release ->
                    Column(Modifier.fillMaxWidth().mediaPanel().combinedClickable(role = Role.Button, onLongClickLabel = stringResource(R.string.network_download_label), onLongClick = {
                        keyboard?.hide()
                        actions = release
                    }, onClick = {
                        keyboard?.hide()
                        model.position = UsenetSearchPosition(i, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                        opening = release
                    }).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Label(release.title, strong = true, lines = 3)
                        Text(release.directLabel(LocalContext.current), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    actions?.let { release ->
        AlertDialog(onDismissRequest = { actions = null },
            title = { Text(stringResource(R.string.network_download_label)) },
            text = { Text(release.title) },
            confirmButton = {
                TextButton(onClick = { actions = null; model.download(release) }) {
                    Text(stringResource(R.string.network_download_label))
                }
            },
            dismissButton = {
                TextButton(onClick = { actions = null }) { Text(stringResource(R.string.action_cancel)) }
            })
    }
}
