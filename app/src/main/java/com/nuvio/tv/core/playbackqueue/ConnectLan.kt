package com.nuvio.tv.core.playbackqueue

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

/** Use a directly attached Wi-Fi or Ethernet link for discovery alternatives and TLS. */
internal class ConnectLan private constructor(val network: Network, private val links: List<LinkAddress>, private val iface: String) {
    val address: InetAddress get() = links.first().address

    fun contains(peer: InetAddress): Boolean {
        if (peer.isLoopbackAddress || peer.isAnyLocalAddress || peer.isMulticastAddress) return false
        val remote = peer.address
        return links.any { link ->
            val local = link.address.address
            local.size == remote.size && link.prefixLength > 0 && (0 until link.prefixLength).all { bit ->
                val mask = 1 shl (7 - bit % 8)
                ((local[bit / 8].toInt() xor remote[bit / 8].toInt()) and mask) == 0
            }
        }
    }

    fun endpoint(input: InetSocketAddress): InetSocketAddress {
        val host = requireNotNull(input.address)
        require(contains(host))
        return if (host is Inet6Address && host.isLinkLocalAddress)
            InetSocketAddress(Inet6Address.getByAddress(null, host.address, NetworkInterface.getByName(iface)), input.port)
        else input
    }

    fun displayAddress(port: Int): String {
        val host = address.hostAddress.orEmpty().substringBefore('%')
        return if (address is Inet6Address) "[$host]:$port" else "$host:$port"
    }

    companion object {
        fun current(context: Context): ConnectLan? {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            val network = manager.activeNetwork ?: return null
            val caps = manager.getNetworkCapabilities(network) ?: return null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
            val link = manager.getLinkProperties(network) ?: return null
            val addresses = link.linkAddresses.filterNot { it.address.isLoopbackAddress || it.address.isAnyLocalAddress }
                .sortedBy { if (it.address is Inet4Address) 0 else 1 }
            if (addresses.isEmpty()) return null
            return ConnectLan(network, addresses, link.interfaceName ?: return null)
        }

        fun parse(text: String): InetSocketAddress? {
            val match = Regex("""(?:\[([a-fA-F0-9:]+)\]|([0-9]{1,3}(?:\.[0-9]{1,3}){3})):([0-9]{1,5})""").matchEntire(text) ?: return null
            val v6 = match.groupValues[1]
            val v4 = match.groupValues[2]
            if (v6.isNotEmpty() && ':' !in v6 || v4.isNotEmpty() && v4.split('.').any { it.toInt() > 255 }) return null
            val port = match.groupValues[3].toInt().takeIf { it in 1..65535 } ?: return null
            return runCatching { InetSocketAddress(InetAddress.getByName(v6.ifEmpty { v4 }), port) }.getOrNull()
        }
    }
}
