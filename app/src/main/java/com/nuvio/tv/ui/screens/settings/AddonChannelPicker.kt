package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.nuvio.tv.livetv.data.AddonLiveChannels
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.tv.livetv.ui.LiveTvSettingsViewModel
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.collection.NuvioTextField
import com.nuvio.tv.ui.theme.LocalTouchSettings
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal sealed interface AddonChannelTarget {
    data class New(val catalog: AddonLiveChannels.Catalog) : AddonChannelTarget
    data class Edit(val playlist: PlaylistSource) : AddonChannelTarget
}

@Composable
internal fun AddonChannelPicker(target: AddonChannelTarget, vm: LiveTvSettingsViewModel, close: () -> Unit) {
    val source = (target as? AddonChannelTarget.Edit)?.playlist
    val touch = LocalTouchSettings.current
    val scope = rememberCoroutineScope()
    var catalog by remember(target) { mutableStateOf((target as? AddonChannelTarget.New)?.catalog) }
    var picking by remember(target) { mutableStateOf(false) }
    var channels by remember(target) { mutableStateOf<List<AddonLiveChannels.Choice>?>(null) }
    var query by remember(target) { mutableStateOf("") }
    var error by remember(target) { mutableStateOf<String?>(null) }
    var saving by remember(target) { mutableStateOf(false) }
    val selected = remember(target) { mutableStateMapOf<String, Boolean>() }
    val first = remember { FocusRequester() }
    val saveButton = remember { FocusRequester() }

    LaunchedEffect(target, picking) {
        try {
            val current = catalog ?: vm.addonCatalog(requireNotNull(source)).also { catalog = it }
            if (picking) {
                val choices = vm.addonChoices(current)
                val initial = source?.addonChannelRefs ?: if (source == null) emptyList() else choices.map { it.ref }
                selected.putAll(initial.associateWith { true })
                channels = choices
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Could not load the channel list." }
    }
    val ready = catalog != null && (!picking || channels != null)
    LaunchedEffect(ready, error) {
        if (!touch && (ready || error != null)) {
            withFrameNanos { }
            runCatching { first.requestFocus() }
        }
    }
    fun save(refs: Set<String>?) {
        val current = catalog ?: return
        if (saving) return
        saving = true
        scope.launch {
            try {
                vm.saveAddonChannels(current, refs, source)
                close()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Could not save the channel list." }
            finally { saving = false }
        }
    }
    NuvioDialog(onDismiss = close, title = source?.name ?: catalog?.title.orEmpty(),
        contentSpacing = 8.dp, contentPadding = 16.dp) {
        when {
            error != null -> {
                Text(error.orEmpty(), color = NuvioTheme.colors.TextPrimary)
                SettingsDialogActionButton("Close", close, modifier = Modifier.focusRequester(first))
            }
            !ready -> Text("Loading channels…", color = NuvioTheme.colors.TextPrimary)
            !picking -> {
                SettingsActionRow(if (source == null) "Add all channels" else "Use all channels",
                    subtitle = "Include new channels automatically when the list updates.",
                    onClick = { save(null) }, enabled = !saving, modifier = Modifier.focusRequester(first))
                SettingsActionRow("Select individual channels",
                    subtitle = source?.addonChannelRefs?.let { "${it.size} selected" } ?: "Search by channel or group.",
                    onClick = { picking = true }, enabled = !saving)
            }
            else -> {
                if (touch) androidx.compose.material3.OutlinedTextField(query, { query = it },
                    Modifier.fillMaxWidth(), singleLine = true, placeholder = { androidx.compose.material3.Text("Search channels or groups") })
                else NuvioTextField(query, { query = it }, Modifier.fillMaxWidth(), "Search channels or groups", first)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsDialogActionButton("Save (${selected.size})", { save(selected.keys.toSet()) },
                        primary = true, enabled = selected.isNotEmpty() && !saving, modifier = Modifier.focusRequester(saveButton))
                    SettingsDialogActionButton("Clear", { selected.clear() })
                    SettingsDialogActionButton("Cancel", close)
                }
                val filtered = remember(channels, query) {
                    val term = query.trim()
                    channels.orEmpty().filter { it.title.contains(term, true) || it.group.contains(term, true) }
                }
                if (filtered.isEmpty()) Text("No matching channels", color = NuvioTheme.colors.TextSecondary)
                LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(filtered, key = { it.ref }) { channel ->
                        SettingsToggleRow(channel.title, channel.group, channel.ref in selected,
                            onToggle = {
                                if (selected.remove(channel.ref) == null) selected[channel.ref] = true
                            }, modifier = Modifier.focusProperties {
                                if (selected.isNotEmpty()) right = saveButton
                            })
                    }
                }
            }
        }
    }
}
