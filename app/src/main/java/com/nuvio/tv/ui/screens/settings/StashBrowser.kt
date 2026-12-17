@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, coil3.annotation.ExperimentalCoilApi::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.nuvio.tv.ui.theme.LocalTouchSettings
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.ConnectivityChecker
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.nuvio.tv.R
import com.nuvio.tv.data.stash.StashClient
import com.nuvio.tv.data.stash.StashFolder
import com.nuvio.tv.data.stash.StashItem
import com.nuvio.tv.data.stash.StashPage
import com.nuvio.tv.data.stash.StashQuery
import com.nuvio.tv.data.stash.StashSection
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.ambient.AmbientDialogEffect
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme

private val StashSection.label: Int get() = when (this) {
    StashSection.SCENES -> R.string.stash_scenes
    StashSection.PERFORMERS -> R.string.stash_performers
    StashSection.STUDIOS -> R.string.stash_studios
    StashSection.TAGS -> R.string.stash_tags
}

@Composable
internal fun StashBrowser(
    client: StashClient,
    initialPage: StashPage?,
    onManage: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val images = remember(client) {
        ImageLoader.Builder(context)
            .diskCache(null)
            .components {
                add(OkHttpNetworkFetcherFactory(
                    callFactory = { client.http },
                    connectivityChecker = { ConnectivityChecker.ONLINE }
                ))
            }.build()
    }
    DisposableEffect(images) {
        onDispose {
            images.shutdown()
            client.http.dispatcher.cancelAll()
            client.http.connectionPool.evictAll()
        }
    }
    var folder by remember { mutableStateOf<StashFolder?>(null) }
    var details by remember { mutableStateOf<StashItem?>(null) }
    var scene by remember { mutableStateOf<StashItem?>(null) }
    StashListing(client, images, initialPage, null, onManage, onClose, { folder = it }, { details = it }, { scene = it })
    folder?.let {
        StashListing(client, images, null, it, onManage, { folder = null }, {}, { details = it }, { scene = it })
    }
    details?.let { item ->
        StashDetailsPage(client, images, item, onPlay = { scene = item }, onBack = { details = null })
    }
    scene?.let {
        StashPlayer(client, client.mediaUrl(it.paths?.stream)) { scene = null }
    }
}

@Composable
private fun StashListing(
    client: StashClient,
    images: ImageLoader,
    initialPage: StashPage?,
    folder: StashFolder?,
    onManage: () -> Unit,
    onBack: () -> Unit,
    onFolder: (StashFolder) -> Unit,
    onDetails: (StashItem) -> Unit,
    onPlay: (StashItem) -> Unit
) {
    var query by remember { mutableStateOf(StashQuery(folder = folder)) }
    var page by remember { mutableStateOf(initialPage) }
    var error by remember { mutableStateOf<Int?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }

    fun load(next: StashQuery) {
        if (query == next) return
        page = null
        error = null
        query = next
    }

    LaunchedEffect(query, retry) {
        if (page == null) {
            error = null
            try {
                page = client.browse(query)
            } catch (e: Exception) {
                error = stashError(e)
            }
        }
    }
    val touch = LocalTouchSettings.current
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        AmbientDialogEffect(onBack)
        val title = folder?.name ?: stringResource(query.section.label)
        val result = page
        Column(
            Modifier.fillMaxSize().background(NuvioTheme.colors.Background).padding(
                horizontal = if (touch) 12.dp else 32.dp, vertical = if (touch) 4.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(if (touch) 4.dp else 14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (touch) IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back), tint = NuvioTheme.colors.TextPrimary)
                } else SettingsDialogActionButton(stringResource(R.string.action_back), onBack)
                Text(
                    if (touch) query.search.ifBlank { folder?.name ?: stringResource(R.string.stash_name) }
                    else listOfNotNull(stringResource(R.string.stash_name), folder?.name, query.search.ifEmpty { null })
                        .joinToString("  /  "),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (touch) {
                    if (query.search.isNotBlank()) IconButton(onClick = { load(query.copy(search = "", page = 1)) }) {
                        Icon(Icons.Default.Clear, stringResource(R.string.stash_clear), tint = NuvioTheme.colors.TextPrimary)
                    }
                    IconButton(onClick = { searching = true }) {
                        Icon(Icons.Default.Search, stringResource(R.string.stash_search), tint = NuvioTheme.colors.TextPrimary)
                    }
                    IconButton(onClick = onManage) {
                        Icon(Icons.Default.Settings, stringResource(R.string.stash_manage), tint = NuvioTheme.colors.TextPrimary)
                    }
                } else {
                    if (query.search.isNotBlank()) {
                        SettingsDialogActionButton(stringResource(R.string.stash_clear), {
                            load(query.copy(search = "", page = 1))
                        })
                    }
                    SettingsDialogActionButton(
                        stringResource(R.string.stash_search), { searching = true }, modifier = Modifier.focusRequester(searchFocus)
                    )
                    SettingsDialogActionButton(stringResource(R.string.stash_manage), onManage)
                }
            }
            if (folder == null) {
                Row(if (touch) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StashSection.entries.forEach { section ->
                        LibraryChoice(
                            label = stringResource(section.label),
                            selected = query.section == section,
                            onClick = { load(StashQuery(section)) }
                        )
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    error != null -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(stringResource(checkNotNull(error)), color = NuvioTheme.colors.TextPrimary)
                        SettingsDialogActionButton(
                            stringResource(R.string.action_retry), { retry++ }, modifier = Modifier.focusRequester(retryFocus)
                        )
                        LaunchedEffect(Unit) { if (!touch) retryFocus.requestFocusAfterFrames() }
                    }
                    result == null -> LoadingIndicator()
                    result.items.isEmpty() -> {
                        Text(stringResource(R.string.stash_empty), color = NuvioTheme.colors.TextSecondary)
                        LaunchedEffect(Unit) { if (!touch) searchFocus.requestFocusAfterFrames() }
                    }
                    else -> key(query) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(if (touch) 148.dp else 184.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            itemsIndexed(result.items, key = { _, item -> item.id }) { index, item ->
                                val scenes = query.section == StashSection.SCENES
                                LibraryCard(
                                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                                    onClick = {
                                        if (scenes) onDetails(item)
                                        else onFolder(StashFolder(query.section, item.id, item.label))
                                    },
                                    onLongClick = if (scenes) ({ onPlay(item) }) else null
                                ) {
                                    if (scenes) {
                                        AsyncImage(
                                            model = client.mediaUrl(item.paths?.screenshot),
                                            imageLoader = images,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9)
                                                .background(NuvioTheme.colors.BackgroundCard)
                                        )
                                    }
                                    Text(
                                        item.label, maxLines = if (touch) 2 else 1, overflow = TextOverflow.Ellipsis,
                                        color = if (touch) NuvioTheme.colors.TextPrimary else androidx.tv.material3.LocalContentColor.current,
                                        minLines = if (touch && scenes) 2 else 1,
                                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                        LaunchedEffect(Unit) { if (!touch) first.requestFocusAfterFrames() }
                    }
                }
            }
            if (result != null && (result.items.isNotEmpty() || query.page > 1)) {
                val offset = (query.page - 1) * StashQuery.PAGE_SIZE
                if (touch && query.section == StashSection.SCENES) Text(stringResource(R.string.stash_touch_hint),
                    color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (touch) 4.dp else 14.dp)) {
                    SettingsDialogActionButton(
                        stringResource(R.string.stash_previous), { load(query.copy(page = query.page - 1)) },
                        enabled = query.page > 1
                    )
                    Text(
                        if (result.items.isEmpty()) "" else stringResource(
                            R.string.stash_page, offset + 1, offset + result.items.size, result.count
                        ),
                        color = NuvioTheme.colors.TextSecondary, modifier = Modifier.weight(1f)
                    )
                    if (!touch && query.section == StashSection.SCENES) Text(
                        stringResource(R.string.stash_scene_hint), color = NuvioTheme.colors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                    SettingsDialogActionButton(
                        stringResource(R.string.stash_next), { load(query.copy(page = query.page + 1)) },
                        enabled = offset + result.items.size < result.count
                    )
                }
            }
        }
        if (searching) {
            var text by remember { mutableStateOf(query.search) }
            val input = remember { FocusRequester() }
            val search = {
                searching = false
                load(query.copy(search = text.trim(), page = 1))
            }
            NuvioDialog(
                onDismiss = { searching = false },
                title = stringResource(R.string.stash_search_hint, title), scrollOnTouch = true
            ) {
                LibraryInput(
                    value = text, onValueChange = { text = it }, placeholder = stringResource(R.string.stash_search),
                    modifier = Modifier.fillMaxWidth().focusRequester(input), onImeAction = search
                )
                LaunchedEffect(Unit) { input.requestFocusAfterFrames() }
                SettingsDialogActionRow {
                    SettingsDialogActionButton(stringResource(R.string.action_cancel), { searching = false })
                    SettingsDialogActionButton(stringResource(R.string.stash_search), search, primary = true)
                }
            }
        }
    }
}
