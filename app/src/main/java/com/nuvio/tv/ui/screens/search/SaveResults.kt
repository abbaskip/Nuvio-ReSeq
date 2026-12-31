package com.nuvio.tv.ui.screens.search

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.sync.HomeCatalogSettingsSyncService
import com.nuvio.tv.data.local.*
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

internal fun discoveryMix(name: String, items: List<MetaPreview>, mode: TvMixPlayMode): TvMix {
    require(name.isNotBlank() && name.length <= 100 && items.isNotEmpty())
    return items.fold(TvMix(UUID.randomUUID().toString(), name.trim()).withDefault(mode)) { mix, item ->
        require(isSeriesLikeType(item.apiType) && item.id.isNotBlank())
        mix.adding(TvMixShow(item.id, item.name, item.rawPosterUrl ?: item.poster,
            item.apiType, item.imdbId, item.sourceAddonBaseUrl))
    }
}

@HiltViewModel
internal class SaveResultsViewModel @Inject constructor(
    val store: CustomCatalogStore,
    val layout: LayoutPreferenceDataStore,
    private val homeSync: HomeCatalogSettingsSyncService,
    private val mixes: TvMixStore
) : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    private fun write(owner: CatalogOwner, done: () -> Unit, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        viewModelScope.launch {
            try {
                check(store.owner() == owner)
                block()
                if (store.owner() == owner) done()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    fun saveMix(owner: CatalogOwner, name: String, items: List<MetaPreview>, mode: TvMixPlayMode,
                done: (String) -> Unit) {
        var id = ""
        write(owner, { done(id) }) {
            val draft = discoveryMix(name, items, mode)
            id = if (owner.user == null) draft.id else DISCOVERY_MIX + draft.id
            mixes.save(owner.profile, draft.copy(id = id))
        }
    }

    fun saveList(owner: CatalogOwner, target: String?, name: String, items: List<MetaPreview>,
                 reasons: Map<String, String>, show: Boolean, live: LiveCatalog? = null,
                 excluded: List<MetaPreview> = emptyList(), done: (String) -> Unit) {
        var message = ""
        write(owner, { done(message) }) {
            val now = System.currentTimeMillis()
            val fromAi = live != null || reasons.isNotEmpty()
            val id = (if (fromAi) AI_CATALOG_PREFIX else "") + UUID.randomUUID().toString()
            val new = CustomCatalog(id, name.trim(), isSeriesLikeType(items.first().apiType), now)
            if (target == null && !show) visibility(owner, new, false)
            store.edit(owner) { lists ->
                val list = if (target == null) new else lists.first { it.id == target && !it.deleted }
                val selected = list.append(items, reasons, now)
                val updated = if (target == null && live != null) {
                    val skipped = if (excluded.isEmpty()) emptyList() else
                        new.append(excluded, emptyMap(), now).titles.map { it.withoutMetadata() }
                    selected.copy(live = live.copy(refreshed = now), titles = selected.titles + skipped)
                } else selected
                if (target == null) lists.add(updated) else lists[lists.indexOf(list)] = updated
                val count = updated.active.size - list.active.size
                message = when {
                    count == 0 -> "Already in " + list.name
                    target != null -> "Added $count to " + list.name
                    fromAi && com.nuvio.tv.BuildConfig.FLAVOR == "full" -> {
                        val section = if (list.series) "Shows" else "Movies"
                        list.name + " saved to " + section + if (show) " and Home" else ""
                    }
                    show -> list.name + " saved to Home"
                    else -> list.name + " saved to Custom catalogs"
                }
            }
        }
    }

    private suspend fun visibility(owner: CatalogOwner, list: CustomCatalog, show: Boolean) {
        layout.setCustomCatalogVisible(owner.profile, list.key, show)
        if (store.owner() == owner) homeSync.triggerPush()
    }

    fun toggle(owner: CatalogOwner, list: CustomCatalog, show: Boolean) =
        write(owner, {}) { visibility(owner, list, show) }

    fun change(owner: CatalogOwner, id: String, update: (CustomCatalog) -> CustomCatalog) =
        write(owner, {}) {
            store.edit(owner) { lists ->
                val index = lists.indexOfFirst { it.id == id && !it.deleted }
                lists[index] = update(lists[index])
            }
        }
}

@Composable
private fun SaveResultsViewModel.Status() {
    if (failed) Text("Could not save. Please try again.", color = NuvioTheme.colors.TextPrimary)
    val failedSync by store.syncFailed.collectAsState(false)
    if (failedSync) Text("Cloud sync unavailable. Changes saved on this device will retry automatically.",
        color = NuvioTheme.colors.TextSecondary)
}

private enum class Destination { CHOOSE, CREATE, APPEND, SELECT, MIX }

@Composable
internal fun SaveResults(
    state: AdvancedDiscoverUiState,
    saveDiscovery: () -> Unit,
    openMix: (String) -> Unit,
    vm: SaveResultsViewModel = hiltViewModel()
) {
    val applied = state.applied ?: return
    if (state.items.isEmpty()) return
    var showing by remember(state.resultRevision) { mutableStateOf(false) }
    DiscoveryButton("Save results", enabled = !state.loading && !state.filteringWatched) { showing = true }
    if (!showing) return
    val snapshot = remember { state }
    val owner = remember { vm.store.owner() }
    val library by vm.store.library.collectAsState(null)
    val lists = library?.takeIf { it.first == owner }?.second.orEmpty().filter { it.series == applied.television }
    var step by remember { mutableStateOf(Destination.CHOOSE) }
    var target by remember { mutableStateOf<CustomCatalog?>(null) }
    val context = LocalContext.current
    fun close() { showing = false }
    fun saved(message: String) {
        close()
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
    val candidates = snapshot.items
    val suggested = snapshot.suggestedName?.takeIf(String::isNotBlank)
        ?: snapshot.saved.find { it.id == snapshot.selectedSavedId }?.name
        ?: if (applied.television) "My shows" else "My movies"
    var name by remember { mutableStateOf(suggested.take(100)) }
    var include by remember { mutableStateOf(candidates.map { it.id }.toSet()) }
    var visible by remember { mutableStateOf(true) }
    val prompt = snapshot.spokenRequest?.takeIf { it.isNotBlank() }
    var live by remember { mutableStateOf(false) }
    var interval by remember { mutableStateOf(CatalogInterval.WEEKLY) }
    var mode by remember { mutableStateOf(TvMixPlayMode.SHUFFLE_ALL) }
    val heading = when (step) {
        Destination.CHOOSE -> "Save results"
        Destination.APPEND -> "Add to catalog"
        Destination.SELECT -> target?.name.orEmpty()
        Destination.MIX -> "Save as TV Mix"
        Destination.CREATE -> "Create catalog"
    }
    fun back() {
        if (vm.busy) return
        when (step) {
            Destination.CHOOSE -> close()
            Destination.SELECT -> step = Destination.APPEND
            else -> step = Destination.CHOOSE
        }
    }
    DiscoveryDialog(heading, ::back) {
        val wide = Modifier.fillMaxWidth()
        vm.Status()
        when (step) {
            Destination.CHOOSE -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (applied.television) item { DiscoveryButton("Save as TV Mix", wide) { step = Destination.MIX } }
                item { DiscoveryButton("Create catalog", wide) { step = Destination.CREATE } }
                if (lists.isNotEmpty()) item { DiscoveryButton("Add to existing catalog", wide) { step = Destination.APPEND } }
                item { DiscoveryButton("Save discovery", wide) { close(); saveDiscovery() } }
            }
            Destination.APPEND -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(lists, key = { it.id }) { list ->
                    DiscoveryButton(list.name, wide) { target = list; step = Destination.SELECT }
                }
            }
            else -> {
                val selected = candidates.filter { it.id in include }
                val valid = !vm.busy && selected.isNotEmpty() && (step == Destination.SELECT || name.isNotBlank())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val saveLive = step == Destination.CREATE && live && prompt != null
                    val saveLabel = if (saveLive) "Save live catalog" else "Save (${selected.size})"
                    DiscoveryButton(saveLabel, Modifier.weight(1f), enabled = valid, primary = true) {
                        if (step == Destination.MIX) vm.saveMix(owner, name, selected, mode) { saved("TV Mix saved") }
                        else vm.saveList(owner, target?.id.takeIf { step == Destination.SELECT }, name,
                            selected, snapshot.reasons, visible,
                            live = if (saveLive) LiveCatalog(requireNotNull(prompt), applied, interval, System.currentTimeMillis()) else null,
                            excluded = if (saveLive) candidates.filterNot { it.id in include } else emptyList(),
                            done = ::saved)
                    }
                    if (step == Destination.MIX) DiscoveryButton("Save & play", Modifier.weight(1f), enabled = valid) {
                        vm.saveMix(owner, name, selected, mode) { id -> close(); openMix(id) }
                    }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (step != Destination.SELECT) item {
                        DiscoveryField("Name", name) { name = it.take(100) }
                    }
                    if (step == Destination.CREATE) item {
                        if (prompt != null) {
                            val section = if (applied.television) "Shows" else "Movies"
                            if (com.nuvio.tv.BuildConfig.FLAVOR == "full") {
                                Text("Appears in $section", color = NuvioTheme.colors.TextSecondary)
                            } else if (owner.user != null) {
                                Text("Syncs to $section on TV", color = NuvioTheme.colors.TextSecondary)
                            }
                        }
                        DiscoveryButton(if (visible) "✓ Show on Home" else "Show on Home", wide) { visible = !visible }
                    }
                    if (step == Destination.CREATE && prompt != null) {
                        item {
                            DiscoveryButton(if (live) "✓ Live catalog" else "Live catalog · Off", wide, enabled = !vm.busy) {
                                live = !live
                            }
                        }
                        if (live) {
                            item { DiscoveryButton("Refresh · " + interval.label, wide) { interval = interval.next() } }
                            item {
                                val storage = if (owner.user == null) "Saves the prompt on this device."
                                    else "Syncs the prompt with your Nuvio profile."
                                Text("$storage Repeats it when ReSeq is open and uses your AI quota. " +
                                    "New matches replace suggestions. Unchecked titles stay excluded.",
                                    color = NuvioTheme.colors.TextSecondary)
                            }
                        }
                    }
                    if (step == Destination.MIX) item {
                        DiscoveryButton("Mix mode · ${mode.label}", wide) {
                            mode = TvMixPlayMode.entries[(mode.ordinal + 1) % TvMixPlayMode.entries.size]
                        }
                    }
                    item {
                        val all = selected.size == candidates.size
                        DiscoveryButton(if (all) "Clear selection" else "Select all", wide) {
                            include = if (all) emptySet() else candidates.map { it.id }.toSet()
                        }
                    }
                    items(candidates, key = { it.id }) { item ->
                        val checked = item.id in include
                        val label = item.name + (item.releaseInfo?.let { " ($it)" } ?: "")
                        DiscoveryButton((if (checked) "✓  " else "○  ") + label, wide) {
                            include = if (checked) include - item.id else include + item.id
                        }
                    }
                }
            }
        }
    }
}

private fun CustomCatalog.changeSchedule(action: LiveCatalog.() -> LiveCatalog) = copy(live = live?.action())

@Composable
internal fun CustomCatalogManager(vm: SaveResultsViewModel = hiltViewModel()) {
    var open by remember { mutableStateOf(false) }
    DiscoveryButton("Custom catalogs") { open = true }
    if (!open) return
    val library by vm.store.library.collectAsState(null)
    val (owner, lists) = library ?: return
    val disabled by vm.layout.disabledHomeCatalogKeys.collectAsState(emptyList())
    var id by remember(owner) { mutableStateOf<String?>(null) }
    val list = lists.find { it.id == id }
    var confirm by remember(list?.id) { mutableStateOf(false) }
    var name by remember(list?.name) { mutableStateOf(list?.name.orEmpty()) }
    val wide = Modifier.fillMaxWidth()
    DiscoveryDialog(list?.name ?: "Custom catalogs", onDismiss = {
        if (list == null) open = false else id = null
    }) {
        vm.Status()
        if (lists.isEmpty()) Text("Choose Save results in Advanced Discover to create your first catalog.",
            color = NuvioTheme.colors.TextPrimary)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (list == null) {
                items(lists, key = { it.id }) { entry ->
                    val hidden = if (entry.key in disabled) " · Hidden from Home" else ""
                    val live = entry.live?.let { if (it.paused) " · Paused" else " · Live" }.orEmpty()
                    DiscoveryButton(entry.name + " · " + entry.active.size + live + hidden, wide) { id = entry.id }
                }
            } else {
                item {
                    DiscoveryField("Name", name) { name = it.take(100) }
                }
                if (name != list.name) item {
                    DiscoveryButton("Rename", wide, enabled = name.isNotBlank() && !vm.busy) {
                        vm.change(owner, list.id) { it.copy(name = name.trim(), renamed = maxOf(it.renamed + 1, System.currentTimeMillis())) }
                    }
                }
                list.live?.let { rule ->
                    item {
                        Text(rule.prompt, color = NuvioTheme.colors.TextPrimary, maxLines = 4,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                        Text("Last updated " + date.format(java.util.Date(rule.refreshed)), color = NuvioTheme.colors.TextSecondary)
                    }
                    item {
                        DiscoveryButton("Refresh · " + rule.interval.label, wide, enabled = !vm.busy) {
                            vm.change(owner, list.id) { it.changeSchedule { copy(interval = interval.next()) } }
                        }
                    }
                    item {
                        DiscoveryButton(if (rule.paused) "Resume live updates" else "Pause live updates", wide, enabled = !vm.busy) {
                            vm.change(owner, list.id) { it.changeSchedule { resetAttempts().copy(paused = !paused) } }
                        }
                    }
                    if (!rule.paused) item {
                        val pending = rule.pending(System.currentTimeMillis())
                        if (rule.nextRetry > 0 && !pending) {
                            val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.MEDIUM)
                            Text("Kept the previous titles. Next retry · " + date.format(java.util.Date(rule.nextRetry)),
                                color = NuvioTheme.colors.TextSecondary)
                        }
                        if (rule.requested) Text("Refresh needs AI and TMDB set up on an active device.",
                            color = NuvioTheme.colors.TextSecondary)
                        val label = when {
                            pending -> "Refreshing…"
                            rule.requested -> "Refresh queued"
                            else -> "Refresh now"
                        }
                        DiscoveryButton(label, wide, enabled = !vm.busy && !pending && !rule.requested) {
                            vm.change(owner, list.id) { it.changeSchedule { resetAttempts().copy(requested = true) } }
                        }
                    }
                }
                item {
                    val hidden = list.key in disabled
                    DiscoveryButton(if (hidden) "Show on Home" else "Hide from Home", wide, enabled = !vm.busy) {
                        vm.toggle(owner, list, hidden)
                    }
                }
                item {
                    DiscoveryButton(if (confirm) "Confirm delete catalog" else "Delete catalog", wide, enabled = !vm.busy) {
                        if (!confirm) confirm = true
                        else vm.change(owner, list.id) { it.copy(name = "Deleted", deleted = true, titles = emptyList()) }
                    }
                }
                items(list.active, key = { it.id }) { title ->
                    DiscoveryButton("Remove · " + title.name, wide, enabled = !vm.busy) {
                        vm.change(owner, list.id) { current ->
                            current.copy(titles = current.titles.map { if (it.id == title.id) it.withoutMetadata() else it })
                        }
                    }
                }
            }
        }
    }
}
