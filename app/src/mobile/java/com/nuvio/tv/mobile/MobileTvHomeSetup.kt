package com.nuvio.tv.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.core.playbackqueue.AttachedTv
import com.nuvio.tv.launcher.LocalNavigationAdb
import com.nuvio.tv.launcher.LocalNavigationAdb.RemoteResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

@Composable
internal fun MobileTvHomeSetup(close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = LocalDestinationRouting.current?.controller
    val attached = controller?.attached?.collectAsStateWithLifecycle()?.value
    val connectedTv = attached?.takeIf { LocalNavigationAdb.isLocalAddress(it.hostAddress) }
    var address by rememberSaveable { mutableStateOf("") }
    var manualIp by rememberSaveable { mutableStateOf(false) }
    var optionsOpen by rememberSaveable { mutableStateOf(false) }
    var usePairing by rememberSaveable { mutableStateOf(false) }
    var setHome by rememberSaveable { mutableStateOf(false) }
    var connectPort by rememberSaveable { mutableStateOf(LocalNavigationAdb.NETWORK_PORT.toString()) }
    var pairingPort by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var runningTv by remember { mutableStateOf<AttachedTv?>(null) }
    var done by rememberSaveable { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }

    val selectedTv = if (running) runningTv else connectedTv.takeUnless { manualIp }
    val host = selectedTv?.hostAddress ?: address.trim()
    val port = connectPort.toIntOrNull()?.takeIf { it in 1..65535 }
    val pairPort = pairingPort.toIntOrNull()?.takeIf { it in 1..65535 }
    val ready = LocalNavigationAdb.isLocalAddress(host) && port != null &&
        (!usePairing || LocalNavigationAdb.validPairing(port, pairingPort, code))

    AlertDialog(
        onDismissRequest = close,
        title = { Text("Set up ReSeq on TV") },
        text = {
            Column(Modifier.imePadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!done) {
                    Text("On the TV, enable Wireless debugging or Network debugging in Developer options. On Fire TV, use My Fire TV → Developer Options → ADB Debugging.")
                    Text("Keep both devices on the same network. If prompted on the TV, select Always allow from this computer to remember this phone.")
                    if (selectedTv != null) {
                        Label("Connected TV · " + selectedTv.name, strong = true)
                        TextButton(enabled = !running, onClick = { manualIp = true; message = null }) {
                            Text("Enter IP address instead")
                        }
                    } else {
                        if (connectedTv != null) {
                            TextButton(enabled = !running, onClick = { manualIp = false; message = null }) {
                                Text("Use connected TV · " + connectedTv.name)
                            }
                        } else {
                            Text("Choose a TV in ReSeq Connect or enter its IPv4 address. On Fire TV, find it under My Fire TV → About → Network.")
                        }
                        OutlinedTextField(
                            address, { address = it; manualIp = true; message = null }, Modifier.fillMaxWidth(), enabled = !running,
                            singleLine = true, label = { Text("TV IP address") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                        )
                    }
                    TextButton(enabled = !running, onClick = { optionsOpen = !optionsOpen }) {
                        Text(if (optionsOpen) "Hide more options" else "More options")
                    }
                    if (optionsOpen) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Use Wireless debugging", Modifier.weight(1f).padding(end = 8.dp))
                            Switch(checked = usePairing, enabled = !running, onCheckedChange = {
                                usePairing = it
                                connectPort = if (it) "" else LocalNavigationAdb.NETWORK_PORT.toString()
                                pairingPort = ""
                                code = ""
                                message = null
                            })
                        }
                        if (usePairing) {
                            Text("Enter the Wireless debugging connection port. If already paired, leave both pairing fields blank. Otherwise choose Pair device with pairing code.")
                        }
                        TvDebugNumber("Connection port", connectPort, 5, !running) { connectPort = it; message = null }
                        if (usePairing) {
                            TvDebugNumber("Pairing port", pairingPort, 5, !running) { pairingPort = it; message = null }
                            OutlinedTextField(
                                code, { code = it.filter { digit -> digit in '0'..'9' }.take(6); message = null },
                                Modifier.fillMaxWidth(), enabled = !running, singleLine = true, label = { Text("Pairing code") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                visualTransformation = PasswordVisualTransformation()
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Also set up ReSeq as TV Home", Modifier.weight(1f).padding(end = 8.dp))
                            Switch(checked = setHome, enabled = !running, onCheckedChange = { setHome = it; message = null })
                        }
                    }
                    Text("ReSeq will allow restricted settings where required and enable TV navigation. If it’s enabled but disconnected, ReSeq will restart it once and check again.")
                    Text(if (setHome) "Setup also enables notification access for ReSeq Now Playing so the launcher can show TV notifications."
                         else "If ReSeq is already set up as TV Home, setup also enables notification access for the launcher bell.")
                }
                message?.let { Text(it) }
            }
        },
        confirmButton = {
            TextButton(enabled = !running && (done || ready), onClick = {
                if (done) {
                    close()
                    return@TextButton
                }
                if (running || port == null) return@TextButton
                if (selectedTv != null) {
                    val current = controller?.attached?.value
                    if (current == null || current.session != selectedTv.session || current.hostAddress != host) {
                        message = "The TV connection changed. Check the selected TV and try again."
                        return@TextButton
                    }
                }
                runningTv = selectedTv
                running = true
                val targetPairPort = pairPort.takeIf { usePairing }
                val targetCode = code.takeIf { targetPairPort != null }
                val targetSetHome = setHome
                fun showStatus(text: String) {
                    message = selectedTv?.let { it.name + " · " + text } ?: text
                }
                showStatus(if (usePairing) "Connecting to the TV…" else "Checking TV navigation… Approve debugging on the TV if prompted.")
                scope.launch {
                    try {
                        val setup = runInterruptible(Dispatchers.IO) {
                            LocalNavigationAdb.setUpFromPhone(context, host, port, targetPairPort, targetCode, targetSetHome)
                        }
                        val result = setup.result
                        done = result == RemoteResult.NavigationEnabled || result == RemoteResult.DefaultHome ||
                            result == RemoteResult.HomeRedirect
                        val status = when (result) {
                            RemoteResult.NavigationEnabled -> "ReSeq TV navigation is connected. You can turn off debugging on the TV."
                            RemoteResult.DefaultHome -> "The TV reports ReSeq as its default Home. Press Home on the TV to verify, then turn off debugging."
                            RemoteResult.HomeRedirect -> "ReSeq TV navigation is connected and Home override is enabled. Press Home on the TV to verify, then turn off debugging."
                            RemoteResult.NotConnected -> "Couldn’t confirm a live connection. On the TV, open Accessibility, turn ReSeq TV navigation off and back on, then retry setup."
                            RemoteResult.PermissionAllowed -> "Restricted settings are allowed. Open Accessibility on the TV and turn on ReSeq TV navigation."
                            RemoteResult.TvUpdateRequired -> "Update ReSeq on the TV for phone-based Home setup, or turn off Also set up ReSeq as TV Home to enable navigation only."
                            RemoteResult.OwnerProfileRequired -> "Switch ReSeq on the TV to the owner profile, then try again."
                            RemoteResult.ReSeqMissing -> "Install ReSeq TV on this device, then try again."
                            RemoteResult.NotTv -> "This address did not identify an Android TV or Fire TV. Check the TV’s IP address."
                            RemoteResult.Denied -> "The TV did not confirm setup. Check ReSeq → Settings → Launcher on the TV before retrying."
                        }
                        showStatus(if (setup.manualNotifications)
                            "$status On the TV, open the bell and allow notification access for ReSeq Now Playing."
                            else status)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: LocalNavigationAdb.ManagedTvException) {
                        showStatus("This TV is managed. Ask its administrator to enable ReSeq TV navigation.")
                    } catch (_: LocalNavigationAdb.TvPolicyUnknownException) {
                        showStatus("ReSeq could not confirm whether this TV is managed.")
                    } catch (_: Exception) {
                        showStatus(if (targetPairPort != null) "Could not connect. Check both ports and try a fresh pairing code."
                                   else "Could not connect. Check the TV IP and port, enable debugging, and approve the prompt on the TV.")
                    } finally {
                        code = ""
                        if (usePairing && !done) optionsOpen = true
                        running = false
                        runningTv = null
                    }
                }
            }) { Text(if (done) "Done" else if (setHome) "Enable navigation and Home" else "Enable ReSeq navigation") }
        },
        dismissButton = {
            if (!done) TextButton(close) { Text(if (running) "Cancel" else "Close") }
        }
    )
}

@Composable
private fun TvDebugNumber(label: String, value: String, maxLength: Int, enabled: Boolean, update: (String) -> Unit) {
    OutlinedTextField(
        value, { input -> update(input.filter { it in '0'..'9' }.take(maxLength)) },
        Modifier.fillMaxWidth(), enabled = enabled, singleLine = true, label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}
