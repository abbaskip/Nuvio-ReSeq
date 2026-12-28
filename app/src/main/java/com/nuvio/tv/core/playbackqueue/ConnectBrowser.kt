package com.nuvio.tv.core.playbackqueue

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable

/** Let Wi-Fi deliver mDNS announcements and queries for the lifetime of this browse or receiver. */
internal fun connectMulticastLock(context: Context): Closeable? {
    val app = context.applicationContext
    val connectivity = app.getSystemService(ConnectivityManager::class.java)
    if (connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return null
    return try {
        val lock = app.getSystemService(WifiManager::class.java)?.createMulticastLock("ReSeq:Connect") ?: return null
        lock.acquire()
        Closeable { lock.release() }
    } catch (_: SecurityException) {
        null // Some devices restrict this; platform DNS-SD can still work.
    }
}

/** One continuous picker session. Each renewed DNS-SD query owns its callbacks and sightings. */
internal class ConnectBrowser(
    private val nsd: NsdManager,
    private val activeNetwork: () -> Network?,
    private val acquireMulticast: () -> Closeable?,
    private val now: () -> Long,
    private val onStatus: (String?) -> Unit
) : Closeable {
    private val visible = MutableStateFlow<List<NearbyTv>>(emptyList())
    val devices = visible.asStateFlow()
    private var open = false
    private var network: Network? = null
    private var multicast: Closeable? = null
    private var current: Browse? = null
    private var stopping: Browse? = null
    private var stoppedBy = 0L

    private inner class Browse : NsdManager.DiscoveryListener {
        val began = now()
        val seen = mutableSetOf<String>()
        var started = false

        override fun onDiscoveryStarted(type: String) = synchronized(this@ConnectBrowser) {
            if (current === this) {
                started = true
                onStatus(null)
            }
        }

        override fun onServiceFound(info: NsdServiceInfo) = synchronized(this@ConnectBrowser) {
            if (current !== this || !matchesQuery(info.serviceType)) return@synchronized
            // The callback belongs to our single-type query. Supply its type for legacy resolveService.
            if (info.serviceType.isNullOrBlank()) info.serviceType = NativeReceiver.SERVICE
            val name = info.serviceName ?: return@synchronized
            val list = visible.value
            val index = list.indexOfFirst { it.service.serviceName == name }
            // An old pass may have left a full list. Prefer a fresh sighting over an unconfirmed row.
            val replace = if (index < 0 && list.size >= 32) list.indexOfFirst { it.service.serviceName !in seen } else index
            if (replace < 0 && list.size >= 32) return@synchronized
            val row = NearbyTv(info, name.filterNot(Char::isISOControl).take(64))
            seen.add(name)
            visible.value = if (replace < 0) list + row else list.toMutableList().apply { set(replace, row) }
        }

        override fun onServiceLost(info: NsdServiceInfo) = synchronized(this@ConnectBrowser) {
            if (current === this && matchesQuery(info.serviceType)) {
                seen.remove(info.serviceName)
                visible.value = visible.value.filterNot { it.service.serviceName == info.serviceName }
            }
        }

        override fun onStartDiscoveryFailed(type: String, code: Int) = synchronized(this@ConnectBrowser) {
            if (current === this) {
                current = null
                onStatus("Nearby devices could not be discovered.")
            }
        }
        override fun onDiscoveryStopped(type: String) = ended(this)
        override fun onStopDiscoveryFailed(type: String, code: Int) = ended(this)
    }

    private fun matchesQuery(type: String?): Boolean =
        type.isNullOrBlank() || type.trim('.').lowercase().removeSuffix(".local") == NativeReceiver.SERVICE

    @Synchronized fun start() {
        if (open) return
        open = true
        network = activeNetwork()
        multicast = acquireMulticast()
        begin()
    }

    private fun begin() {
        val scan = Browse()
        current = scan
        try {
            nsd.discoverServices(NativeReceiver.SERVICE, NsdManager.PROTOCOL_DNS_SD, scan)
        } catch (_: RuntimeException) {
            current = null
            onStatus("Nearby device permission or network access is unavailable.")
        }
    }

    @Synchronized private fun ended(scan: Browse) {
        if (stopping === scan) {
            stopping = null
            if (open) begin()
        } else if (current === scan) {
            current = null // An unsolicited stop is retried on the next picker tick.
        }
    }

    @Synchronized fun tick() {
        if (!open) return
        val next = activeNetwork()
        val changed = next != network
        if (changed) {
            network = next
            multicast?.close()
            multicast = acquireMulticast()
            visible.value = emptyList()
        }
        // A stop acknowledgement can be lost on disconnect. Never let it strand the picker.
        if (stopping != null && now() < stoppedBy) return
        stopping = null
        val scan = current ?: return begin()
        val interval = if (visible.value.isEmpty() || !scan.started) 15_000L else 45_000L
        if (!changed && now() - scan.began < interval) return
        if (scan.started) visible.value = visible.value.filter { it.service.serviceName in scan.seen }
        current = null
        stopping = scan
        stoppedBy = now() + 3_000L
        try {
            nsd.stopServiceDiscovery(scan)
        } catch (_: RuntimeException) {
            ended(scan)
        }
    }

    @Synchronized override fun close() {
        open = false
        val scan = current
        current = null
        stopping = null
        visible.value = emptyList()
        if (scan != null) runCatching { nsd.stopServiceDiscovery(scan) }
        multicast?.close()
        multicast = null
    }
}
