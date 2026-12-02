package com.nuvio.tv.core.playbackqueue

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ConnectPairingTest {
    private val tv = ConnectIdentity("issuer", "account", "2", "tv-key", emptySet())
    private val phone = tv.copy(localKey = "phone-key")
    private data class Result(val phone: Boolean, val tv: Boolean, val peers: List<String>,
        val rememberedByTv: Boolean, val rememberedByPhone: Boolean)

    private fun exchange(t: ConnectIdentity = tv, p: ConnectIdentity = phone, tvApproves: Boolean = true,
        phoneApproves: Boolean = true): Result {
        val worker = Executors.newSingleThreadExecutor()
        val peers = java.util.concurrent.CopyOnWriteArrayList<String>()
        var savedTv = false
        var savedPhone = false
        try {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
                val remote = worker.submit<Boolean> {
                    listener.accept().use { socket ->
                        socket.soTimeout = 3000
                        ConnectPairing.receive(socket.getInputStream(), socket.getOutputStream(), t, p.localKey,
                            { peers.add(it); tvApproves }, { savedTv = true; true })
                    }
                }
                val local = Socket(listener.inetAddress, listener.localPort).use { socket ->
                    socket.soTimeout = 3000
                    try {
                        ConnectPairing.initiate(socket.getInputStream(), socket.getOutputStream(), p, t.localKey,
                            { peers.add(it); phoneApproves }, { savedPhone = true; true })
                        true
                    } catch (_: PairingFailure) { false }
                }
                return Result(local, remote.get(3, TimeUnit.SECONDS), peers.toList(), savedTv, savedPhone)
            }
        } finally { worker.shutdownNow() }
    }

    @Test fun remembersAuthenticatedPeersOnlyAfterConsent() {
        val first = exchange()
        assertTrue(first.phone && first.tv && first.rememberedByTv && first.rememberedByPhone)
        assertEquals(2, first.peers.size)
        assertEquals(setOf(phone.localKey, tv.localKey), first.peers.toSet())
        for (denied in listOf(exchange(phoneApproves = false), exchange(tvApproves = false))) {
            assertFalse(denied.tv || denied.phone || denied.rememberedByPhone || denied.rememberedByTv)
        }
    }

    @Test fun pinContinuityRequiresBothDevicesAndMatchingIdentity() {
        val pairedTv = tv.copy(approvedKeys = setOf(phone.localKey))
        val pairedPhone = phone.copy(approvedKeys = setOf(tv.localKey))
        assertTrue(exchange(pairedTv, pairedPhone).let { it.tv && it.phone && it.peers.isEmpty() })
        assertEquals(2, exchange(pairedTv, phone).peers.size)
        assertEquals(2, exchange(pairedTv.copy(localKey = "reinstalled"), pairedPhone).peers.size)
        for (other in listOf(phone.copy(subject = "other"), phone.copy(profile = "1"), phone.copy(issuer = "other"), phone.copy(email = "other@example.com"))) {
            val denied = exchange(pairedTv, other)
            assertFalse(denied.tv || denied.phone || denied.rememberedByPhone || denied.rememberedByTv)
            assertTrue(denied.peers.isEmpty())
        }
    }
}
