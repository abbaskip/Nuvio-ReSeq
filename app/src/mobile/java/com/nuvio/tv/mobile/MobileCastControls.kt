package com.nuvio.tv.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.fragment.app.FragmentActivity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.mediarouter.app.MediaRouteChooserDialogFragment
import androidx.mediarouter.app.MediaRouteControllerDialogFragment
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.MediaTrack
import com.nuvio.tv.core.playbackqueue.SavedTv

// A service name is a display label, not a unique pairing identifier. Keep both saved
// choices available if more than one TV has used the same name.
internal fun savedTvRows(paired: List<SavedTv>, nearby: List<String>): List<SavedTv> {
    val counts = paired.groupingBy { it.service }.eachCount()
    return paired.filter { it.service !in nearby || counts[it.service] != 1 }
}

@Composable internal fun MobileCastButton(casting: MobileCasting = LocalCasting.current) {
    val activity = LocalActivity.current as FragmentActivity
    val state by casting.state.collectAsStateWithLifecycle()
    var picker by rememberSaveable { mutableStateOf(false) }
    val native = LocalDestinationRouting.current?.controller
    val attached = native?.attached?.collectAsStateWithLifecycle()?.value
    var remote by rememberSaveable(attached?.session) { mutableStateOf(false) }
    PlayerIcon("Connect", if (state.device == null && attached == null) Icons.Default.Cast else Icons.Default.CastConnected) { picker = true }
    LaunchedEffect(attached?.session) { if (attached != null) picker = false }
    if (remote && attached?.hasRemote == true && native != null) {
        TouchSheet({ remote = false }) { MobileTvRemote(attached, native) }
    }
    if (!picker) return
    if (native != null) {
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        LaunchedEffect(native, owner) {
            owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                try {
                    native.resumeSaved()
                    native.discover()
                    while (true) {
                        kotlinx.coroutines.delay(3_000)
                        native.refreshDiscovery()
                    }
                } finally {
                    native.stopDiscovery()
                }
            }
        }
    }
    TouchSheet({ picker = false; native?.cancelPairing() }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SectionTitle("Select a device")
            val eligible = native?.enrollment?.eligibility?.collectAsStateWithLifecycle()?.value
            if (native == null || eligible == null) {
                Label("Sign in and open the same unlocked Nuvio profile on both devices.")
            } else {
                var manual by remember { mutableStateOf(false) }
                var address by remember { mutableStateOf("") }
                var invalid by remember { mutableStateOf(false) }
                val devices by native.devices.collectAsStateWithLifecycle()
                val paired by native.paired.collectAsStateWithLifecycle(initialValue = emptyList())
                val status by native.message.collectAsStateWithLifecycle()
                val scope = rememberCoroutineScope()
                var forget by remember { mutableStateOf<SavedTv?>(null) }
                var forgetAll by remember { mutableStateOf(false) }
                val target = forget
                if (target != null || forgetAll) {
                    fun closeDialog() { forget = null; forgetAll = false }
                    AlertDialog(
                        onDismissRequest = { closeDialog() },
                        title = { Text(if (target != null) "Forget ${target.name}?" else "Forget all paired TVs?") },
                        text = { Text(if (target != null)
                            "${target.address}\n\nOnly this TV will be removed from this profile on your phone. Pair again to reconnect."
                            else "This removes every TV pairing on this phone across all profiles.") },
                        confirmButton = { TextButton(onClick = {
                            if (target != null) native.forgetTv(target)
                            else {
                                native.clearDestinations()
                                scope.launch { native.enrollment.forget() }
                            }
                            closeDialog()
                        }) { Text(if (target != null) "Forget TV" else "Forget all") } },
                        dismissButton = { TextButton(onClick = { closeDialog() }) { Text("Cancel") } }
                    )
                }
                if (attached?.hasRemote == true) ConnectDeviceRow("Remote · " + attached.name, Icons.Default.SettingsRemote) {
                    picker = false
                    remote = true
                }
                devices.forEach { device ->
                    val saved = paired.singleOrNull { it.service == device.service.serviceName }
                    ConnectDeviceRow(device.label, Icons.Default.Tv, saved?.let { { forget = it } }) {
                        if (saved != null) native.reconnect(saved, device) else native.attach(device)
                    }
                }
                savedTvRows(paired, devices.map { it.service.serviceName }).forEach { tv ->
                    ConnectDeviceRow(tv.name + " · Saved", Icons.Default.Tv, { forget = tv }) { native.reconnect(tv) }
                }
                if ((devices.isEmpty() && paired.isEmpty()) || status != null) {
                    var showAddressHint by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { kotlinx.coroutines.delay(15_000); showAddressHint = true }
                    val hint = if (showAddressHint) "Still looking. In ReSeq Connect on the TV, check for a TV address. You can enter it here."
                        else "Looking for ReSeq TVs…"
                    Label(status ?: hint, Modifier.padding(horizontal = 20.dp), small = true)
                }
                ConnectDeviceRow("Enter TV address", Icons.Default.Add) { manual = !manual }
                if (manual) {
                    OutlinedTextField(address, { address = it.take(90); invalid = false },
                        label = { Text("Address shown on the TV") }, singleLine = true)
                    if (invalid) Label("Enter the address and port shown on a TV on this network.")
                    Action("Connect to address") {
                        invalid = !native.attachAddress(address.trim())
                    }
                }
                if (attached != null || paired.isNotEmpty()) Action("Forget all paired TVs") { forgetAll = true }
            }
            ConnectDeviceRow(state.device?.let { "Chromecast · $it" } ?: "Cast with Chromecast", Icons.Default.Cast) {
                picker = false
                native?.disconnect()
                showChromecastRoutes(activity, casting)
            }
        }
    }
}

private fun showChromecastRoutes(activity: FragmentActivity, casting: MobileCasting, onDismiss: () -> Unit = {}) {
    val fragments = activity.supportFragmentManager
    val tag = "reseq-cast-dialog"
    casting.initialize().addOnCompleteListener(activity) { task ->
        if (fragments.isStateSaved || fragments.findFragmentByTag(tag) != null) {
            onDismiss()
            return@addOnCompleteListener
        }
        val selector = if (task.isSuccessful) task.result.mergedSelector else null
        if (selector == null) {
            Toast.makeText(activity, "Couldn’t start Google Cast. Check Google Play services and try again.", Toast.LENGTH_LONG).show()
            onDismiss()
            return@addOnCompleteListener
        }
        val selected = MediaRouter.getInstance(activity).selectedRoute
        val dialog = if (!selected.isDefaultOrBluetooth && selected.matchesSelector(selector))
            MediaRouteControllerDialogFragment()
        else MediaRouteChooserDialogFragment().apply { routeSelector = selector }
        dialog.showNow(fragments, tag)
        if (dialog is MediaRouteChooserDialogFragment) {
            dialog.lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) { onDismiss() }
            })
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun MobileIsolatedCastButton(http: okhttp3.OkHttpClient, url: String, headers: Map<String, String>,
    player: androidx.media3.common.Player, casting: MobileCasting) {
    val activity = LocalActivity.current as? FragmentActivity ?: return
    val native = LocalDestinationRouting.current?.controller
    val state by casting.state.collectAsStateWithLifecycle()
    var requested by remember(url) { mutableStateOf(false) }
    var sending by remember(url) { mutableStateOf(false) }
    var mounted by remember(player) { mutableStateOf(true) }
    DisposableEffect(player) { onDispose { mounted = false } }
    val active = state.item?.isolated == true && casting.isIsolatedPlaying(url)
    fun load() {
        requested = false
        sending = true
        casting.load(CastSource(url, "ReSeq playback", headers,
            mime = player.currentMediaItem?.localConfiguration?.mimeType, isolatedHttp = http),
            position = player.currentPosition) { if (mounted) player.pause() }
    }
    LaunchedEffect(requested, state.device) { if (requested && state.device != null) load() }
    LaunchedEffect(sending, state.error, active) {
        if (sending && (state.error != null || active)) {
            state.error?.let { Toast.makeText(activity, it, Toast.LENGTH_LONG).show() }
            sending = false
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (active) PlayerIcon(if (state.playing) "Pause" else "Play",
            if (state.playing) Icons.Default.Pause else Icons.Default.PlayArrow, onClick = casting::toggle)
        PlayerIcon("Chromecast", if (active) Icons.Default.CastConnected else Icons.Default.Cast) {
            if (!sending && !requested) when {
                active -> showChromecastRoutes(activity, casting)
                state.device != null -> load()
                else -> {
                    native?.disconnect()
                    requested = true
                    showChromecastRoutes(activity, casting) {
                        // A route selection dismisses the dialog before Cast reports the session.
                        if (MediaRouter.getInstance(activity).selectedRoute.isDefaultOrBluetooth) requested = false
                    }
                }
            }
        }
    }
}

@Composable internal fun MobileCastBar(casting: MobileCasting, state: CastControls, sources: (MobileVideo) -> Unit, channels: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var section by rememberSaveable { mutableStateOf<String?>(null) }
    val device = state.device ?: return
    var lastOpened by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.item?.token) {
        val token = state.item?.token ?: return@LaunchedEffect
        if (token != lastOpened) {
            lastOpened = token
            section = null
            expanded = true
        }
    }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).clickable { expanded = true }
        .padding(horizontal = 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.CastConnected, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Label(state.preparation ?: state.item?.title ?: if (state.loading) "Connecting media…" else "Connected to Chromecast", strong = true, lines = 1)
            Label(device, small = true, lines = 1)
        }
        if (state.item != null) CastPlayPause(state, casting)
        IconButton(onClick = { expanded = true }) { Icon(Icons.Default.ExpandLess, "Cast controls") }
    }
    if (expanded) TouchSheet({ expanded = false; section = null }) {
        val display = if (state.item != null || state.loading) Modifier.keepScreenOn() else Modifier
        Column(Modifier.fillMaxWidth().then(display).verticalScroll(rememberScrollState()).padding(12.dp)) {
            BrowseHeading(state.item?.title ?: device) { expanded = false; section = null }
            Label(device, small = true)
            state.preparation?.let { Label(it) }
            val item = state.item
            if (item != null) {
                if (!item.live && state.duration > 0) {
                    var draft by remember(item.token) { mutableStateOf<Float?>(null) }
                    val position = draft?.let { (it * state.duration).toLong() } ?: state.position
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label(playerTime(position), small = true)
                        Slider(draft ?: (position.toFloat()/state.duration).coerceIn(0f, 1f), { draft = it }, Modifier.weight(1f),
                            onValueChangeFinished = { casting.seek(position); draft = null })
                        Label(playerTime(state.duration), small = true)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    if (!item.live && state.duration > 0) SeekThirty(false) { casting.seek((state.position - 30_000).coerceAtLeast(0)) }
                    CastPlayPause(state, casting)
                    if (!item.live && state.duration > 0) SeekThirty(true) { casting.seek((state.position + 30_000).coerceAtMost(state.duration)) }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.SpaceEvenly) {
                    item.video?.takeUnless { it.type == "cloud" }?.let { video -> PlayerIcon("Change source", Icons.Default.PlaylistPlay) {
                        expanded = false; section = null; sources(video)
                    } }
                    if (item.iptv && item.video == null) PlayerIcon("Channels", Icons.Default.LiveTv) {
                        expanded = false; section = null; channels()
                    }
                    PlayerIcon("Audio", Icons.Default.Audiotrack) { section = "Audio" }
                    PlayerIcon("Subtitles", Icons.Default.Subtitles) { section = "Subtitles" }
                    if (!item.live) PlayerIcon("Speed", Icons.Default.Speed) { section = "Speed" }
                }
                section?.let { label ->
                    SectionTitle(label)
                    if (label == "Speed") Row(Modifier.horizontalScroll(rememberScrollState())) {
                        listOf(.5, .75, 1.0, 1.25, 1.5, 2.0).forEach { rate -> Action("${rate}×", selected = rate == state.speed) { casting.speed(rate) } }
                    } else {
                        val type = if (label == "Audio") MediaTrack.TYPE_AUDIO else MediaTrack.TYPE_TEXT
                        val tracks = state.tracks.filter { it.type == type }
                        if (tracks.isEmpty()) Label(if (type == MediaTrack.TYPE_AUDIO) "The receiver offers the default audio track." else "No subtitle tracks available.")
                        if (type == MediaTrack.TYPE_TEXT && tracks.isNotEmpty()) Action("Off", selected = tracks.none { it.id in state.selected }) { casting.track(type, null) }
                        tracks.forEach { track -> Action(track.name ?: track.language ?: "Track ${track.id}", selected = track.id in state.selected) {
                            casting.track(type, track.id)
                        } }
                    }
                }
            }
            Action("Disconnect controller") { expanded = false; section = null; casting.detachController() }
            MediaIconAction("Stop casting", Icons.Default.CastConnected, Modifier.fillMaxWidth(), showLabel = true) {
                expanded = false; section = null; casting.disconnect()
            }
        }
    }
}

@Composable private fun CastPlayPause(state: CastControls, casting: MobileCasting) {
    PlayerIcon(if (state.playing) "Pause" else "Play", if (state.playing) Icons.Default.Pause else Icons.Default.PlayArrow, onClick = casting::toggle)
}

@Composable private fun ConnectDeviceRow(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    onForget: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Label(name, lines = 2)
        }
        if (onForget != null) IconButton(onClick = onForget) {
            Icon(Icons.Outlined.Delete, "Forget $name", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
