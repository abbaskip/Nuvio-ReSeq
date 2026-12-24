package com.nuvio.tv.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import coil3.compose.AsyncImage
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.core.playbackqueue.*
import com.nuvio.tv.livetv.model.LiveChannel

internal val LocalDestinationRouting = staticCompositionLocalOf<MobileDestinationRouting?> { null }
internal data class DestinationChoice(val session: String, val name: String, val action: QueueAction?, val channel: String?, val local: () -> Unit)
internal class MobileDestinationRouting(val controller: ConnectController) {
    var pending by mutableStateOf<DestinationChoice?>(null)
    val connected get() = controller.attached.value != null
    fun vod(action: QueueAction, local: () -> Unit) = offer(action, null, local)
    fun live(channel: LiveChannel, local: () -> Unit) = offer(null, connectChannelKey(channel.key), local)
    private fun offer(action: QueueAction?, channel: String?, local: () -> Unit) {
        val tv = controller.attached.value
        if (tv == null) local() else pending = DestinationChoice(tv.session, tv.name, action, channel, local)
    }
    fun choose(op: RemoteOperation?) {
        val choice = pending ?: return
        pending = null
        if (op == null) choice.local() else if (controller.attached.value?.session == choice.session) {
            controller.send(controller.command(op, action = choice.action, entry = choice.channel))
        }
    }
}

@Composable internal fun MobileDestinationPrompt(routing: MobileDestinationRouting) {
    val request = routing.pending ?: return
    val attached by routing.controller.attached.collectAsStateWithLifecycle()
    if (attached?.session != request.session) {
        LaunchedEffect(request) { routing.pending = null }
        return
    }
    TouchSheet({ routing.pending = null }) {
        SectionTitle("Where to play")
        Action("Play on " + request.name) { routing.choose(if (request.channel == null) RemoteOperation.PLAY_NOW else RemoteOperation.TUNE) }
        Action("Play locally") { routing.choose(null) }
        if (request.channel == null) {
            Action("Play next on " + request.name) { routing.choose(RemoteOperation.PLAY_NEXT) }
            Action("Add to queue on " + request.name) { routing.choose(RemoteOperation.ENQUEUE) }
        }
    }
}

@Composable internal fun MobileNativeBar(routing: MobileDestinationRouting, live: com.nuvio.tv.livetv.ui.LiveTvViewModel) {
    val controller = routing.controller
    val attached by controller.attached.collectAsStateWithLifecycle()
    val tv = attached ?: return
    val page by controller.page.collectAsStateWithLifecycle()
    val visibleQueue = page?.takeIf { it.epoch == tv.state.epoch && it.queueRevision == tv.state.queueRevision } ?: tv.state
    val snapshot = tv.state
    val p = snapshot.playback
    var expanded by rememberSaveable(tv.session) { mutableStateOf(false) }
    var remote by rememberSaveable(tv.session) { mutableStateOf(false) }
    var queue by rememberSaveable(tv.session) { mutableStateOf(false) }
    val status by controller.message.collectAsStateWithLifecycle()
    fun dispatch(op: RemoteOperation, pos: Long? = null, paused: Boolean? = null, id: String? = null, before: String? = null) {
        controller.send(controller.command(op, position = pos, paused = paused, entry = id, before = before))
    }
    val channels by live.displayChannels.collectAsStateWithLifecycle()
    val channelKey = snapshot.current?.channel
    val channel by produceState<LiveChannel?>(null, channels, channelKey) {
        value = null
        if (channelKey != null) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            channels.firstOrNull { connectChannelKey(it.key) == channelKey }
        }
    }
    val row = snapshot.current
    val details = row?.detailLabel().orEmpty()
    val next = snapshot.showNext
    val playPause = { dispatch(RemoteOperation.SET_PAUSED, paused = p.playing) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp).clip(RoundedCornerShape(14.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant).clickable { expanded = true }.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val logo = channel?.logo
        if (logo != null) AsyncImage(logo, null, Modifier.size(42.dp)) else Icon(Icons.Default.Tv, null)
        Column(Modifier.weight(1f)) {
            Label(tv.name, small = true)
            Label(snapshot.current?.title ?: if (p.live) "Live TV" else "Connected · Idle", strong = true)
        }
        if (p.canPause) PlayerIcon(if (p.playing) "Pause" else "Play", if (p.playing) Icons.Default.Pause else Icons.Default.PlayArrow, onClick = playPause)
        if (next) PlayerIcon("Next", Icons.Default.SkipNext) { dispatch(RemoteOperation.NEXT) }
        if (tv.hasRemote == true) PlayerIcon("TV remote", Icons.Default.SettingsRemote) { remote = true }
    }
    if (remote && tv.hasRemote == true) TouchSheet({ remote = false }) { MobileTvRemote(tv, controller) }
    if (expanded) TouchSheet({ expanded = false }) {
        LazyColumn(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                SectionTitle(tv.name)
                if (tv.hasRemote == true) Action("Open TV remote") { expanded = false; remote = true }
                if (tv.hasRemote == false) Label("Update ReSeq on this TV to use the remote.", small = true)
                channel?.logo?.let { AsyncImage(it, channel?.name, Modifier.fillMaxWidth().height(100.dp)) }
                Label(row?.title ?: if (p.live) "Live TV" else "Idle", strong = true, lines = 5)
                if (details.isNotEmpty()) Label(details, small = true, lines = 6)
                status?.let { Label(it) }
                snapshot.context?.let { Label("Continuation · " + it.lowercase()) }

                if (snapshot.sources.isNotEmpty()) {
                    SectionTitle("Choose a source on " + tv.name)
                    snapshot.sources.forEach { source ->
                        Action(source.label) { dispatch(RemoteOperation.CHOOSE_SOURCE, id = source.id) }
                    }
                }
                if (p.canSeek) {
                    var scrub by remember(tv.session, snapshot.instance) { mutableStateOf<Float?>(null) }
                    Slider(value = scrub ?: (p.position.toFloat() / p.duration.coerceAtLeast(1)).coerceIn(0f, 1f),
                        onValueChange = { scrub = it }, onValueChangeFinished = {
                            scrub?.let { controller.seekFromPhone((it * p.duration).toLong()) }; scrub = null
                        })
                    Label(playerTime(p.position) + " / " + playerTime(p.duration), small = true)
                }
                if (!snapshot.pending && snapshot.instance == null) snapshot.resumeTitle?.let { title ->
                    Action("Resume " + title) { dispatch(RemoteOperation.RESUME_PREVIOUS) }
                }
                if (snapshot.failed) {
                    Label("Playback could not start on " + tv.name)
                    Action("Retry playback") { dispatch(RemoteOperation.RETRY) }
                    Action("Choose another source") { dispatch(RemoteOperation.UNPIN, id = snapshot.failedEntry) }
                    snapshot.failedEntry?.let { entry ->
                        Action("Skip entry") { dispatch(RemoteOperation.REMOVE, id = entry) }
                    }
                    if (snapshot.instance != null) Action("Resume previous item") { dispatch(RemoteOperation.RESUME_PREVIOUS) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    if (p.canSeek) SeekThirty(false) { controller.seekFromPhone(-30_000, relative = true) }
                    if (p.canPause) PlayerIcon(if (p.playing) "Pause" else "Play", if (p.playing) Icons.Default.Pause else Icons.Default.PlayArrow, true, playPause)
                    if (p.canSeek) SeekThirty(true) { controller.seekFromPhone(30_000, relative = true) }
                    if (next) PlayerIcon("Next", Icons.Default.SkipNext) { dispatch(RemoteOperation.NEXT) }
                    if (snapshot.instance != null || snapshot.pending) PlayerIcon("Stop", Icons.Default.Stop) { dispatch(RemoteOperation.STOP) }
                }
                if (!p.live) Action("Queue (" + snapshot.total + ")") { queue = !queue }
                Action("Disconnect") { controller.disconnect(); expanded = false }
            }
            if (queue && !p.live) {
                if (snapshot.total > 0) item {
                    if (!snapshot.pending && (snapshot.parked || snapshot.instance == null)) Action(if (snapshot.parked) "Resume queue" else "Start queue") { dispatch(RemoteOperation.START) }
                    Action("Clear queue") { dispatch(RemoteOperation.CLEAR) }
                }
                item {
                    Row {
                        if (visibleQueue.offset > 0) Action("Previous page") {
                            val offset = (visibleQueue.offset - 50).coerceAtLeast(0)
                            if (offset == 0) controller.page.value = null else controller.send(controller.command(RemoteOperation.SNAPSHOT, offset = offset))
                        }
                        if (visibleQueue.offset + 50 < snapshot.total) Action("Next page") {
                            controller.send(controller.command(RemoteOperation.SNAPSHOT, offset = visibleQueue.offset + 50))
                        }
                    }
                }
                itemsIndexed(visibleQueue.items, key = { _, row -> row.id }) { idx, row ->
                    Label((idx + visibleQueue.offset + 1).toString() + ". " + row.title)
                    val episode = row.detailLabel()
                    if (episode.isNotEmpty()) Label(episode, small = true)
                    Row {
                        if (idx > 0) Action("Up") { dispatch(RemoteOperation.MOVE, id = row.id, before = visibleQueue.items[idx-1].id) }
                        if (idx < visibleQueue.items.lastIndex) Action("Down") {
                            dispatch(RemoteOperation.MOVE, id = row.id, before = visibleQueue.items.getOrNull(idx + 2)?.id)
                        }
                        Action("Remove") { dispatch(RemoteOperation.REMOVE, id = row.id) }
                    }
                }
            }
        }
    }
}

@Composable internal fun SeekThirty(forward: Boolean, click: () -> Unit) {
    IconButton(onClick = click, modifier = Modifier.semantics { contentDescription = if (forward) "Forward 30 seconds" else "Back 30 seconds" }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (forward) Icons.Default.FastForward else Icons.Default.FastRewind, null, Modifier.size(22.dp))
            Label("30s", small = true)
        }
    }
}
