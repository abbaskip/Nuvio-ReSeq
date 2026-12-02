package com.nuvio.tv.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.nuvio.tv.core.playbackqueue.*
import com.nuvio.tv.ui.navigation.Screen
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class PlaybackQueueViewModel @Inject constructor(val repository: PlaybackQueueRepository) : ViewModel()

@Composable
internal fun QueueNavigator(nav: NavHostController, vm: PlaybackQueueViewModel = hiltViewModel(),
    generator: com.nuvio.tv.ui.screens.tvmix.TvMixViewModel,
    resolveLocal: suspend (QueueAction, Int) -> String? = { _, _ -> null }) {
    val scoped by vm.repository.state.collectAsStateWithLifecycle()
    val launch = scoped?.queue?.pending
    val owner = scoped?.owner
    val local by rememberUpdatedState(resolveLocal)
    LaunchedEffect(owner, launch?.token, launch?.failed) {
        if (owner == null || launch == null || launch.failed) return@LaunchedEffect
        val repo = vm.repository
        val a = launch.action
        val needsDraw = a.mode == QueueMode.MIX ||
            (a.mode == QueueMode.SHUFFLE && (launch.origin != LaunchOrigin.MANUAL || a.media.episode == null)) ||
            (a.mode == QueueMode.SEQUENCE && a.media.episode == null)
        val m = launch.selection ?: if (needsDraw) {
            val checkpoint = scoped?.queue?.continuation?.takeIf { launch.origin == LaunchOrigin.GENERATED }
            val pick = try {
                kotlinx.coroutines.withTimeoutOrNull(60_000) { generator.drawQueued(owner.profile, a, checkpoint) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            if (pick == null) {
                repo.submit(owner) { it.failed(launch.token) }
                return@LaunchedEffect
            }
            if (repo.update(owner) { it.selected(launch.token, pick.media, pick.ordered) }?.pending?.selection != pick.media) return@LaunchedEffect
            pick.media
        } else a.media
        val downloaded = if (a.pin == null && !a.chooseSource) local(a.copy(media = m), owner.profile) else null
        val route = downloaded ?: Screen.Stream.createRoute(videoId = m.videoId, contentType = m.type,
            contentId = m.contentId, title = m.title, contentName = m.title, season = m.season, episode = m.episode,
            episodeName = m.episodeTitle, profileId = owner.profile, tvdbContext = m.tvdb ?: "provider",
            startFromBeginning = a.fromBeginning, autoSelectStream = a.pin == null && !a.chooseSource,
            manualSelection = a.pin != null || a.chooseSource)
        if (repo.claimLaunch(owner, launch.token)) {
            runCatching {
                nav.navigate(route + "&queueTicket=" + launch.token) {
                    val prior = nav.currentDestination
                    if (prior != null && prior.route?.startsWith("player/") == true) popUpTo(prior.id) { inclusive = true }
                }
            }.onFailure { repo.submit(owner) { it.failed(launch.token) } }
        }
    }
}

@Composable
internal fun queueRouteActive(ticket: String?, nav: NavHostController, vm: PlaybackQueueViewModel): Boolean {
    if (ticket.isNullOrBlank()) return true
    val scoped by vm.repository.state.collectAsStateWithLifecycle()
    val queue = scoped?.queue ?: return false
    val active = queue.pending?.let { it.token == ticket && !it.failed } == true || queue.current?.instance == ticket
    LaunchedEffect(ticket, active) { if (!active) nav.popBackStack() }
    return active
}

@Composable
internal fun FullscreenLiveQueue(channel: String?, playing: Boolean, vm: PlaybackQueueViewModel = hiltViewModel()) {
    var committed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(channel, playing) {
        if (channel != null && channel != committed && playing) {
            committed = channel
            vm.repository.owner()?.let { owner -> vm.repository.submit(owner) { q ->
                if (q.current != null || q.pending != null || q.continuation != null || (!q.parked && q.entries.isNotEmpty())) q.stop() else q
            } }
        }
    }
}

internal data class QueueDestination(val name: String, val enqueue: (QueueAction, Boolean) -> Unit)
internal val LocalQueueDestination = staticCompositionLocalOf<QueueDestination?> { null }

@Composable
internal fun QueueEntryActions(media: QueueMedia?, close: () -> Unit, mode: QueueMode = QueueMode.ITEM,
    includeWatched: Boolean = false, mixDefinition: String? = null, vm: PlaybackQueueViewModel = hiltViewModel()) {
    if (media == null) return
    val scoped by vm.repository.state.collectAsStateWithLifecycle()
    val owner = scoped?.owner ?: return
    val destination = LocalQueueDestination.current
    val action = QueueAction(media, mode, includeWatched = includeWatched, mixDefinition = mixDefinition)
    for ((label, next) in listOf("Play next" to true, "Add to queue" to false)) {
        Button(onClick = {
            if (destination == null) vm.repository.submit(owner) { it.enqueue(action, next) }
            else destination.enqueue(action, next)
            close()
        }) {
            Text(label + (if (mode == QueueMode.SHUFFLE) " · Shuffle" else "") + (destination?.let { " on " + it.name } ?: ""))
        }
    }
}

@Composable
internal fun PlaybackQueueButton(modifier: Modifier = Modifier, vm: PlaybackQueueViewModel = hiltViewModel(),
    trigger: (@Composable (() -> Unit) -> Unit)? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (trigger != null) trigger { open = true }
    else Button(modifier = modifier, onClick = { open = true }) { Text("Playback queue") }
    if (!open) return
    val scoped by vm.repository.state.collectAsStateWithLifecycle()
    val error by vm.repository.error.collectAsStateWithLifecycle()
    val queue = scoped?.queue
    fun edit(change: (PlaybackQueue) -> PlaybackQueue) {
        scoped?.owner?.let { vm.repository.submit(it, change) }
    }
    Dialog(onDismissRequest = { open = false }) {
        Surface(shape = MaterialTheme.shapes.large) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Playback queue", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { open = false }) { Text("Close") }
                    }
                }
                if (error != null) item { Text(error.orEmpty(), color = MaterialTheme.colorScheme.error) }
                if (queue == null) item { Text("Opening this profile’s queue…") }
                if (queue != null) {
                    item { Text(queue.current?.let { "Playing · " + it.media.label() } ?: "Playback stopped") }
                    if (queue.pending == null && queue.current == null) queue.suspended?.let { previous -> item {
                        TextButton(onClick = { edit { it.resumePrevious() }; open = false }) { Text("Resume " + previous.media.label()) }
                    } }
                    queue.continuation?.let { ctx -> item { Text("Continues · " + ctx.anchor.title + " (" + ctx.action.mode.name.lowercase() + ")") } }
                    if (queue.entries.isEmpty()) item { Text("No upcoming items") }
                    if (queue.continuation != null && queue.completedInstance != null && queue.pending == null) item {
                        TextButton(onClick = { edit { it.resumeContinuation() }; open = false }) { Text("Continue playback") }
                    }
                    if (queue.entries.isNotEmpty()) item {
                        Row {
                            if ((queue.current == null || queue.parked) && queue.pending == null)
                                TextButton(onClick = { edit { it.startQueue() }; open = false }) {
                                    Text(if (queue.parked) "Resume queue" else "Start queue")
                                }
                            TextButton(onClick = { edit { it.clear() } }) { Text("Clear queue") }
                        }
                    }
                    if (queue.pending?.failed == true) item {
                        Text("Playback could not start.")
                        TextButton(onClick = { edit { it.retry() }; open = false }) { Text("Retry playback") }
                        if (queue.current != null) TextButton(onClick = { edit { it.resumePrevious() }; open = false }) { Text("Resume previous item") }
                        val failedId = queue.pending.entryId
                        TextButton(onClick = { edit { it.chooseAnotherSource(failedId) }; open = false }) { Text("Choose another source") }
                        if (failedId != null) TextButton(onClick = { edit { it.remove(failedId) } }) { Text("Skip entry") }
                    }
                    itemsIndexed(queue.entries, key = { _, entry -> entry.id }) { index, entry ->
                        Column {
                            Text((index + 1).toString() + ". " + entry.action.media.label())
                            Row {
                                if (index > 0) TextButton(onClick = {
                                    val before = queue.entries[index - 1].id
                                    edit { it.move(entry.id, before) }
                                }) { Text("Up") }
                                if (index < queue.entries.lastIndex) TextButton(onClick = {
                                    val before = queue.entries.getOrNull(index + 2)?.id
                                    edit { it.move(entry.id, before) }
                                }) { Text("Down") }
                                TextButton(modifier = Modifier.semantics { contentDescription = "Remove " + entry.action.media.label() + " from queue" },
                                    onClick = { edit { it.remove(entry.id) } }) { Text("Remove") }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun QueueMedia.label() = if (episode == null) title else "$title · S${season ?: 0} E$episode"
