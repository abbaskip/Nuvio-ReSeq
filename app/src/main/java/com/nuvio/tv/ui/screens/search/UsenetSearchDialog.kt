@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.usenet.directId
import com.nuvio.tv.core.usenet.UsenetRelease
import com.nuvio.tv.core.usenet.directLabel
import com.nuvio.tv.ui.components.SourceStatusFilterChip
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.LibraryCard
import com.nuvio.tv.ui.screens.settings.LibraryInput
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun UsenetIndexerRow(
    model: UsenetSearchViewModel,
    chip: @Composable (String, Boolean, () -> Unit) -> Unit
) {
    if (model.indexers.size < 2) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(4.dp)) {
        item { chip(stringResource(R.string.usenet_all_indexers), model.selected.isEmpty()) { model.toggle(null) } }
        items(model.indexers) { source ->
            chip(source.name, source in model.selected) { model.toggle(source) }
        }
    }
}

@Composable
internal fun UsenetSearchDialog(
    model: UsenetSearchViewModel,
    onOpen: suspend (UsenetRelease) -> Unit,
    close: () -> Unit
) {
    var opening by remember(model.results) { mutableStateOf<UsenetRelease?>(null) }
    var actions by remember(model.results) { mutableStateOf<UsenetRelease?>(null) }
    fun back() {
        if (opening != null) opening = null else close()
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val keyboard = LocalSoftwareKeyboardController.current
        val input = remember { FocusRequester() }
        val search = remember { FocusRequester() }
        val resultFocus = remember { FocusRequester() }
        val position = model.position
        val list = remember(model.results) {
            LazyListState(position.firstVisibleIndex, position.scrollOffset)
        }
        fun submit() {
            keyboard?.hide()
            model.submit()
        }
        LaunchedEffect(opening) {
            val release = opening ?: return@LaunchedEffect
            onOpen(release)
            opening = null
        }
        LaunchedEffect(model.results.isNotEmpty(), model.message, opening) {
            when {
                opening != null -> return@LaunchedEffect
                model.results.isNotEmpty() -> {
                    // Only reposition if a layout change put the selected row off screen.
                    if (!resultFocus.requestFocusAfterFrames() &&
                        list.layoutInfo.visibleItemsInfo.none { it.index == position.selectedIndex }) {
                        list.scrollToItem(position.selectedIndex)
                        resultFocus.requestFocusAfterFrames()
                    }
                }
                model.message != null -> search.requestFocusAfterFrames()
                model.query.isBlank() -> input.requestFocusAfterFrames()
                !model.loading -> search.requestFocusAfterFrames()
            }
        }
        Column(
            Modifier.width(680.dp).fillMaxHeight(0.9f)
                .background(NuvioTheme.colors.Background, RoundedCornerShape(18.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.search_usenet), style = MaterialTheme.typography.headlineSmall, color = NuvioTheme.colors.TextPrimary)
            if (opening == null) {
                LibraryInput(model.query, model::edit, stringResource(R.string.nzbindex_search_hint),
                    onImeAction = ::submit, modifier = Modifier.focusRequester(input))
                UsenetIndexerRow(model) { name, selected, toggle ->
                    SourceStatusFilterChip(name, selected, onClick = toggle,
                        modifier = Modifier.widthIn(max = 240.dp).focusProperties {
                            down = if (model.query.isNotBlank() && !model.loading) search else input
                        })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (opening == null) {
                    Button(onClick = ::submit, modifier = Modifier.focusRequester(search),
                        enabled = model.query.isNotBlank() && !model.loading) {
                        Text(stringResource(R.string.nav_search))
                    }
                }
                Button(onClick = ::back) { Text(stringResource(R.string.action_back)) }
            }
            val status = when {
                opening != null -> stringResource(R.string.usenet_opening)
                model.loading -> stringResource(R.string.nzbindex_searching)
                else -> model.message
            }
            if (status != null) Text(status, color = NuvioTheme.colors.TextSecondary)
            if (opening == null) {
                LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(model.results, key = { _, item -> item.directId() }) { i, item ->
                        LibraryCard(onClick = {
                            model.position = UsenetSearchPosition(i, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                            opening = item
                        }, onLongClick = {
                            model.position = UsenetSearchPosition(i, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                            actions = item
                        }, modifier = Modifier.fillMaxWidth()
                            .then(if (i == position.selectedIndex) Modifier.focusRequester(resultFocus) else Modifier)) {
                            Column(Modifier.padding(12.dp)) {
                                Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(item.directLabel(LocalContext.current), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
    actions?.let { release ->
        com.nuvio.tv.ui.screens.stream.DownloadActionDialog(
            title = stringResource(R.string.tv_source_actions), detail = release.title,
            actions = listOf(stringResource(R.string.tv_download_action) to {
                actions = null
                model.download(release)
            }),
            dismiss = { actions = null }
        )
    }

}
