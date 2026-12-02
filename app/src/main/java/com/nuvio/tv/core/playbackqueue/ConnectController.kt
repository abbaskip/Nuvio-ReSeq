package com.nuvio.tv.core.playbackqueue

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLSocket

internal data class NearbyTv(val service: NsdServiceInfo, val label: String)
internal data class AttachedTv(val name: String, val session: String, val state: RemoteSnapshot)

@Singleton
class ConnectController @Inject constructor(@ApplicationContext context: Context, internal val enrollment: ConnectEnrollment) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val visible = MutableStateFlow<List<NearbyTv>>(emptyList())
    internal val devices = visible.asStateFlow()
    private val connection = MutableStateFlow<AttachedTv?>(null)
    internal val attached = connection.asStateFlow()
    private val status = MutableStateFlow<String?>(null)
    val message = status.asStateFlow()
    internal val page = MutableStateFlow<RemoteSnapshot?>(null)
    private var discovery: NsdManager.DiscoveryListener? = null
    private var request: Job? = null
    private var socket: Socket? = null
    private var commands: Channel<RemoteCommand>? = null
    private var generation = 0L

    @Synchronized internal fun discover() {
        if (!enrollment.available() || discovery != null) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, code: Int) {
                synchronized(this@ConnectController) { if (discovery === this) discovery = null }
                status.value = "Nearby devices could not be discovered."
            }
            override fun onStopDiscoveryFailed(serviceType: String, code: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceType.trimEnd('.') != NativeReceiver.SERVICE.trimEnd('.')) return
                synchronized(this@ConnectController) {
                    if (discovery !== this || visible.value.any { it.service.serviceName == info.serviceName } || visible.value.size >= 32) return
                    visible.value += NearbyTv(info, info.serviceName.filterNot(Char::isISOControl).take(64))
                }
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                synchronized(this@ConnectController) { visible.value = visible.value.filterNot { it.service.serviceName == info.serviceName } }
            }
        }
        discovery = listener
        runCatching { nsd.discoverServices(NativeReceiver.SERVICE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { discovery = null; status.value = "Nearby device permission or network access is unavailable." }
    }
    @Synchronized internal fun stopDiscovery() {
        val listener = discovery ?: return
        discovery = null
        runCatching { nsd.stopServiceDiscovery(listener) }
        visible.value = emptyList()
    }
    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo) = withTimeout(5000L) {
        suspendCancellableCoroutine<InetSocketAddress> { result ->
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(service: NsdServiceInfo, code: Int) {
                    if (result.isActive) result.resumeWith(Result.failure(IllegalStateException("TV unavailable")))
                }
                override fun onServiceResolved(service: NsdServiceInfo) {
                    if (result.isActive) result.resumeWith(runCatching { InetSocketAddress(requireNotNull(service.host), service.port) })
                }
            })
        }
    }

    @Synchronized internal fun attach(device: NearbyTv) {
        disconnect()
        if (!enrollment.available()) return
        val expected = generation
        val channel = Channel<RemoteCommand>(16)
        commands = channel
        request = scope.launch {
            var transport: SSLSocket? = null
            try {
                check(enrollment.refresh(enroll = true))
                val address = resolve(device.service)
                val tls = ConnectKeys.tls(enrollment::current, SystemClock::elapsedRealtime)
                val peer = tls.socketFactory.createSocket() as SSLSocket
                transport = peer
                synchronized(this@ConnectController) { check(generation == expected); socket = peer }
                peer.enabledProtocols = peer.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
                peer.soTimeout = 5000
                peer.connect(address, 4000)
                peer.startHandshake()
                val peerKey = ConnectKeys.fingerprint(peer.session.peerCertificates.single() as java.security.cert.X509Certificate)
                fun validate() {
                    check(enrollment.current()?.enrolled(peerKey, SystemClock.elapsedRealtime()) == true)
                }
                validate()
                ConnectFrames.write(peer.outputStream, ConnectFrames.json.encodeToString(Hello.serializer(), Hello(1, UUID.randomUUID().toString())))
                val hello = ConnectFrames.json.decodeFromString<RemoteReply>(ConnectFrames.read(peer.inputStream))
                if (hello.result == "approval_required") {
                    status.value = "Approve this phone on the TV, then select the TV again."
                    return@launch
                }
                check(hello.result == "attached")
                val id = requireNotNull(hello.session)
                val snapshot = requireNotNull(hello.snapshot)
                synchronized(this@ConnectController) {
                    check(generation == expected)
                    connection.value = AttachedTv(device.label, id, snapshot)
                    status.value = null
                }
                peer.soTimeout = 35_000
                coroutineScope {
                    launch {
                        var verifiedAt = SystemClock.elapsedRealtime()
                        while (isActive) {
                            if (SystemClock.elapsedRealtime() - verifiedAt > 12 * 60_000L) {
                                check(enrollment.refresh(enroll = false)); verifiedAt = SystemClock.elapsedRealtime()
                            }
                            val c = withTimeoutOrNull(10_000) { channel.receive() } ?: command(RemoteOperation.HEARTBEAT) ?: break
                            validate()
                            ConnectFrames.write(peer.outputStream, ConnectFrames.json.encodeToString(RemoteCommand.serializer(), c))
                        }
                    }
                    while (isActive) {
                        val reply = ConnectFrames.json.decodeFromString<RemoteReply>(ConnectFrames.read(peer.inputStream))
                        validate()
                        require(reply.result != "denied")
                        synchronized(this@ConnectController) {
                            check(generation == expected)
                            reply.snapshot?.takeIf { it.epoch == snapshot.epoch && it.offset == 0 }?.let { next ->
                                val old = connection.value
                                if (old != null && next.revision >= old.state.revision) connection.value = old.copy(state = next)
                            }
                            reply.snapshot?.takeIf { it.epoch == snapshot.epoch && it.offset > 0 }?.let { page.value = it }
                            if (page.value?.queueRevision != connection.value?.state?.queueRevision) page.value = null
                            if (reply.result in setOf("stale", "unavailable", "invalid")) status.value = "The TV changed. Check its status and try again."
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { synchronized(this@ConnectController) {
                if (generation == expected) status.value = "Could not verify or reach the TV. Open ReSeq on the TV."
            } } finally {
                runCatching { transport?.close() }
                synchronized(this@ConnectController) { if (generation == expected) { connection.value = null; commands = null } }
                channel.cancel()
            }
        }
    }

    internal fun command(op: RemoteOperation, action: QueueAction? = null, position: Long? = null, paused: Boolean? = null,
        entry: String? = null, before: String? = null, offset: Int = 0): RemoteCommand? {
        val tv = connection.value ?: return null
        return RemoteCommand(session = tv.session, epoch = tv.state.epoch, id = UUID.randomUUID().toString(), operation = op,
            revision = tv.state.queueRevision, stateRevision = tv.state.revision, instance = tv.state.instance, action = action, offset = offset, positionMs = position, paused = paused,
            entry = entry, before = before)
    }

    @Synchronized internal fun send(c: RemoteCommand?) {
        if (c == null || c.session != connection.value?.session || commands?.trySend(c)?.isSuccess != true) {
            status.value = "TV controls are unavailable."
        }
    }

    @Synchronized fun disconnect() {
        generation++
        page.value = null
        connection.value = null
        commands?.cancel(); commands = null
        request?.cancel(); request = null
        val old = socket
        socket = null
        if (old != null) scope.launch { runCatching { old.close() } }
    }
}
