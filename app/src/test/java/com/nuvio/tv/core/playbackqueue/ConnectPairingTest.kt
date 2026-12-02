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
    private data class Result(val phone: Boolean, val tv: Boolean, val codes: List<String>,
        val rememberedByTv: Boolean, val rememberedByPhone: Boolean)

    private fun exchange(t: ConnectIdentity = tv, p: ConnectIdentity = phone, tvApproves: Boolean = true,
        phoneApproves: Boolean = true): Result {
        val worker = Executors.newSingleThreadExecutor()
        val codes = java.util.concurrent.CopyOnWriteArrayList<String>()
        var savedTv = false
        var savedPhone = false
        try {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
                val remote = worker.submit<Boolean> {
                    listener.accept().use { socket ->
                        socket.soTimeout = 3000
                        ConnectPairing.receive(socket.getInputStream(), socket.getOutputStream(), t, p.localKey,
                            { codes.add(it); tvApproves }, { savedTv = true; true })
                    }
                }
                val local = Socket(listener.inetAddress, listener.localPort).use { socket ->
                    socket.soTimeout = 3000
                    try {
                        ConnectPairing.initiate(socket.getInputStream(), socket.getOutputStream(), p, t.localKey,
                            { codes.add(it); phoneApproves }, { savedPhone = true; true })
                        true
                    } catch (_: PairingFailure) { false }
                }
                return Result(local, remote.get(3, TimeUnit.SECONDS), codes.toList(), savedTv, savedPhone)
            }
        } finally { worker.shutdownNow() }
    }

    @Test fun bothScreensMatchAndRememberOnlyAfterConsent() {
        val first = exchange()
        assertTrue(first.phone && first.tv && first.rememberedByTv && first.rememberedByPhone)
        assertEquals(2, first.codes.size)
        assertEquals(first.codes.first(), first.codes.last())
        assertTrue(first.codes.first().matches(Regex("[0-9A-F]{4}( [0-9A-F]{4}){2}")))
        assertNotEquals(first.codes.first(), exchange().codes.first())
        for (denied in listOf(exchange(phoneApproves = false), exchange(tvApproves = false))) {
            assertFalse(denied.tv || denied.phone || denied.rememberedByPhone || denied.rememberedByTv)
        }
    }

    @Test fun pinContinuityRequiresBothDevicesAndMatchingIdentity() {
        val pairedTv = tv.copy(approvedKeys = setOf(phone.localKey))
        val pairedPhone = phone.copy(approvedKeys = setOf(tv.localKey))
        assertTrue(exchange(pairedTv, pairedPhone).let { it.tv && it.phone && it.codes.isEmpty() })
        assertEquals(2, exchange(pairedTv, phone).codes.size)
        assertEquals(2, exchange(pairedTv.copy(localKey = "reinstalled"), pairedPhone).codes.size)
        for (other in listOf(phone.copy(subject = "other"), phone.copy(profile = "1"), phone.copy(issuer = "other"))) {
            val denied = exchange(pairedTv, other)
            assertFalse(denied.tv || denied.phone || denied.rememberedByPhone || denied.rememberedByTv)
            assertTrue(denied.codes.isEmpty())
        }
    }
}
