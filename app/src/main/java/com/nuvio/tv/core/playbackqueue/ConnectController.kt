package com.nuvio.tv.core.playbackqueue

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import kotlinx.serialization.encodeToString
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLSocket

internal data class NearbyTv(val service: NsdServiceInfo, val label: String)
internal data class AttachedTv(
    val name: String,
    val session: String,
    val state: RemoteSnapshot,
    val hostAddress: String,
    val hasRemote: Boolean? = null
)

@kotlinx.serialization.Serializable
internal data class SavedTv(val scope: String, val pin: String, val name: String, val service: String?, val address: String) {
    fun approvedBy(identity: ConnectIdentity) = scope == scopeOf(identity) && identity.permits(pin)
    companion object {
        fun scopeOf(identity: ConnectIdentity) = ConnectPairing.digest("resume TV", identity.issuer, identity.subject,
            identity.profile, identity.localKey, identity.email)
    }
}

internal fun rememberedTvs(identity: ConnectIdentity, latest: SavedTv?, history: List<SavedTv>) =
    (listOfNotNull(latest) + history).filter { it.approvedBy(identity) }.distinctBy { it.pin }.take(32)

// An explicit selection can answer the TV's consent challenge, even if the phone
// still has the TV's pin. Background retries must never consent on the user's behalf.
internal class ConnectAttempt(private val selected: Boolean, private var pin: String?) {
    var paired = false
        private set

    fun verify(peer: String) {
        if (pin != null && pin != peer) throw PairingFailure(
            "This TV’s identity has changed. Check the address on the TV and use Enter TV address to pair it again.")
    }

    fun canApprove(peer: String) = selected && !paired && (pin == null || pin == peer)

    fun paired(peer: String) {
        verify(peer)
        pin = peer
        paired = true
    }
}

internal enum class ConnectStep(val failure: String) {
    PROFILE("Open the same unlocked profile on both devices."),
    ADDRESS("Could not find the TV on this network. Try Enter TV address."),
    HANDSHAKE("Could not verify the TV’s certificate. Check the date and time on both devices."),
    PAIRING("The connection closed during pairing. Select the TV again and approve it on the TV."),
    SAVE("TV approved. Could not save the pairing on this phone."),
    SESSION("Pairing succeeded, but the TV did not open a remote session."),
    REMOTE("Lost the remote session. Select the TV to reconnect.")
}

internal fun connectFailure(step: ConnectStep, error: Exception): String = when {
    error is PairingFailure -> error.message ?: step.failure
    error is kotlinx.serialization.SerializationException && step in setOf(ConnectStep.SESSION, ConnectStep.REMOTE) ->
        "Paired, but this phone could not read the TV’s playback status. Check both app versions."
    else -> step.failure
}

// A reachable saved address needs no discovery. On the next attempt resolve a moved TV,
// then alternate so stale DNS-SD answers cannot permanently mask the known address.
internal suspend fun savedEndpoint(tv: SavedTv, attempt: Int, local: (InetSocketAddress) -> Boolean,
    resolve: suspend (String) -> InetSocketAddress): InetSocketAddress {
    val direct = ConnectLan.parse(tv.address)?.takeIf(local)
    if (direct != null && attempt % 2 == 0) return direct
    val resolved = try {
        tv.service?.let { resolve(it) }?.takeIf(local)
    } catch (_: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
    return resolved ?: direct ?: throw java.io.IOException("No local address for this TV")
}

@Singleton
class ConnectController @Inject constructor(@ApplicationContext private val context: Context, internal val enrollment: ConnectEnrollment) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connection = MutableStateFlow<AttachedTv?>(null)
    internal val attached = connection.asStateFlow()
    private val status = MutableStateFlow<String?>(null)
    val message = status.asStateFlow()
    internal val page = MutableStateFlow<RemoteSnapshot?>(null)
    private val browser = ConnectBrowser(
        nsd, { context.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork },
        { connectMulticastLock(context) }, android.os.SystemClock::elapsedRealtime
    ) { message -> if (request?.isActive != true) status.value = message }
    internal val devices get() = browser.devices
    private var request: Job? = null
    private var requestPin: String? = null
    private var socket: Socket? = null
    private var commands: Channel<RemoteCommand>? = null
    private var timeline: ControllerTimeline? = null
    private var generation = 0L
    private var selecting = false
    private val saved by lazy { context.getSharedPreferences("connect_destination", Context.MODE_PRIVATE) }
    private val history = MutableStateFlow<List<SavedTv>>(emptyList())
    internal val paired = combine(history, enrollment.devices, enrollment.eligibility) { tvs, identity, _ ->
        if (identity == null || !identity.sameScope(enrollment.current())) emptyList()
        else tvs.filter { it.approvedBy(identity) }
    }
    private val activeTarget = MutableStateFlow<String?>(null)
    internal val target = activeTarget.asStateFlow()

    init {
        scope.launch {
            enrollment.eligibility.collect {
                if (!enrollment.available() || (attached.value != null && enrollment.current() == null)) suspendConnection()
                if (enrollment.available()) resumeSaved()
            }
        }
    }

    internal fun discover() = browser.start()
    internal fun refreshDiscovery() = browser.tick()
    internal fun stopDiscovery() = browser.close()

    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo) = withTimeout(5000L) {
        suspendCancellableCoroutine<InetSocketAddress> { result ->
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(service: NsdServiceInfo, code: Int) {
                    if (result.isActive) result.resumeWith(Result.failure(java.io.IOException("TV unavailable")))
                }
                override fun onServiceResolved(service: NsdServiceInfo) {
                    if (result.isActive) result.resumeWith(runCatching { ConnectLan.parse(service.attributes["endpoint"]?.toString(Charsets.UTF_8).orEmpty())
                            ?.takeIf { it.port == service.port && ConnectLan.current(context)?.contains(it.address) == true }
                            ?: InetSocketAddress(requireNotNull(service.host), service.port) })
                }
            })
        }
    }

    internal fun attach(device: NearbyTv) = attach(device.label, service = device.service.serviceName) { resolve(device.service) }

    internal fun attachAddress(input: String): Boolean {
        val address = ConnectLan.parse(input) ?: return false
        if (ConnectLan.current(context)?.contains(address.address) != true) return false
        attach("ReSeq TV") { address }
        return true
    }

    @Synchronized internal fun reconnect(tv: SavedTv, nearby: NearbyTv? = null) {
        if (enrollment.current()?.let(tv::approvedBy) != true) return
        attach(tv.name, tv.service, tv, nearby = nearby)
    }

    private fun readHistory(identity: ConnectIdentity, latest: SavedTv?): List<SavedTv> {
        val raw = saved.getString("paired." + SavedTv.scopeOf(identity), null)
        val previous = raw?.let { runCatching { ConnectFrames.json.decodeFromString<List<SavedTv>>(it) }.getOrNull() }
        return rememberedTvs(identity, latest, previous.orEmpty())
    }

    internal fun resumeSaved() {
        val expected = synchronized(this) { if (request?.isActive == true) return; generation }
        scope.launch {
            val raw = saved.getString("tv", null)
            if (raw == null && saved.all.isEmpty()) return@launch
            val refreshed = try { enrollment.refresh() } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            if (!refreshed) return@launch
            val tv = raw?.let { runCatching { ConnectFrames.json.decodeFromString<SavedTv>(it) }.getOrNull() }
            val directory = enrollment.current() ?: return@launch
            synchronized(this@ConnectController) {
                if (generation != expected || request?.isActive == true || !directory.sameScope(enrollment.current())) return@launch
                history.value = readHistory(directory, tv)
                if (tv != null && tv.approvedBy(directory)) {
                    // Migrate the legacy single destination before switching TVs or disconnecting.
                    saved.edit().putString("paired." + tv.scope, ConnectFrames.json.encodeToString(history.value)).apply()
                    attach(tv.name, tv.service, tv, selected = false)
                }
            }
        }
    }

    @Synchronized private fun attach(label: String, service: String? = null, restore: SavedTv? = null,
        selected: Boolean = true, nearby: NearbyTv? = null,
        endpoint: (suspend () -> InetSocketAddress)? = null) {
        suspendConnection()
        if (restore == null) saved.edit().remove("tv").apply()
        if (!enrollment.available()) { status.value = "Sign in and unlock the same profile on both devices."; return }
        selecting = selected
        requestPin = restore?.pin
        status.value = "Connecting to $label…"
        val expected = generation
        request = scope.launch {
            val attempt = ConnectAttempt(selected, restore?.pin)
            var lastTarget = restore
            var previousDirectory: ConnectIdentity? = null
            var retries = 0
            while (isActive) {
                val channel = Channel<RemoteCommand>(16)
                var transport: Socket? = null
                var step = ConnectStep.PROFILE
                try {
                    check(enrollment.refresh())
                    val directory = requireNotNull(enrollment.current())
                    check(restore == null || restore.approvedBy(directory))
                    previousDirectory?.let { check(it.sameScope(directory)) }
                    step = ConnectStep.ADDRESS
                    val lan = ConnectLan.current(context) ?: throw java.io.IOException("Local network unavailable")
                    val address = lan.endpoint(lastTarget?.let { tv ->
                        val preferNearby = nearby != null && !attempt.paired
                        savedEndpoint(tv, if (preferNearby) retries + 1 else retries, { lan.contains(it.address) }) { name ->
                            resolve(nearby?.service?.takeIf { preferNearby && it.serviceName == name }
                                ?: NsdServiceInfo().apply { serviceName = name; serviceType = NativeReceiver.SERVICE })
                        }
                    } ?: requireNotNull(endpoint).invoke())
                    val tls = ConnectKeys.pairingTls(enrollment::current)
                    val raw = Socket()
                    transport = raw
                    synchronized(this@ConnectController) { check(generation == expected); socket = raw }
                    lan.network.bindSocket(raw)
                    raw.connect(address, 4000)
                    step = ConnectStep.HANDSHAKE
                    val peer = tls.socketFactory.createSocket(raw, address.address.hostAddress, address.port, true) as SSLSocket
                    transport = peer
                    synchronized(this@ConnectController) { check(generation == expected); socket = peer }
                    peer.enabledProtocols = peer.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
                    peer.soTimeout = 5000
                    peer.startHandshake()
                    val peerKey = ConnectKeys.fingerprint(peer.session.peerCertificates.single() as java.security.cert.X509Certificate)
                    attempt.verify(peerKey)
                    synchronized(this@ConnectController) { check(generation == expected); requestPin = peerKey }
                    step = ConnectStep.PAIRING
                    peer.soTimeout = PAIRING_TIMEOUT_MS + 5_000
                    ConnectPairing.initiate(peer.inputStream, peer.outputStream, directory, peerKey,
                        { key -> synchronized(this@ConnectController) {
                            attempt.canApprove(key) && generation == expected && directory.sameScope(enrollment.current())
                        } }, {
                            step = ConnectStep.SAVE
                            enrollment.remember(directory, peerKey)
                        })
                    fun validate() {
                        val current = enrollment.current()
                        check(directory.sameScope(current) && current?.permits(peerKey) == true)
                    }
                    validate()
                    attempt.paired(peerKey)
                    previousDirectory = directory
                    step = ConnectStep.SESSION
                    val hello = ConnectFrames.json.decodeFromString<RemoteReply>(ConnectFrames.read(peer.inputStream))
                    if (hello.result == "busy") throw PairingFailure("The TV has four active remote sessions. Disconnect one and try again.")
                    if (hello.result == "denied") throw PairingFailure("The TV declined the remote session. Check the active TV profile and Connect permissions.")
                    check(hello.result == "attached")
                    val id = requireNotNull(hello.session)
                    val snapshot = requireNotNull(hello.snapshot)
                    synchronized(this@ConnectController) {
                        check(generation == expected)
                        retries = 0
                        selecting = false
                        commands = channel
                        timeline = ControllerTimeline(snapshot)
                        val name = lastTarget?.name ?: label
                        step = ConnectStep.SAVE
                        lastTarget = saveTarget(directory, peerKey, name, lastTarget?.service ?: service, address)
                        step = ConnectStep.REMOTE
                        connection.value = AttachedTv(name, id, snapshot, requireNotNull(peer.inetAddress.hostAddress))
                        activeTarget.value = name
                        command(RemoteOperation.SNAPSHOT, entry = REMOTE_CONTROLS)?.let { channel.trySend(it) }
                        command(RemoteOperation.SNAPSHOT, entry = CROSS_APP)?.let { channel.trySend(it) }
                        status.value = null
                    }
                    peer.soTimeout = 35_000
                    val awaiting = java.util.concurrent.ConcurrentLinkedQueue<RemoteCommand>()
                    coroutineScope {
                        launch {
                            while (isActive) {
                                val poll = if (connection.value?.state?.playback?.playing == true) 1_000L else 10_000L
                                val c = withTimeoutOrNull(poll) { channel.receive() } ?: command(RemoteOperation.HEARTBEAT) ?: break
                                validate()
                                awaiting.add(c)
                                ConnectFrames.write(peer.outputStream, ConnectFrames.json.encodeToString(RemoteCommand.serializer(), c))
                            }
                        }
                        while (isActive) {
                            val reply = ConnectFrames.json.decodeFromString<RemoteReply>(ConnectFrames.read(peer.inputStream))
                            validate()
                            require(reply.result != "denied")
                            synchronized(this@ConnectController) {
                                check(generation == expected)
                                val acknowledged = if (reply.result == "changed") null else awaiting.poll()
                                val next = reply.snapshot?.takeIf { it.epoch == snapshot.epoch && it.offset == 0 }
                                val tracker = timeline
                                if (tracker != null) {
                                    val shown = tracker.receive(acknowledged, reply.result, next) {
                                        command(RemoteOperation.SNAPSHOT)?.takeIf { channel.trySend(it).isSuccess }
                                    }
                                    val name = reply.deviceName?.takeIf { acknowledged?.entry == REMOTE_CONTROLS }?.filterNot(Char::isISOControl)?.trim()?.take(64)?.takeIf(String::isNotEmpty)
                                    connection.value = connection.value?.let { it.copy(state = shown, name = name ?: it.name,
                                        hasRemote = if (acknowledged?.entry == REMOTE_CONTROLS) name != null else it.hasRemote) }
                                    if (name != null) {
                                        activeTarget.value = name
                                        lastTarget = saveTarget(directory, peerKey, name, service ?: connectServiceName(name), address)
                                    }
                                }
                                reply.snapshot?.takeIf { it.epoch == snapshot.epoch && it.offset > 0 }?.let { page.value = it }
                                if (page.value?.queueRevision != connection.value?.state?.queueRevision) page.value = null
                                if (reply.result in setOf("stale", "unavailable", "invalid")) status.value = "The TV changed. Check its status and try again."
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException && e !is TimeoutCancellationException) throw e
                    val retry = (attempt.paired || restore != null) && retries < 8 &&
                        step != ConnectStep.SAVE && step != ConnectStep.PAIRING &&
                        (e is java.io.IOException || e is TimeoutCancellationException) && e !is javax.net.ssl.SSLException && e !is PairingFailure
                    synchronized(this@ConnectController) {
                        if (generation == expected && !retry) { activeTarget.value = null; enrollment.releaseBackground() }
                        if (generation == expected) status.value = if (retry) "Reconnecting to the TV…"
                            else connectFailure(step, e)
                    }
                    if (!retry) return@launch
                } finally {
                    runCatching { transport?.close() }
                    synchronized(this@ConnectController) { if (generation == expected) { connection.value = null; page.value = null; commands = null; socket = null } }
                    channel.cancel()
                }
                delay((1000L shl retries.coerceAtMost(4)) + kotlin.random.Random.nextLong(250))
                retries++
            }
        }
    }

    private fun saveTarget(directory: ConnectIdentity, pin: String, label: String, service: String?, address: InetSocketAddress): SavedTv {
        val host = requireNotNull(address.address.hostAddress).substringBefore('%')
        val endpoint = if (':' in host) "[$host]:${address.port}" else "$host:${address.port}"
        val tv = SavedTv(SavedTv.scopeOf(directory), pin, label, service, endpoint)
        // Pairing may have added this key since the handshake began.
        val approved = requireNotNull(enrollment.current())
        check(directory.sameScope(approved) && tv.approvedBy(approved))
        history.value = readHistory(approved, tv)
        saved.edit().putString("tv", ConnectFrames.json.encodeToString(tv))
            .putString("paired." + tv.scope, ConnectFrames.json.encodeToString(history.value)).apply()
        return tv
    }

    internal fun command(op: RemoteOperation, action: QueueAction? = null, position: Long? = null, paused: Boolean? = null,
        entry: String? = null, before: String? = null, offset: Int = 0): RemoteCommand? {
        val tv = connection.value ?: return null
        return RemoteCommand(session = tv.session, epoch = tv.state.epoch, id = UUID.randomUUID().toString(), operation = op,
            revision = tv.state.queueRevision, stateRevision = tv.state.revision, instance = tv.state.instance, action = action, offset = offset, positionMs = position, paused = paused,
            entry = entry, before = before)
    }

    @Synchronized internal fun seekFromPhone(value: Long, relative: Boolean = false) {
        val tv = connection.value ?: return
        val playback = tv.state.playback
        if (!playback.canSeek || playback.duration <= 0) return
        val target = remoteSeekTarget(playback, value, relative)
        val c = command(RemoteOperation.SEEK, position = target) ?: return
        if (commands?.trySend(c)?.isSuccess == true) {
            timeline?.let { connection.value = tv.copy(state = it.request(c)) }
        } else status.value = "TV controls are unavailable."
    }

    @Synchronized internal fun send(c: RemoteCommand?) {
        if (c == null || c.session != connection.value?.session || commands?.trySend(c)?.isSuccess != true) {
            status.value = "TV controls are unavailable."
        }
    }

    @Synchronized fun disconnect() {
        saved.edit().remove("tv").apply()
        suspendConnection()
    }

    internal fun forgetTv(tv: SavedTv) {
        val identity = enrollment.current()?.takeIf(tv::approvedBy) ?: return
        scope.launch {
            val removed = try { enrollment.forgetPeer(identity, tv.pin) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { false }
            synchronized(this@ConnectController) {
                if (!removed) {
                    status.value = "Could not forget this TV. Check the active profile and try again."
                    return@synchronized
                }
                val latest = saved.getString("tv", null)?.let {
                    runCatching { ConnectFrames.json.decodeFromString<SavedTv>(it) }.getOrNull()
                }
                val remaining = readHistory(identity, latest).filterNot { it.pin == tv.pin }
                val edit = saved.edit().putString("paired." + tv.scope, ConnectFrames.json.encodeToString(remaining))
                if (latest?.scope == tv.scope && latest.pin == tv.pin) edit.remove("tv")
                edit.apply()
                if (identity.sameScope(enrollment.current())) {
                    history.value = remaining
                    if (requestPin == tv.pin) suspendConnection()
                    status.value = null
                }
            }
        }
    }

    @Synchronized internal fun clearDestinations() {
        suspendConnection()
        saved.edit().clear().apply()
        history.value = emptyList()
    }

    @Synchronized internal fun cancelPairing() { if (selecting) disconnect() }

    @Synchronized internal fun leaveSurface(profile: Int, activityClosed: Boolean) {
        stopDiscovery()
        if (!enrollment.leave(profile, keepConnection = activityClosed && activeTarget.value != null)) suspendConnection()
    }

    @Synchronized internal fun notificationStopped() {
        if (enrollment.releaseBackground()) suspendConnection()
    }

    @Synchronized internal fun suspendConnection() {
        enrollment.releaseBackground()
        selecting = false
        activeTarget.value = null
        enrollment.deny()
        generation++
        timeline = null
        page.value = null
        connection.value = null
        commands?.cancel(); commands = null
        request?.cancel(); request = null
        requestPin = null
        val old = socket
        socket = null
        if (old != null) scope.launch { runCatching { old.close() } }
    }
}


internal fun remoteSeekTarget(playback: RemotePlayback, value: Long, relative: Boolean): Long =
    (if (relative) playback.position + value else value).coerceIn(0L, playback.duration)


// All calls are serialized with the controller session. Only its latest outstanding seek is projected.
internal class ControllerTimeline(private var confirmed: RemoteSnapshot) {
    private var pending: RemoteCommand? = null

    private fun displayed(): RemoteSnapshot {
        val seek = pending ?: return confirmed
        val position = seek.positionMs ?: return confirmed
        return confirmed.copy(playback = confirmed.playback.copy(position = position))
    }

    fun request(seek: RemoteCommand): RemoteSnapshot {
        pending = seek
        return displayed()
    }

    fun receive(command: RemoteCommand?, result: String, next: RemoteSnapshot?, refresh: () -> RemoteCommand?): RemoteSnapshot {
        if (next != null && next.revision >= confirmed.revision) confirmed = next
        val seek = pending
        if (seek != null && command?.id == seek.id) {
            // Older TVs acknowledge seeks without sampling their player. Ask for its position immediately.
            pending = if (result == "applied" && next == null) refresh()?.copy(positionMs = seek.positionMs) else null
        }
        if (pending?.instance != confirmed.instance || !confirmed.playback.canSeek) pending = null
        return displayed()
    }
}
