package com.nuvio.tv.core.playbackqueue

import android.content.Context
import android.os.SystemClock
import com.nuvio.tv.ui.screens.player.QueuePlayerTransport
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.Closeable
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ConnectReceiverOwner @Inject constructor(@ApplicationContext private val context: Context,
    internal val enrollment: ConnectEnrollment, private val queues: PlaybackQueueRepository, private val player: QueuePlayerTransport) {
    private class Attachment(val owner: QueueScope, val overlay: RemoteOverlay)
    private val attachment = java.util.concurrent.atomic.AtomicReference<Attachment?>()

    internal fun attachOverlay(overlay: RemoteOverlay): Closeable {
        val owner = queues.owner() ?: return Closeable {}
        val current = Attachment(owner, overlay)
        attachment.set(current)
        player.changes.tryEmit(Unit)
        return Closeable {
            if (attachment.compareAndSet(current, null)) player.changes.tryEmit(Unit)
        }
    }

    internal fun overlayChanged() { player.changes.tryEmit(Unit) }

    @Volatile internal var tuneChannel: ((String) -> Boolean)? = null
    @Volatile internal var approvalsVisible = false
    @Volatile internal var navigation: TvNavigation? = null
    @Volatile private var visible = false
    @Volatile private var service = false
    @Synchronized internal fun serviceActive(value: Boolean) {
        service = value
        reconcile()
    }
    private var work: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val status = MutableStateFlow("Starting ReSeq Connect…")
    val message = status.asStateFlow()
    internal val address = MutableStateFlow<String?>(null)

    @Synchronized fun foreground(value: Boolean) {
        // A background service can keep an unfinished listener alive across a
        // task restart. Retry on return without disconnecting a working phone.
        if (value && !visible && address.value == null) work?.cancel()
        visible = value
        if (!value) enrollment.deny()
        reconcile()
    }
    private fun reconcile() {
        val needed = visible || service
        if (needed && work?.isActive == true) return
        work?.cancel()
        work = if (needed) scope.launch {
            enrollment.collectReceiverOwners { owner ->
                if (owner == null) {
                    status.value = enrollment.receiverWaitMessage()
                    return@collectReceiverOwners
                }
                while (isActive) {
                    try {
                        if (queues.owner() == owner) serve(owner)
                        else {
                            status.value = enrollment.receiverWaitMessage()
                            enrollment.recoverReceiverQueue()
                        }
                    }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { status.value = "Waiting for a local Wi-Fi or Ethernet connection." }
                    delay(3_000)
                }
            }
        } else null
    }

    private suspend fun serve(owner: QueueScope) {
        check(enrollment.refresh() && queues.owner() == owner)
        fun read() = requireNotNull(queues.state.value?.takeIf { it.owner == owner }?.queue)
        val name = com.nuvio.tv.core.auth.currentDeviceClientMetadata(context).deviceName.filterNot(Char::isISOControl).trim().take(64).ifBlank { "ReSeq TV" }
        val destination = ConnectDestination(::read, { change ->
            runBlocking { requireNotNull(queues.update(owner, change)) }
        }, enrollment::current, SystemClock::elapsedRealtime, object : RemotePlayer by player.controls {
            override fun overlay() = attachment.get()?.takeIf { visible && it.owner == owner }?.overlay
            override fun tune(channel: String) = tuneChannel?.invoke(channel) == true
            override fun navigate(session: String, input: TvInput) = !approvalsVisible && navigation?.submit(session, input) == true
            override fun releaseKeys(session: String) { navigation?.release(session) }
        }, name, com.nuvio.tv.launcher.CrossControls(context, enrollment) { !visible })
        val server = requireNotNull(NativeReceiver.foreground(context, name, enrollment, destination))
        val endpoint = server.address
        address.value = endpoint
        try {
            coroutineScope {
                launch { com.nuvio.tv.launcher.TvSessions.now.collect { server.publish() } }
                launch { player.changes.collect { server.publish() } }
                launch { queues.state.collect { if (it?.owner == owner) server.publish() } }
                while (isActive) {
                    status.value = if (server.ensureAdvertised()) "Ready. Select this TV from the Connect icon on your phone."
                        else "Waiting for discovery. On your phone, choose Enter TV address to connect directly."
                    delay(3_000)
                    check(server.available() && enrollment.current() != null)
                }
            }
        } finally { server.close(); address.compareAndSet(endpoint, null) }
    }
}
