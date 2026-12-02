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
class ConnectViewModel @Inject constructor(val receiver: ConnectReceiverOwner, val controller: ConnectController,
    val player: com.nuvio.tv.ui.screens.player.QueuePlayerTransport) : ViewModel()

@Composable
internal fun ConnectReceiverLifecycle(nav: NavHostController, vm: ConnectViewModel = hiltViewModel()) {
    val receiver = vm.receiver
    if (!receiver.enrollment.available()) return
    val live: LiveTvViewModel = hiltViewModel()
    LifecycleResumeEffect(receiver, live) {
        val handler = Handler(Looper.getMainLooper())
        receiver.tuneChannel = { key ->
            val channel = live.displayChannels.value.singleOrNull { connectChannelKey(it.key) == key }
            if (channel != null) handler.post {
                if (receiver.enrollment.current() != null) {
                    live.preview(channel)
                    LiveTvFullscreen.request()
                    nav.navigate(Screen.LiveTv.route) { launchSingleTop = true }
                }
            }
            channel != null
        }
        receiver.foreground(true)
        onPauseOrDispose { receiver.tuneChannel = null; receiver.foreground(false) }
    }
}

@Composable
internal fun LiveConnectControls(key: String?, name: String?, playing: Boolean, stop: () -> Unit, toggle: () -> Unit,
    vm: ConnectViewModel = hiltViewModel()) {
    if (key == null) return
    val instance = remember(key) { java.util.UUID.randomUUID().toString() }
    val stopNow by rememberUpdatedState(stop)
    val toggleNow by rememberUpdatedState(toggle)
    DisposableEffect(instance) { onDispose { vm.player.leaveLive(instance) } }
    LaunchedEffect(instance, name, playing) { vm.player.live(instance, name.orEmpty(), playing, { stopNow() }, { toggleNow() }) }
}

@Composable
internal fun TvConnectButton(vm: ConnectViewModel = hiltViewModel()) {
    var open by remember { mutableStateOf(false) }
    val receiver = vm.receiver
    val enrollment = receiver.enrollment
    val pending by enrollment.approvalRequest.collectAsStateWithLifecycle()
    val message by receiver.message.collectAsStateWithLifecycle()
    val address by receiver.address.collectAsStateWithLifecycle()
    var showAddress by remember(open) { mutableStateOf(false) }
    LaunchedEffect(showAddress) { if (showAddress) { kotlinx.coroutines.delay(120_000); showAddress = false } }
    val scope = rememberCoroutineScope()
    Button(onClick = { open = true }) { Text(if (pending == null) "Connect" else "Connect · approval requested") }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("ReSeq Connect") },
        text = { androidx.compose.foundation.layout.Column {
            if (pending == null && address != null) {
                TextButton(onClick = { showAddress = !showAddress }) { Text(if (showAddress) "Hide TV address" else "Show TV address") }
                if (showAddress) address?.let { value ->
                    Text(value)
                    val qr = remember(value) { com.nuvio.tv.core.qr.QrCodeGenerator.generate(value, 180, margin = 2) }
                    androidx.compose.foundation.Image(qr.asImageBitmap(), "TV address")
                }
            }
            Text(pending?.let { "Approve the phone with key " + it.chunked(8).joinToString(" ") + " for this profile?" } ?: message) } },
        confirmButton = {
            if (pending != null) TextButton(onClick = { pending?.let { key -> scope.launch { enrollment.approve(key) } } }) { Text("Approve phone") }
            else if (enrollment.available()) TextButton(onClick = receiver::enable) { Text("Enable on this TV") }
        },
        dismissButton = {
            if (pending != null) TextButton(onClick = enrollment::deny) { Text("Deny") }
            else {
                if (enrollment.available()) TextButton(onClick = { receiver.disable(); scope.launch { enrollment.forget() } }) { Text("Forget devices") }
                TextButton(onClick = { open = false }) { Text("Close") }
            }
        })
}
