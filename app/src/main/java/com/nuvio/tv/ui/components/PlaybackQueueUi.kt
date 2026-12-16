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
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.theme.LocalTouchSettings
import com.nuvio.tv.ui.theme.NuvioTheme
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
            Text(label + (if (mode == QueueMode.SHUFFLE) " Â· Shuffle" else "") + (destination?.let { " on " + it.name } ?: ""))
        }
    }
}

@Composable
internal fun PlaybackQueueButton(modifier: Modifier = Modifier, vm: PlaybackQueueViewModel = hiltViewModel(),
    trigger: (@Composable (() -> Unit) -> Unit)? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (trigger != null) trigger { open = true }
    else SettingsDialogActionButton(stringResource(R.string.playback_queue_title), { open = true }, modifier = modifier)
    if (open) PlaybackQueueDialog(onDismiss = { open = false }, vm = vm)
}

@Composable
internal fun PlaybackQueueDialog(onDismiss: () -> Unit, vm: PlaybackQueueViewModel = hiltViewModel()) {
    val scoped by vm.repository.state.collectAsStateWithLifecycle()
    val error by vm.repository.error.collectAsStateWithLifecycle()
    val queue = scoped?.queue
    val colors = NuvioTheme.colors
    val spacing = NuvioTheme.spacing
    val closeFocus = remember { FocusRequester() }
    fun edit(change: (PlaybackQueue) -> PlaybackQueue) {
        scoped?.owner?.let { vm.repository.submit(it, change) }
    }
    fun play(change: (PlaybackQueue) -> PlaybackQueue) {
        edit(change)
        onDismiss()
    }
    NuvioDialog(
        onDismiss = onDismiss, title = "", width = 480.dp,
        usePlatformDefaultWidth = false, contentSpacing = spacing.md
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
            Icon(Icons.AutoMirrored.Filled.PlaylistPlay, null, tint = colors.Primary, modifier = Modifier.size(28.dp))
            Text(stringResource(R.string.playback_queue_title), Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge, color = colors.TextPrimary)
            SettingsDialogActionButton(stringResource(R.string.action_close), onDismiss,
                modifier = Modifier.focusRequester(closeFocus))
        }
        if (!LocalTouchSettings.current) LaunchedEffect(Unit) { closeFocus.requestFocus() }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
            contentPadding = PaddingValues(horizontal = spacing.xs, vertical = spacing.xs)
        ) {
            error?.let { message -> item { Text(message, color = colors.Error) } }
            if (queue == null) {
                item { Text("Opening this profile’s queue…", color = colors.TextSecondary) }
                return@LazyColumn
            }
            item {
                val current = queue.current
                if (current != null) {
                    Column(Modifier.fillMaxWidth().background(colors.BackgroundCard, MaterialTheme.shapes.medium)
                        .padding(spacing.md), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        Text("Now playing", style = MaterialTheme.typography.labelMedium, color = colors.Primary)
                        Text(current.media.label(), style = MaterialTheme.typography.titleMedium,
                            color = colors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                } else Text("Playback stopped", color = colors.TextSecondary)
            }
            if (queue.pending == null && queue.current == null) queue.suspended?.let { previous ->
                item { SettingsDialogActionButton("Resume " + previous.media.label(), { play { it.resumePrevious() } }) }
            }
            queue.continuation?.let { ctx ->
                item { Text("Continues · " + ctx.anchor.title + " (" + ctx.action.mode.name.lowercase() + ")",
                    color = colors.TextSecondary) }
            }
            if (queue.continuation != null && queue.completedInstance != null && queue.pending == null) {
                item { SettingsDialogActionButton("Continue playback", { play { it.resumeContinuation() } }) }
            }
            if (queue.pending?.failed == true) {
                item { Text("Playback could not start.", color = colors.Error) }
                item { SettingsDialogActionButton("Retry playback", { play { it.retry() } }) }
                if (queue.current != null) {
                    item { SettingsDialogActionButton("Resume previous item", { play { it.resumePrevious() } }) }
                }
                val failedId = queue.pending.entryId
                item { SettingsDialogActionButton("Choose another source", { play { it.chooseAnotherSource(failedId) } }) }
                if (failedId != null) item { SettingsDialogActionButton("Skip entry", { edit { it.remove(failedId) } }) }
            }
            if (queue.entries.isEmpty()) {
                item { Text("No upcoming items", color = colors.TextSecondary) }
            } else {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                        if ((queue.current == null || queue.parked) && queue.pending == null) {
                            SettingsDialogActionButton(if (queue.parked) "Resume queue" else "Start queue",
                                { play { it.startQueue() } }, primary = true)
                        }
                        SettingsDialogActionButton("Clear queue", {
                            closeFocus.requestFocus()
                            edit { it.clear() }
                        })
                    }
                }
                item { Text("Up next · " + queue.entries.size, color = colors.TextSecondary,
                    style = MaterialTheme.typography.labelLarge) }
            }
            itemsIndexed(queue.entries, key = { _, entry -> entry.id }) { index, entry ->
                val label = entry.action.media.label()
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    Text("${index + 1}. $label", color = colors.TextPrimary, style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                        if (index > 0) SettingsDialogActionButton("Up", {
                            val before = queue.entries[index - 1].id
                            edit { it.move(entry.id, before) }
                        })
                        if (index < queue.entries.lastIndex) SettingsDialogActionButton("Down", {
                            val before = queue.entries.getOrNull(index + 2)?.id
                            edit { it.move(entry.id, before) }
                        })
                        SettingsDialogActionButton("Remove", {
                            if (queue.entries.size == 1) closeFocus.requestFocus()
                            edit { it.remove(entry.id) }
                        }, modifier = Modifier.semantics { contentDescription = "Remove $label from queue" })
                    }
                    if (index < queue.entries.lastIndex) HorizontalDivider(color = colors.Border)
                }
            }
        }
    }
}

private fun QueueMedia.label() = if (episode == null) title else "$title Â· S${season ?: 0} E$episode"
