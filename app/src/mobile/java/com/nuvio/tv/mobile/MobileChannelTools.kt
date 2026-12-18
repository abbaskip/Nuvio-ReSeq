package com.nuvio.tv.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.ui.LiveTvViewModel

@Composable
internal fun MobilePinPrompt(title: String, close: () -> Unit, tryUnlock: (String) -> Boolean) {
    var value by remember(title) { mutableStateOf("") }
    var rejected by remember(title) { mutableStateOf(false) }
    TouchSheet(close) {
        Column(Modifier.fillMaxWidth().imePadding().padding(12.dp)) {
            SectionTitle(title)
            OutlinedTextField(value, { value = it; rejected = false }, singleLine = true, shape = RectangleShape,
                label = { Text("Parental PIN") }, visualTransformation = PasswordVisualTransformation(), isError = rejected)
            if (rejected) Label("Incorrect PIN.")
            Action("Unlock") { rejected = !tryUnlock(value); if (rejected) value = "" }
        }
    }
}

@Composable
internal fun MobileChannelEditor(channel: LiveChannel, vm: LiveTvViewModel, close: () -> Unit) {
    val ui by vm.uiState.collectAsStateWithLifecycle()
    val user by vm.userState.collectAsStateWithLifecycle()
    var name by remember(channel.key) { mutableStateOf(channel.name) }
    var number by remember(channel.key) { mutableStateOf(channel.number.toString()) }
    var group by remember { mutableStateOf("") }
    var copies by remember { mutableStateOf(false) }
    var assigningEpg by remember(channel.key) { mutableStateOf(false) }
    if (assigningEpg) {
        MobileChannelEpgPicker(channel, vm) { assigningEpg = false }
        return
    }
    TouchSheet(close) {
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { SectionTitle(channel.name)
                MobileTextInput("Channel name", name) { name = it }
                MobileTextInput("Channel number", number) { if (it.all(Char::isDigit)) number = it }
                Action("Save channel") { vm.renameChannel(channel, name.trim().ifEmpty { null }); vm.setChannelNumber(channel, number.toIntOrNull()); close() }
                Action(if (channel.key in user.favorites) "Remove from favourites" else "Add to favourites") { vm.toggleFavorite(channel) }
                Action("Assign EPG") { assigningEpg = true }
                Action("Hide channel") { vm.hideChannel(channel); close() }
                Action("Hide from guide · Keep in Sports Hub") { vm.hideChannel(channel, keepForSports = true); close() }
                val position = ui.channels.indexOfFirst { it.key == channel.key }
                if (position >= 0 && vm.canReorder(ui.selectedGroupId)) {
                    fun move(step: Int) {
                        val order = ui.channels.map { it.key }.toMutableList()
                        order.add(position + step, order.removeAt(position))
                        vm.saveOrder(ui.selectedGroupId, order)
                    }
                    Row {
                        if (position > 0) Action("Move up") { move(-1) }
                        if (position < ui.channels.lastIndex) Action("Move down") { move(1) }
                    }
                }
                Action("Copy to a group") { copies = !copies }
                if (vm.isCopyIn(ui.selectedGroupId, channel)) Action("Remove copy from this group") { vm.removeCopy(ui.selectedGroupId, channel); close() }
            }
            if (copies) items(vm.copyTargets(channel).filterNot { it.locked }) { to ->
                Action("Copy to " + to.title) { vm.copyToGroup(to.id, channel); close() }
            }
            item {
                SectionTitle("Custom groups")
            }
            items(ui.customGroups) { g ->
                Action(g.title) { vm.addToGroup(g.id, channel); close() }
                if (g.id == ui.selectedGroupId) Action("Remove from " + g.title) { vm.removeFromGroup(g.id, channel); close() }
            }
            item { MobileTextInput("New group name", group) { group = it }
                Action("Create group with channel") { if (group.isNotBlank()) { vm.createGroupWith(group.trim(), channel); close() } }
            }
        }
    }
}

@Composable
private fun MobileChannelEpgPicker(channel: LiveChannel, vm: LiveTvViewModel, close: () -> Unit) {
    val sources by vm.epgSources.collectAsStateWithLifecycle()
    val user by vm.userState.collectAsStateWithLifecycle()
    val automatic by vm.epgAutoMatches.collectAsStateWithLifecycle()
    val loading by vm.epgListsLoading.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val current = user.epgOverrides[channel.key]
    val match = current ?: automatic[channel.key]
    val matchedSource = sources.firstOrNull { it.sourceId == match?.sourceId }
    val matchedChannel = matchedSource?.channels?.firstOrNull { it.id == match?.xmltvId }
    var sourceId by remember(channel.key) { mutableStateOf<String?>(null) }
    var choosingSource by remember { mutableStateOf(false) }
    var query by remember(channel.key) { mutableStateOf("") }
    LaunchedEffect(vm) { vm.ensureEpgLists() }
    DisposableEffect(vm) { onDispose { vm.commitEpgChanges() } }

    val rows = remember(sources, sourceId, query, match) {
        val words = query.trim().lowercase().split(Regex("""\s+""")).filter { it.isNotBlank() }
        sources.asSequence().filter { sourceId == null || it.sourceId == sourceId }
            .flatMap { source ->
                source.channels.asSequence()
                    .filter { entry ->
                        val text = (entry.names + entry.id).joinToString(" ").lowercase()
                        words.all { it in text }
                    }
                    .map { source to it }
            }
            .sortedWith(compareBy({ (source, entry) -> !(match?.sourceId == source.sourceId && match.xmltvId == entry.id) },
                { (_, entry) -> entry.displayName.lowercase() }, { (source, _) -> source.name }))
            .toList()
    }
    TouchSheet(close) {
        BrowseHeading("Assign EPG") { close() }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Label(channel.name)
            Label(when {
                current?.isNone == true -> "No guide"
                match == null -> "Automatic matching · No guide found"
                else -> listOfNotNull(if (current == null) "Automatic matching" else "Assigned",
                    matchedChannel?.displayName ?: match.xmltvId, matchedSource?.name).joinToString(" · ")
            }, small = true)
            Row {
                Action("Automatic", selected = current == null) { vm.resetChannelEpg(channel) }
                Action("No guide", selected = current?.isNone == true) { vm.unassignChannelEpg(channel) }
            }
            Box {
                Action(sources.firstOrNull { it.sourceId == sourceId }?.name ?: "All guides") { choosingSource = true }
                DropdownMenu(expanded = choosingSource, onDismissRequest = { choosingSource = false }) {
                    DropdownMenuItem(text = { Text("All guides") }, onClick = { sourceId = null; choosingSource = false })
                    sources.forEach { source ->
                        DropdownMenuItem(text = { Text(source.name) }, onClick = { sourceId = source.sourceId; choosingSource = false })
                    }
                }
            }
            MobileTextInput("Search channel name or ID", query) { query = it }
        }
        LazyColumn(Modifier.fillMaxWidth().imePadding(), contentPadding = PaddingValues(12.dp)) {
            if (rows.isEmpty()) item {
                Label(when {
                    loading || status.loading -> "Reading guides…"
                    sources.isEmpty() -> "Add an XMLTV guide in Live TV sources."
                    else -> "No guide channels match."
                })
            }
            items(rows) { (source, entry) ->
                Action(entry.displayName, Modifier.fillMaxWidth(),
                    selected = match?.sourceId == source.sourceId && match.xmltvId == entry.id) {
                    vm.setChannelEpg(channel, source.sourceId, entry.id)
                }
                Label("${source.name} · ${entry.id}", Modifier.padding(start = 12.dp, bottom = 6.dp), small = true)
            }
        }
    }
}
