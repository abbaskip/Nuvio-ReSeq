@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, coil3.annotation.ExperimentalCoilApi::class)

package com.nuvio.tv.ui.screens.addon

import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.theme.LocalTouchSettings
import com.nuvio.tv.ui.screens.settings.LibraryCard
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.ConnectivityChecker
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.nuvio.tv.R
import com.nuvio.tv.core.usenet.UsenetRelease
import com.nuvio.tv.data.remote.dto.MetaDto
import kotlinx.coroutines.CompletableDeferred
import com.nuvio.tv.data.local.PrivateChange
import com.nuvio.tv.data.privatehome.*
import com.nuvio.tv.data.remote.dto.MetaPreviewDto
import com.nuvio.tv.data.remote.dto.VideoDto
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.supportsExtra
import com.nuvio.tv.ui.screens.settings.LibraryInput
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.IsolatedPlayer
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private class Shelf(val catalog: CatalogDescriptor) {
    var items by mutableStateOf(emptyList<MetaPreviewDto>())
    var more by mutableStateOf(true)
    var failed by mutableStateOf(false)
    var offset by mutableIntStateOf(0)
}

private class Source(val base: String) {
    var addon by mutableStateOf<Addon?>(null)
    var failed by mutableStateOf(false)
    var attempt by mutableIntStateOf(0)
    var shelves by mutableStateOf(emptyList<Shelf>())
}

private class Selection(val addon: Addon, val type: String, val item: MetaPreviewDto, val detailsFirst: Boolean = false)
private class Edit(val action: PrivateChange, val source: Source? = null)

@Composable
internal fun PrivateBrowser(
    session: PrivateSession,
    close: () -> Unit,
    usenet: PrivateUsenet? = null,
    change: suspend (PrivateChange, String) -> Unit
) {
    val context = LocalContext.current
    val client = remember { PrivateAddonClient() }
    val images = remember {
        ImageLoader.Builder(context).diskCache(null).components {
            add(OkHttpNetworkFetcherFactory(
                callFactory = { client.http }, connectivityChecker = { ConnectivityChecker.ONLINE }
            ))
        }.build()
    }
    DisposableEffect(Unit) {
        onDispose {
            images.shutdown()
            client.close()
        }
    }
    val first = remember { FocusRequester() }
    var edit by remember { mutableStateOf<Edit?>(null) }
    var automatic by remember { mutableStateOf(true) }
    var selection by remember { mutableStateOf<Selection?>(null) }
    var searching by remember { mutableStateOf(false) }
    val sources = session.urls.map { base -> key(base) { remember { Source(base) } } }
    for (source in sources) {
        LaunchedEffect(source, source.attempt) {
            source.failed = false
            val addon = privateRequest { client.manifest(source.base) }
            source.addon = addon
            source.failed = addon == null
            source.shelves = addon?.catalogs.orEmpty()
                .filterNot { it.isSearchOnlyCatalog() || "search" in it.extraRequired }
                .map(::Shelf)
        }
    }
    val touch = LocalTouchSettings.current
    val searchAddons = sources.mapNotNull(Source::addon).filter { addon -> addon.catalogs.any { it.supportsExtra("search") } }
    LaunchedEffect(session.urls) { if (!touch) first.requestFocusAfterFrames() }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val actions: @Composable () -> Unit = {
            if (!touch && searchAddons.isNotEmpty()) {
                PrivateButton(onClick = { searching = true }) { Text(stringResource(R.string.nav_search)) }
            }
            if (usenet != null) PrivateButton(onClick = { automatic = !automatic }) {
                Text(stringResource(if (automatic) R.string.private_auto_on else R.string.private_auto_off))
            }
            PrivateButton(onClick = { edit = Edit(PrivateChange.ADD) }, modifier = Modifier.focusRequester(first)) {
                Text(stringResource(R.string.private_add))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.private_home), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            if (touch) {
                androidx.compose.material3.IconButton(onClick = { searching = true }) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Search,
                        stringResource(R.string.nav_search), tint = NuvioTheme.colors.TextPrimary)
                }
            } else actions()
            PrivateButton(onClick = close) { Text(stringResource(R.string.private_close)) }
        }
        val notice: @Composable () -> Unit = {
            Text(stringResource(R.string.private_session_info), style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary)
            if (automatic && usenet != null) Text(stringResource(R.string.private_auto_info),
                style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
            if (sources.isEmpty()) Text(stringResource(R.string.private_empty))
        }
        if (!touch) notice()
        // Capture each section before building the lazy intervals. A manifest can
        // finish between measurement and item composition. Reading mutable shelves
        // inside the provider could give the two passes different item counts.
        val sections = sources.map { source -> source.addon to source.shelves }
        key(session.urls) {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(vertical = 10.dp)
            ) {
                if (touch) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
                        notice()
                    }
                }
                sources.forEachIndexed { index, source ->
                    item {
                        FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val label = source.addon?.name ?: if (source.failed) {
                                stringResource(R.string.private_unavailable) + " · " + (index + 1)
                            } else stringResource(R.string.private_loading)
                            Text(label, if (touch) Modifier.fillMaxWidth() else Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (source.failed) PrivateButton(onClick = { source.attempt++ }) { Text(stringResource(R.string.action_retry)) }
                            PrivateButton(onClick = { edit = Edit(PrivateChange.RESTORE, source) }) {
                                Text(stringResource(R.string.private_restore))
                            }
                            PrivateButton(onClick = { edit = Edit(PrivateChange.REMOVE, source) }) {
                                Text(stringResource(R.string.private_remove))
                            }
                        }
                    }
                    val (loaded, shelves) = sections[index]
                    val addon = loaded ?: return@forEachIndexed
                    if (shelves.isEmpty()) item { Text(stringResource(R.string.private_no_catalogs)) }
                    items(shelves) { shelf ->
                        key(shelf) {
                            PrivateRow(client, images, addon, shelf) { item ->
                                selection = Selection(addon, item.type ?: shelf.catalog.apiType, item, detailsFirst = touch)
                            }
                        }
                    }
                }
            }
        }
    }
    edit?.let { pending ->
        PrivateEdit(client, pending, { edit = null }) { url ->
            change(pending.action, url)
            edit = null
        }
    }
    if (searching) {
        PrivateCatalogSearch(client, images, searchAddons, { searching = false }) { addon, catalog, item ->
            selection = Selection(addon, item.type ?: catalog.apiType, item, detailsFirst = true)
        }
    }
    selection?.let { PrivateChoices(client, it, usenet, automatic) { selection = null } }
}

@Composable
private fun PrivateRow(
    client: PrivateAddonClient, images: ImageLoader, addon: Addon, shelf: Shelf,
    search: String? = null, select: (MetaPreviewDto) -> Unit
) {
    var request by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(request) {
        if (request == 0 && shelf.items.isNotEmpty()) return@LaunchedEffect
        loading = true
        val page = privateRequest { client.page(addon, shelf.catalog, shelf.offset, search) }
        shelf.failed = page == null
        if (page != null) {
            val combined = (shelf.items + page).distinctBy { it.id }
            shelf.more = shelf.catalog.supportsExtra("skip") && combined.size > shelf.items.size
            shelf.offset += page.size
            shelf.items = combined
        }
        loading = false
    }
    val touch = LocalTouchSettings.current
    Column {
        Text(shelf.catalog.name, style = MaterialTheme.typography.titleMedium)
        val entries = shelf.items
        LazyRow(contentPadding = PaddingValues(10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            items(entries) { item ->
                LibraryCard(onClick = { select(item) }, onLongClick = if (touch) ({ select(item) }) else null,
                    modifier = Modifier.width(if (touch) 132.dp else 124.dp)) {
                    val poster = (item.poster ?: item.background)?.toHttpUrlOrNull()
                    AsyncImage(
                        model = poster?.toString(), imageLoader = images, contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().height(164.dp).background(NuvioTheme.colors.BackgroundCard)
                    )
                    Text(item.name.orEmpty(), Modifier.fillMaxWidth().padding(8.dp),
                        style = if (touch) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                        maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            item {
                when {
                    loading -> Text(stringResource(R.string.private_loading))
                    shelf.failed || shelf.more -> PrivateButton(onClick = { request++ }) {
                        Text(stringResource(if (shelf.failed) R.string.action_retry else R.string.private_more))
                    }
                    entries.isEmpty() -> Text(stringResource(R.string.private_no_items))
                }
            }
        }
    }
}

@Composable
private fun PrivateCatalogSearch(
    client: PrivateAddonClient, images: ImageLoader, addons: List<Addon>, close: () -> Unit,
    select: (Addon, CatalogDescriptor, MetaPreviewDto) -> Unit
) {
    PrivateWindow(close) {
        var input by remember { mutableStateOf("") }
        var submitted by remember { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        val touch = LocalTouchSettings.current
        LaunchedEffect(Unit) { if (!touch) focus.requestFocusAfterFrames() }
        val keyboard = LocalSoftwareKeyboardController.current
        fun submit() {
            submitted = input.trim()
            if (touch) keyboard?.hide()
        }
        val results = remember(addons, submitted) {
            if (submitted.isEmpty()) emptyList() else addons.map { addon ->
                addon to addon.catalogs.filter { it.supportsExtra("search") }.map(::Shelf)
            }
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.private_home), Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall)
                PrivateButton(onClick = close) { Text(stringResource(R.string.action_back)) }
            }
            if (addons.isEmpty()) {
                Text(stringResource(R.string.search_error_no_catalogs), color = NuvioTheme.colors.TextSecondary)
            } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                LibraryInput(input, { input = it.take(200) }, stringResource(R.string.search_placeholder),
                    onImeAction = ::submit, modifier = Modifier.weight(1f, fill = touch).widthIn(max = 600.dp).focusRequester(focus))
                PrivateButton(onClick = ::submit, enabled = input.isNotBlank()) { Text(stringResource(R.string.nav_search)) }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((addon, shelves) in results) {
                    item { Text(addon.name, style = MaterialTheme.typography.titleLarge) }
                    items(shelves) { shelf ->
                        key(shelf) {
                            PrivateRow(client, images, addon, shelf, submitted) { item -> select(addon, shelf.catalog, item) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivateEdit(client: PrivateAddonClient, pending: Edit, close: () -> Unit, save: suspend (String) -> Unit) {
    PrivateWindow(close) {
        val adding = pending.action == PrivateChange.ADD
        val restore = pending.action == PrivateChange.RESTORE
        val action = when (pending.action) {
            PrivateChange.ADD -> R.string.private_add
            PrivateChange.RESTORE -> R.string.private_restore
            PrivateChange.REMOVE -> R.string.private_remove
        }
        val first = remember { FocusRequester() }
        var input by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { first.requestFocusAfterFrames() }
        Column(Modifier.width(540.dp).then(if (LocalTouchSettings.current) Modifier.verticalScroll(rememberScrollState())
            else Modifier), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(pending.source?.addon?.name ?: stringResource(action), style = MaterialTheme.typography.headlineSmall)
            if (adding) {
                LibraryInput(input, { input = it }, stringResource(R.string.private_url),
                    keyboardType = KeyboardType.Password, isPassword = true, modifier = Modifier.focusRequester(first))
            } else {
                Text(stringResource(if (restore) R.string.private_restore_info else R.string.private_remove_info))
            }
            if (failed) Text(stringResource(if (adding) R.string.private_bad_url else R.string.private_failed))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PrivateButton(onClick = close, modifier = if (adding) Modifier else Modifier.focusRequester(first)) {
                    Text(stringResource(R.string.action_cancel))
                }
                PrivateButton(enabled = !busy && (!adding || input.isNotBlank()), onClick = {
                    busy = true
                    scope.launch {
                        failed = privateRequest {
                            val base = pending.source?.base ?: input.trim().replaceFirst("stremio://", "https://")
                                .replace(Regex("/manifest[.]json/?(?=[?]|$)", RegexOption.IGNORE_CASE), "")
                                .trimEnd('/')
                            if (adding) client.manifest(base)
                            save(base)
                        } == null
                        busy = false
                    }
                }) { Text(stringResource(if (busy) R.string.private_loading else action)) }
            }
        }
    }
}

@Composable
private fun PrivateChoices(client: PrivateAddonClient, selected: Selection, usenet: PrivateUsenet?,
    automatic: Boolean, close: () -> Unit) {
    var meta by remember { mutableStateOf<MetaDto?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var episode by remember { mutableStateOf<VideoDto?>(null) }
    var showSources by remember { mutableStateOf(!selected.detailsFirst) }
    val videos = meta?.videos.orEmpty()
    fun back() {
        if (episode != null) episode = null
        else if (selected.detailsFirst && showSources) showSources = false
        else close()
    }
    PrivateWindow(::back) {
        LaunchedEffect(selected) {
            meta = privateRequest { client.details(selected.addon, selected.type, requireNotNull(selected.item.id)) }
            loaded = true
        }
        Column(Modifier.width(if (automatic && usenet != null) 780.dp else 600.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(meta?.name?.takeIf { it.isNotBlank() } ?: selected.item.name.orEmpty(),
                style = MaterialTheme.typography.headlineSmall, maxLines = 2)
            if (episode == null) PrivateTitleDetails(selected.item, meta)
            when {
                !loaded -> Text(stringResource(R.string.private_loading))
                !showSources -> {
                    val first = remember { FocusRequester() }
                    LaunchedEffect(Unit) { first.requestFocusAfterFrames() }
                    PrivateButton(onClick = { showSources = true }, modifier = Modifier.focusRequester(first)) {
                        Text(stringResource(R.string.sources_title))
                    }
                }
                videos.size > 1 && episode == null -> {
                    val first = remember { FocusRequester() }
                    LaunchedEffect(Unit) { first.requestFocusAfterFrames() }
                    LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        itemsIndexed(videos) { i, video ->
                            PrivateButton(onClick = { episode = video }, modifier = Modifier.fillMaxWidth()
                                .then(if (i == 0) Modifier.focusRequester(first) else Modifier)) {
                                Text(video.title ?: video.name ?: stringResource(R.string.private_episode, i + 1), maxLines = 2)
                            }
                        }
                    }
                }
                else -> PrivateResults(client, selected, meta, episode ?: videos.singleOrNull(), usenet, automatic)
            }
            PrivateButton(onClick = ::back) { Text(stringResource(R.string.action_back)) }
        }
    }
}

@Composable
private fun PrivateTitleDetails(item: MetaPreviewDto, meta: MetaDto?) {
    val release = listOf(meta?.releaseInfo, item.releaseInfo, meta?.released?.take(10), item.released?.take(10))
        .firstOrNull { !it.isNullOrBlank() }
    val runtime = meta?.runtime?.takeIf { it.isNotBlank() } ?: item.runtime
    val genres = meta?.genres?.takeIf { it.isNotEmpty() } ?: item.genres.orEmpty()
    val summary = (listOfNotNull(release, runtime) + genres.take(4)).filter { it.isNotBlank() }.joinToString(" · ")
    if (summary.isNotEmpty()) Text(summary, style = MaterialTheme.typography.bodySmall, maxLines = 2)
    val description = meta?.description?.takeIf { it.isNotBlank() } ?: item.description.orEmpty()
    if (description.isNotBlank()) {
        if (LocalTouchSettings.current) Text(description,
            Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
            style = MaterialTheme.typography.bodyMedium)
        else Text(description, maxLines = 5, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ColumnScope.PrivateResults(client: PrivateAddonClient, selected: Selection, meta: MetaDto?,
    video: VideoDto?, usenet: PrivateUsenet?, automatic: Boolean) {
    var streams by remember { mutableStateOf<List<PrivateStream>?>(null) }
    var releases by remember { mutableStateOf<List<UsenetRelease>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<PrivateStream?>(null) }
    var opening by remember { mutableStateOf<UsenetRelease?>(null) }
    var openFailed by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    val filename = remember { CompletableDeferred<String?>() }
    val first = remember { FocusRequester() }
    val touch = LocalTouchSettings.current
    val auto = automatic && usenet != null
    LaunchedEffect(Unit) {
        val id = video?.id ?: requireNotNull(selected.item.id)
        val embedded = video?.streams.orEmpty()
        hint = privateFilename(embedded)
        streams = playableStreams(embedded).ifEmpty {
            val remote = privateRequest { client.streams(selected.addon, selected.type, id) }.orEmpty()
            hint = privateFilename(remote) ?: hint
            playableStreams(remote)
        }
        filename.complete(hint)
    }
    LaunchedEffect(usenet, auto) {
        if (auto) {
            val results = privateRequest { usenet.automatic(selected.item, meta, video) { filename.await() } }
            failed = results == null
            releases = results.orEmpty()
        }
    }
    val streamRows = streams.orEmpty()
    val releaseRows = releases.orEmpty()
    val hasStreams = streamRows.isNotEmpty()
    val hasFiles = releaseRows.isNotEmpty()
    val ready = hasStreams || hasFiles || (streams != null && (!auto || releases != null))
    LaunchedEffect(ready) {
        if (!touch && ready && (hasStreams || hasFiles || usenet != null)) first.requestFocusAfterFrames()
    }
    val streamsContent: @Composable () -> Unit = {
        if (auto) Text(selected.addon.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        if (!hasStreams) Text(stringResource(if (streams == null) R.string.private_loading else R.string.private_no_streams))
    }
    val filesContent: @Composable () -> Unit = {
        Text(stringResource(R.string.private_auto_results), style = MaterialTheme.typography.titleMedium)
        if (!hasFiles) Text(stringResource(when {
            releases == null -> R.string.private_auto_loading
            failed -> R.string.private_usenet_failed
            else -> R.string.private_usenet_empty
        }))
    }
    fun androidx.compose.foundation.lazy.LazyListScope.streamItems() {
        itemsIndexed(streamRows) { i, stream ->
            PrivateButton(onClick = { playing = stream }, modifier = Modifier.fillMaxWidth()
                .then(if (i == 0) Modifier.focusRequester(first) else Modifier)) {
                Text(stream.label.ifBlank { stringResource(R.string.private_stream, i + 1) }, maxLines = 2)
            }
        }
    }
    fun androidx.compose.foundation.lazy.LazyListScope.fileItems() {
        itemsIndexed(releaseRows) { i, result ->
            PrivateButton(onClick = { openFailed = false; opening = result }, modifier = Modifier.fillMaxWidth()
                .then(if (i == 0 && !hasStreams) Modifier.focusRequester(first) else Modifier)) {
                Text(result.indexerName + " · " + result.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (touch) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { streamsContent() }
            streamItems()
            if (auto) {
                item { filesContent() }
                fileItems()
            }
        }
    } else Row(Modifier.fillMaxWidth().weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            streamsContent()
            if (hasStreams) LazyColumn(contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) { streamItems() }
        }
        if (auto) Column(Modifier.weight(1f)) {
            filesContent()
            if (hasFiles) LazyColumn(contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) { fileItems() }
        }
    }
    if (usenet != null) {
        PrivateButton(onClick = { searching = true }, modifier = if (!hasStreams && !hasFiles) Modifier.focusRequester(first) else Modifier) {
            Text(stringResource(R.string.private_usenet_search))
        }
        if (openFailed) Text(stringResource(R.string.private_play_error))
        opening?.let { release ->
            PrivateWindow({ opening = null }) {
                Text(stringResource(R.string.private_usenet_open))
                PrivateReleasePlayer(client, usenet, release, video) {
                    openFailed = it
                    opening = null
                }
            }
        }
        if (searching) PrivateUsenetDialog(client, usenet, selected.item.name, video,
            hint) { searching = false }
    }
    playing?.let { IsolatedPlayer(client.http, it.url, it.headers, secure = true) { playing = null } }
}
