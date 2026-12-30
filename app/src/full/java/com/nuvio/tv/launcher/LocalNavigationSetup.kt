package com.nuvio.tv.launcher

import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

@Composable
internal fun LocalNavigationSetup(repair: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fireTv = context.packageManager.hasSystemFeature("amazon.hardware.fire_tv")
    val connected by TvKeys.connected.collectAsStateWithLifecycle()
    var wireless by rememberSaveable { mutableStateOf(false) }
    var connectPort by rememberSaveable { mutableStateOf("") }
    var pairingPort by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var approvedPort by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<LocalNavigationAdb.Result?>(null) }
    var running by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var suggestPhone by remember { mutableStateOf(false) }

    val needsNotifications = rememberNotificationPillVisible() && !rememberNotificationAccess()
    val finished = result == LocalNavigationAdb.Result.Enabled ||
        result == LocalNavigationAdb.Result.ManualNotifications || (connected && !needsNotifications && !running)
    val port = if (wireless) connectPort.toIntOrNull()?.takeIf { it in 1..65535 } else LocalNavigationAdb.NETWORK_PORT
    val pairPort = pairingPort.toIntOrNull()?.takeIf { it in 1..65535 }
    val canApprove = port != null && (!wireless || LocalNavigationAdb.validPairing(port, pairingPort, code))

    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (repair) "Restore ReSeq Home" else "Set up ReSeq TV navigation") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    finished -> {
                        if (needsNotifications) {
                            Text("Allow notification access for ReSeq Now Playing to show notifications in the launcher.")
                            TextButton({ context.tvSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }) {
                                Text("Open notification access")
                            }
                        }
                        Text(if (connected) "ReSeq TV navigation is connected. You can turn off debugging."
                             else "Android enabled ReSeq TV navigation. Check Accessibility if the service does not connect.")
                        TextButton({ context.tvSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }) {
                            Text("Open Developer options")
                        }
                        if (!connected) {
                            TextButton({ context.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }) {
                                Text("Open Accessibility")
                            }
                        }
                    }
                    result == LocalNavigationAdb.Result.NotConnected ->
                        Text("Couldn’t confirm a live connection. In Accessibility, turn ReSeq TV navigation off and back on, then retry setup.")
                    result == LocalNavigationAdb.Result.PermissionAllowed ->
                        Text("Restricted settings are allowed. Open Accessibility and turn on ReSeq TV navigation.")
                    approvedPort != null ->
                        Text("ADB is approved. Step 2 allows restricted settings where required and checks ReSeq TV navigation. If enabled but disconnected, it restarts the service once.")
                    else -> {
                        Text(if (fireTv) "If Developer Options is hidden, open My Fire TV → About and press OK on the device name seven times."
                             else "If Developer options is hidden, open About and press OK on Android TV OS build seven times.")
                        Row {
                            TextButton({ context.tvSettings(Settings.ACTION_DEVICE_INFO_SETTINGS) }, enabled = !running) {
                                Text("Open About")
                            }
                            TextButton({ context.tvSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }, enabled = !running) {
                                Text("Open Developer options")
                            }
                        }
                        if (wireless) {
                            Text("Enter the Wireless debugging connection port. If already paired, leave both pairing fields blank. Otherwise choose Pair device with pairing code.")
                            AdbNumber("Connection port", connectPort, 5, !running) { connectPort = it }
                            AdbNumber("Pairing port", pairingPort, 5, !running) { pairingPort = it }
                            AdbNumber("Pairing code", code, 6, !running, secret = true) { code = it }
                        } else {
                            Text("Turn on Network debugging or ADB debugging. If prompted, choose Always allow from this computer to remember this installation.")
                        }
                        if (Build.VERSION.SDK_INT >= 30) {
                            TextButton({ wireless = !wireless; code = ""; message = null }, enabled = !running) {
                                Text(if (wireless) "Use Network or ADB debugging" else "My TV uses a pairing code")
                            }
                        }
                    }
                }
                if (needsNotifications && !finished) {
                    Text("Step 2 also enables notification access for ReSeq Now Playing so the launcher can show TV notifications.")
                }
                message?.let { Text(it) }
                if (!running && !finished && (suggestPhone || fireTv)) {
                    Text(if (fireTv) "Fire TV may block ADB from this device. On your Android phone, open ReSeq Mobile → Settings → Set up TV Home."
                         else "You can also finish from your Android phone in ReSeq Mobile → Settings → Set up TV Home.")
                }
            }
        },
        confirmButton = {
            val confirmedPort = approvedPort
            TextButton({
                if (running) return@TextButton
                when {
                    finished -> close()
                    result == LocalNavigationAdb.Result.PermissionAllowed || result == LocalNavigationAdb.Result.NotConnected -> context.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    else -> {
                        running = true
                        message = if (confirmedPort == null) "Waiting for the TV to approve debugging…" else "Checking ReSeq TV navigation…"
                        val targetPairPort = pairPort.takeIf { wireless }
                        val targetCode = code.takeIf { targetPairPort != null }
                        scope.launch {
                            try {
                                if (confirmedPort == null && port != null) {
                                    runInterruptible(Dispatchers.IO) {
                                        LocalNavigationAdb.approveLocal(context, port, targetPairPort, targetCode)
                                    }
                                    approvedPort = port
                                    suggestPhone = false
                                } else if (confirmedPort != null) {
                                    result = runInterruptible(Dispatchers.IO) {
                                        LocalNavigationAdb.enable(context, confirmedPort)
                                    }
                                    suggestPhone = result == LocalNavigationAdb.Result.PermissionAllowed
                                }
                                message = null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: LocalNavigationAdb.ManagedTvException) {
                                message = "This TV is managed. Ask its administrator to enable ReSeq TV navigation."
                            } catch (_: LocalNavigationAdb.TvPolicyUnknownException) {
                                message = "ReSeq could not confirm whether this TV is managed."
                            } catch (_: Exception) {
                                if (confirmedPort != null) approvedPort = null
                                suggestPhone = true
                                message = when {
                                    confirmedPort != null -> "ReSeq could not enable navigation. Check debugging and start again from Step 1."
                                    wireless -> "Could not pair locally. Check both ports and try a fresh pairing code."
                                    else -> "Could not connect locally. Check that debugging is on and approve the prompt if it appears."
                                }
                            } finally {
                                code = ""
                                running = false
                            }
                        }
                    }
                }
            }, enabled = !running && (finished || result != null || confirmedPort != null || canApprove)) {
                Text(when {
                    finished -> "Done"
                    result == LocalNavigationAdb.Result.PermissionAllowed || result == LocalNavigationAdb.Result.NotConnected -> "Open Accessibility"
                    confirmedPort != null -> "Step 2 · Enable ReSeq navigation"
                    else -> "Step 1 · Approve ADB"
                })
            }
        },
        dismissButton = {
            if (!finished) {
                Row {
                    TextButton(close) { Text(if (running) "Cancel" else "Close") }
                    if (!running && result == null && approvedPort == null) {
                        TextButton({ context.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }) { Text("Open Accessibility") }
                    }
                }
            }
        }
    )
}

@Composable
private fun AdbNumber(label: String, value: String, limit: Int, enabled: Boolean, secret: Boolean = false,
                      change: (String) -> Unit) {
    OutlinedTextField(value, { change(it.filter { digit -> digit in '0'..'9' }.take(limit)) },
        label = { Text(label) }, singleLine = true, enabled = enabled,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.NumberPassword else KeyboardType.Number))
}
