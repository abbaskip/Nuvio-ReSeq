package com.nuvio.tv.launcher

import android.app.*
import android.content.*
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.core.playbackqueue.*
import com.nuvio.tv.ui.components.ConnectViewModel
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.*

private fun ConnectIdentity.grant(peer: String) = "remote." + ConnectPairing.digest(issuer, subject, profile, localKey, peer)
private fun Context.authorized(owner: ConnectIdentity?, key: String) =
    owner != null && owner.permits(key) && flag(owner.grant(key))

@AndroidEntryPoint
class TvReceiverService : Service() {
    @Inject lateinit var receiver: ConnectReceiverOwner
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    companion object {
        internal fun sync(c: Context, owner: ConnectIdentity?) {
            val intent = Intent(c, TvReceiverService::class.java)
            if (owner != null && owner.approvedKeys.any { c.authorized(owner,it) }) {
                c.tvPrefs.edit().putString("receiverOwner",ConnectPairing.digest(owner.issuer,owner.subject,owner.profile)).apply()
                runCatching { ContextCompat.startForegroundService(c, intent) }.onFailure {
                    Toast.makeText(c, "Android could not start background Connect", Toast.LENGTH_LONG).show()
                }
            } else {
                c.tvPrefs.edit().remove("receiverOwner").apply()
                c.stopService(intent)
            }
        }
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            ?.createNotificationChannel(NotificationChannel("connect_tv","ReSeq Connect",NotificationManager.IMPORTANCE_LOW))
        startForeground(2147, NotificationCompat.Builder(this,"connect_tv")
            .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("ReSeq Connect")
            .setContentText("Listening for paired phones on this network").setOngoing(true).build())
        if (intent == null) work.launch {
            val expected = tvPrefs.getString("receiverOwner",null)
            val restored = expected != null && withTimeoutOrNull(30_000) {
                while (!receiver.enrollment.restoreApproved(expected) { owner ->
                    owner.approvedKeys.any { authorized(owner,it) }
                }) delay(1_000)
                true
            } == true
            if (restored) receiver.serviceActive(true) else stopSelf(startId)
        } else receiver.serviceActive(true)
        return START_STICKY
    }
    override fun onDestroy() {
        work.cancel()
        receiver.enrollment.releaseBackground()
        receiver.serviceActive(false)
        super.onDestroy()
    }
}

internal class CrossControls(private val c: Context, private val enrollment: ConnectEnrollment,
    private val background: () -> Boolean) : OtherControls {
    override fun canConnect(peer: String) = !background() || allowed(peer)
    override fun allowed(peer: String) = c.authorized(enrollment.current(),peer) && enrollment.approvalRequest.value == null
    private fun apps(): List<RemoteSource> {
        val p = enrollment.current()?.profile?.toIntOrNull() ?: return emptyList()
        return c.favourites(p).filterNot { c.flag("hidden.$p.$it") }.take(20).mapNotNull { key ->
            val component = ComponentName.unflattenFromString(key) ?: return@mapNotNull null
            val label = runCatching { c.packageManager.getActivityInfo(component,0).loadLabel(c.packageManager).toString() }.getOrNull()
            label?.let { RemoteSource(key,it.take(80)) }
        }
    }
    override fun status() = OtherApps(apps(), TvSessions.now.value)
    override fun action(id: String, token: String?, position: Long?): Boolean {
        if (!id.startsWith("app:")) return TvSessions.perform(token, id, position)
        val key = id.removePrefix("app:")
        if (apps().none { it.id == key }) return false
        val tile = c.installed().find { it.matches(key) } ?: return false
        val p = enrollment.current()?.profile?.toIntOrNull() ?: return false
        if (tile.keys().any { c.flag("hidden.$p.$it") }) return false
        return (TvKeys.active ?: c).openTv(tile.target)
    }
    override fun navigate(input: TvInput): Boolean {
        if (!background()) return false
        if (input.phase == KeyPhase.CANCEL || input.phase == KeyPhase.UP) return true
        if (input.phase == KeyPhase.REPEAT && input.key in listOf(TvKey.BACK,TvKey.HOME,TvKey.SELECT)) return true
        return TvKeys.active?.navigate(input.key) == true
    }
}

@Composable internal fun ConnectOptions(vm: ConnectViewModel) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val message by vm.receiver.message.collectAsStateWithLifecycle()
    val address by vm.receiver.address.collectAsStateWithLifecycle()
    val owner by vm.receiver.enrollment.devices.collectAsStateWithLifecycle()
    var revision by remember { mutableIntStateOf(0) }
    val identity = owner
    DisposableEffect(vm.receiver) {
        vm.receiver.approvalsVisible = true
        onDispose { vm.receiver.approvalsVisible = false }
    }
    LaunchedEffect(identity, revision) { TvReceiverService.sync(c,identity) }
    Column {
        Text("ReSeq Connect · Control other apps", color = com.nuvio.tv.ui.theme.NuvioTheme.colors.TextPrimary)
        Text(message, color = com.nuvio.tv.ui.theme.NuvioTheme.colors.TextSecondary)
        address?.let {
            Text("TV address", color = com.nuvio.tv.ui.theme.NuvioTheme.colors.TextSecondary)
            Text(it, color = com.nuvio.tv.ui.theme.NuvioTheme.colors.TextPrimary,
                style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        }
        if (identity == null || identity.approvedKeys.isEmpty()) Text("Pair a phone on this unlocked profile first.",
            color = com.nuvio.tv.ui.theme.NuvioTheme.colors.TextSecondary)
        identity?.approvedKeys?.forEach { key ->
            val allowed = c.authorized(identity,key)
            TextButton({ c.flagSet(identity.grant(key), !allowed); revision++ }) {
                Text((if (allowed) "Revoke" else "Allow") + " cross-app control · " + key.take(10))
            }
            var confirm by remember(identity, key) { mutableStateOf(false) }
            TextButton({ confirm = true }) { Text("Forget phone · " + key.take(10)) }
            if (confirm) androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text("Forget phone · " + key.take(10) + "?") },
                text = { Text("This phone will need approval to reconnect to this profile. Other phones stay paired.") },
                dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
                confirmButton = { TextButton({
                    confirm = false
                    scope.launch {
                        val removed = try { vm.receiver.enrollment.forgetPeer(identity, key) }
                            catch (_: java.io.IOException) { false }
                        if (removed) {
                            c.flagSet(identity.grant(key), false)
                            revision++
                        } else Toast.makeText(c, "Could not forget this phone.", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Forget phone") } }
            )
        }
        if (identity?.approvedKeys?.isNotEmpty() == true) {
            TextButton(onClick = {
                scope.launch {
                    vm.receiver.enrollment.forget()
                    TvReceiverService.sync(c, null)
                }
            }) { Text("Forget paired devices") }
        }
        val connected by TvKeys.connected.collectAsStateWithLifecycle()
        val navigation = remember(revision) { c.flag("navigation") }
        TextButton({
            c.flagSet("navigation", !navigation)
            if (!navigation && TvKeys.active == null) c.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            revision++
        }) { Text("Phone navigation via Accessibility · " + if (navigation && connected) "On" else if (navigation) "Setup needed" else "Off") }
        TextButton({ c.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }) { Text("Accessibility settings · D-pad requires Android 13+") }
        MediaAccess()
    }
}

@Composable internal fun MediaAccess() {
    val c = LocalContext.current
    val connected by TvSessions.connected.collectAsStateWithLifecycle()
    TextButton({ c.tvSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }) {
        Text("Now Playing · " + (if (connected) "Connected" else "Grant notification access") +
            ". Android requires access to list media sessions. In launcher mode, the bell also shows TV notifications. Notification text stays on the TV.")
    }
}
