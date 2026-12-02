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
    @Volatile internal var tuneChannel: ((String) -> Boolean)? = null
    private var foreground = false
    private var enabled = false
    private var work: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val status = MutableStateFlow("Native TV control is unavailable for this account service.")
    val message = status.asStateFlow()
    internal val address = MutableStateFlow<String?>(null)
    @Synchronized fun foreground(value: Boolean) {
        foreground = value
        if (!value) { work?.cancel(); enrollment.deny() } else if (enabled) enable()
    }
    @Synchronized fun enable() {
        if (!foreground || !enrollment.available() || work?.isActive == true) return
        enabled = true
        work = scope.launch {
            var server: NativeReceiver? = null
            try {
                check(enrollment.refresh(enroll = true))
                val owner = requireNotNull(queues.owner())
                fun read() = requireNotNull(queues.state.value?.takeIf { it.owner == owner }?.queue)
                val destination = ConnectDestination(::read, { change ->
                    runBlocking { requireNotNull(queues.update(owner, change)) }
                }, enrollment::current, SystemClock::elapsedRealtime, object : RemotePlayer by player.controls {
                    override fun tune(channel: String) = tuneChannel?.invoke(channel) == true
                }, enrollment::requestApproval)
                server = requireNotNull(NativeReceiver.foreground(context, android.os.Build.MODEL, enrollment::current, destination))
                address.value = server.address
                status.value = "Available to approved phones while ReSeq is open."
                coroutineScope {
                    launch {
                        while (isActive) {
                            delay(12 * 60_000L)
                            check(enrollment.refresh(enroll = false))
                            server.publish()
                        }
                    }
                    launch { player.changes.collect { server.publish() } }
                    queues.state.collect { scoped ->
                        check(scoped?.owner == owner && enrollment.current() != null)
                        server.publish()
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status.value = "Device verification is unavailable. Check your account and open ReSeq again." }
            finally { server?.close(); address.value = null }
        }
    }
    @Synchronized fun disable() { enabled = false; work?.cancel(); status.value = "TV control is turned off." }
}
