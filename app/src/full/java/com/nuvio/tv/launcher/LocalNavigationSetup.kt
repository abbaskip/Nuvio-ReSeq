package com.nuvio.tv.launcher

import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

@Composable
internal fun LocalNavigationSetup(close: (allowed: Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var wireless by rememberSaveable { mutableStateOf(false) }
    var connectPort by rememberSaveable { mutableStateOf("") }
    var pairingPort by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<LocalNavigationAdb.Result?>(null) }
    val connected by TvKeys.connected.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }

    val port = if (wireless) connectPort.toIntOrNull() else LocalNavigationAdb.NETWORK_PORT
    val pairPort = if (wireless) pairingPort.toIntOrNull() else null
    val valid = port != null && port in 1..65535 && (!wireless ||
        pairPort != null && pairPort in 1..65535 && pairPort != port && code.length == 6)

    AlertDialog(
        onDismissRequest = { close(false) },
        title = { Text("Enable ReSeq navigation from this TV") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (result != null) {
                    Text(when {
                        connected -> "ReSeq TV navigation is connected. You can turn debugging off now."
                        result == LocalNavigationAdb.Result.Enabled -> "Android enabled ReSeq TV navigation. You can turn debugging off now. If it doesn’t connect, open Accessibility to check the service."
                        else -> "Android allowed restricted settings for ReSeq. Open Accessibility and turn on ReSeq TV navigation, then turn debugging off."
                    })
                } else {
                    Text("Open Settings → System → About. Press OK on Android TV OS build seven times to enable Developer options.")
                    if (wireless) {
                        Text("In Developer options, enable Wireless debugging. Note the port next to the IP address. Choose Pair device with pairing code and note the separate pairing port and six-digit code, then return here.")
                        Text("Some TVs close pairing when you leave Settings. If the code stops working, try Network debugging. If your TV has neither option, use the computer setup from the ReSeq TV guide.")
                    } else {
                        Text("In Developer options, turn on Network debugging. Some TVs call it ADB debugging or USB debugging. Return here, select Enable ReSeq navigation, and approve Android’s debugging prompt. Leave “Always allow” unchecked.")
                    }
                    TextButton({ context.tvSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }, enabled = !running) {
                        Text("Open Developer options")
                    }
                    TextButton({ context.tvSettings(Settings.ACTION_DEVICE_INFO_SETTINGS) }, enabled = !running) {
                        Text("Open About")
                    }
                    TextButton({ wireless = !wireless; message = null }, enabled = !running) {
                        Text(if (wireless) "Use network debugging" else "Use Wireless debugging with a pairing code")
                    }
                    if (wireless) {
                        AdbNumber(connectPort, { connectPort = it }, "Wireless debugging port", 5, !running)
                        AdbNumber(pairingPort, { pairingPort = it }, "Pairing port", 5, !running)
                        AdbNumber(code, { code = it }, "Pairing code", 6, !running)
                    }
                    message?.let { Text(it) }
                }
            }
        },
        confirmButton = {
            TextButton({
                if (result != null) close(!connected)
                else if (port != null) {
                    running = true
                    message = "Waiting for Android to approve debugging…"
                    val pairingCode = code.takeIf { wireless }
                    scope.launch {
                        try {
                            result = runInterruptible(Dispatchers.IO) {
                                LocalNavigationAdb.enable(context.packageName, port, pairPort, pairingCode)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: LocalNavigationAdb.ManagedTvException) {
                            message = "This TV is managed. Ask your administrator to allow ReSeq navigation."
                        } catch (_: Exception) {
                            message = if (wireless) "Pairing or connection failed. Check both ports and try a fresh pairing code."
                            else "Could not connect. Check that network debugging is on and approve the prompt. If this TV only offers Wireless debugging, use a pairing code."
                        } finally {
                            code = ""
                            running = false
                        }
                    }
                }
            }, enabled = !running && (result != null || valid)) {
                Text(when {
                    connected -> "Done"
                    result != null -> "Open Accessibility"
                    else -> "Enable ReSeq navigation"
                })
            }
        },
        dismissButton = { TextButton({ close(false) }) { Text(if (running) "Cancel" else "Back") } }
    )
}

@Composable
private fun AdbNumber(value: String, change: (String) -> Unit, label: String, limit: Int, enabled: Boolean) {
    OutlinedTextField(value, { change(it.filter { digit -> digit in '0'..'9' }.take(limit)) },
        label = { Text(label) }, singleLine = true, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}
