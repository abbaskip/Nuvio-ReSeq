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
        phoneApproves: Boolean = true, attempt: ConnectAttempt? = null): Result {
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
                            { peers.add(it); attempt?.canApprove(it) ?: phoneApproves }, { savedPhone = true; true })
                        true
                    } catch (_: PairingFailure) { false }
                }
                return Result(local, remote.get(3, TimeUnit.SECONDS), peers.toList(), savedTv, savedPhone)
            }
        } finally { worker.shutdownNow() }
    }

    @Test fun tvForgotPhoneButPhoneStillHasTheRightPin() {
        val pairedPhone = phone.copy(approvedKeys = setOf(tv.localKey, "bedroom", "outside", "pool"))
        // The previous reconnect path answered false for every saved pin, even after a tap.
        val old = exchange(tv, pairedPhone, tvApproves = true, phoneApproves = false)
        assertFalse(old.phone || old.tv || old.rememberedByTv)
        val automatic = ConnectAttempt(false, tv.localKey)
        val quiet = exchange(tv, pairedPhone, attempt = automatic)
        assertFalse(quiet.phone || quiet.tv)
        assertEquals(listOf(tv.localKey), quiet.peers) // Only the phone was asked.
        val tap = ConnectAttempt(true, tv.localKey)
        val repaired = exchange(tv, pairedPhone, attempt = tap)
        assertTrue(repaired.phone && repaired.tv && repaired.rememberedByTv && repaired.rememberedByPhone)
        tap.paired(tv.localKey)
        assertFalse(tap.canApprove(tv.localKey))
        val next = exchange(tv.copy(approvedKeys = setOf(phone.localKey)), pairedPhone, attempt = automatic)
        assertTrue(next.phone && next.tv && next.peers.isEmpty())
    }

    @Test fun retriesStayPinnedAndAnExplicitTapCannotApproveAChangedIdentity() {
        val saved = ConnectAttempt(true, tv.localKey)
        assertFalse(saved.canApprove("another-tv"))
        assertThrows(PairingFailure::class.java) { saved.verify("another-tv") }
        val manual = ConnectAttempt(true, null)
        assertTrue(manual.canApprove(tv.localKey))
        manual.paired(tv.localKey)
        assertTrue(manual.paired)
        assertFalse(manual.canApprove(tv.localKey))
        assertThrows(PairingFailure::class.java) { manual.verify("another-tv") }
        assertFalse(exchange(tv, phone, tvApproves = false, attempt = ConnectAttempt(true, null)).phone)
    }

    @Test fun errorsAfterApprovalAreDistinctFromNetworkAndConsentFailures() {
        val closed = java.io.EOFException()
        assertNotEquals(connectFailure(ConnectStep.ADDRESS, closed), connectFailure(ConnectStep.SESSION, closed))
        assertTrue(connectFailure(ConnectStep.SESSION, closed).contains("Pairing succeeded"))
        assertTrue(connectFailure(ConnectStep.SAVE, closed).contains("save"))
        assertEquals("Session refused", connectFailure(ConnectStep.SESSION, PairingFailure("Session refused")))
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
