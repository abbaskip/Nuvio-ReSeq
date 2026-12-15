package com.nuvio.tv.ui.components

import android.os.Handler
import android.os.Looper
import androidx.compose.material3.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.*
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.nuvio.tv.core.playbackqueue.*
import com.nuvio.tv.livetv.ui.LiveTvFullscreen
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import com.nuvio.tv.ui.navigation.Screen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ConnectViewModel @Inject constructor(val profiles: com.nuvio.tv.core.profile.ProfileManager, val receiver: ConnectReceiverOwner, val controller: ConnectController,
    val player: com.nuvio.tv.ui.screens.player.QueuePlayerTransport) : ViewModel()

@Composable
internal fun ConnectReceiverLifecycle(nav: NavHostController, vm: ConnectViewModel = hiltViewModel()) {
    val receiver = vm.receiver
    val profile by vm.profiles.activeProfileId.collectAsStateWithLifecycle()
    val identity by receiver.enrollment.devices.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(identity) {
        if (identity != null) com.nuvio.tv.launcher.TvReceiverService.sync(context,identity)
    }
    DisposableEffect(profile, receiver) {
        receiver.enrollment.enter(profile)
        onDispose { receiver.enrollment.leave(profile) }
    }
    ConnectPairDialog(receiver.enrollment, "phone")
    val live: LiveTvViewModel = hiltViewModel()
    val channelIndex = remember(live, profile) { ConnectChannelIndex() }
    val activity = androidx.activity.compose.LocalActivity.current as? androidx.activity.ComponentActivity
    val ambient = com.nuvio.tv.ui.screens.ambient.LocalAmbientIdleController.current
    LaunchedEffect(channelIndex) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            live.displayChannels.collect { channelIndex.prepare(it) }
        }
    }
    LifecycleResumeEffect(receiver, live, channelIndex, activity) {
        val handler = Handler(Looper.getMainLooper())
        val navigation = activity?.let { host ->
            TvNavigation(host, { receiver.enrollment.current()?.profile == profile.toString() && receiver.enrollment.approvalRequest.value == null }) {
                ambient?.dismiss()
                if (nav.currentDestination?.route != Screen.Home.route && !nav.popBackStack(Screen.Home.route, false)) {
                    nav.navigate(Screen.Home.route) { launchSingleTop = true }
                }
            }
        }
        receiver.navigation = navigation
        receiver.tuneChannel = { key ->
            val channel = channelIndex.find(live.displayChannels.value, key)
            val owner = receiver.enrollment.current()
            if (channel != null && owner != null) handler.post {
                if (owner.sameScope(receiver.enrollment.current())) {
                    live.preview(channel)
                    LiveTvFullscreen.request()
                    if (nav.currentDestination?.route != Screen.LiveTv.route) {
                        nav.navigate(Screen.LiveTv.route) { launchSingleTop = true }
                    }
                }
            }
            channel != null && owner != null
        }
        receiver.foreground(true)
        onPauseOrDispose { receiver.navigation = null; navigation?.close(); receiver.tuneChannel = null; receiver.foreground(false) }
    }
}

@Composable
internal fun LiveConnectControls(key: String?, name: String?, program: String?, description: String?, playing: Boolean, stop: () -> Unit, toggle: () -> Unit,
    vm: ConnectViewModel = hiltViewModel()) {
    if (key == null) return
    val instance = remember(key) { java.util.UUID.randomUUID().toString() }
    val stopNow by rememberUpdatedState(stop)
    val toggleNow by rememberUpdatedState(toggle)
    DisposableEffect(instance) { onDispose { vm.player.leaveLive(instance) } }
    LaunchedEffect(instance, name, program, description, playing) { vm.player.live(instance, name.orEmpty(),
        RemoteRow(instance, (program ?: name).orEmpty().take(300), null, null, listOfNotNull(name, description).joinToString(" · ").take(600), connectChannelKey(key)), playing, { stopNow() }, { toggleNow() }) }
}

@Composable
internal fun ConnectPairDialog(enrollment: ConnectEnrollment, device: String) {
    val request by enrollment.approvalRequest.collectAsStateWithLifecycle()
    val prompt = request ?: return
    AlertDialog(onDismissRequest = { enrollment.decide(prompt, false) },
        title = { Text("Pair with this $device?") },
        text = { androidx.compose.foundation.layout.Column {
            Text("Allow this phone to navigate ReSeq and control playback and the queue on this TV profile?")
        } },
        confirmButton = { TextButton(onClick = { enrollment.decide(prompt, true) }) { Text("Allow phone") } },
        dismissButton = { TextButton(onClick = { enrollment.decide(prompt, false) }) { Text("Cancel") } })
}

@Composable
internal fun TvConnectButton(vm: ConnectViewModel = hiltViewModel()) {
    var open by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val receiver = vm.receiver
    val message by receiver.message.collectAsStateWithLifecycle()
    val address by receiver.address.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    Button(onClick = { open = true }) { Text("Connect") }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("ReSeq Connect") },
        text = { androidx.compose.foundation.layout.Column {
            Text(message)
            com.nuvio.tv.launcher.ConnectOptions(vm)
            address?.let { Text("TV address"); Text(it) }
        } },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        dismissButton = { TextButton(onClick = { scope.launch { receiver.enrollment.forget(); com.nuvio.tv.launcher.TvReceiverService.sync(context,null) }; open = false }) { Text("Forget paired devices") } })
}
