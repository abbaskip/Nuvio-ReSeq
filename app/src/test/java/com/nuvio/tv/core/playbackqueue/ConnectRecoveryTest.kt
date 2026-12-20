package com.nuvio.tv.core.playbackqueue

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ConnectRecoveryTest {
    private var clock = 0L
    private val started = mutableListOf<Any>()
    private val removed = mutableListOf<Any>()
    private val advert = ConnectAdvertisement(::Any, { started.add(it) }, { removed.add(it) }, { clock })

    @Test fun silentRegistrationIsRetiredAndLateCallbacksCannotReplaceItsSuccessor() {
        assertFalse(advert.tick())
        val stalled = started.single()
        clock = 11_999
        assertFalse(advert.tick())
        assertTrue(removed.isEmpty())
        clock++
        assertFalse(advert.tick())
        assertSame(stalled, removed.single())
        clock += 3_000
        assertFalse(advert.tick())
        assertEquals(2, started.size)
        val fresh = started.last()
        advert.ready(stalled)
        assertFalse(advert.tick())
        advert.ready(fresh)
        advert.failed(stalled)
        clock += 90_000
        assertTrue(advert.tick())
        assertEquals(2, started.size)
        advert.close()
        assertSame(fresh, removed.last())
    }

    @Test fun explicitFailureBacksOffAndCloseCancelsPendingRegistration() {
        advert.tick()
        advert.failed(started.single())
        clock += 2_999
        advert.tick()
        assertEquals(1, started.size)
        clock++
        advert.tick()
        advert.failed(started.last())
        clock += 5_999
        advert.tick()
        assertEquals(2, started.size)
        clock++
        advert.tick()
        val pending = started.last()
        advert.close()
        assertSame(pending, removed.single())
        advert.ready(pending)
        clock += 90_000
        assertFalse(advert.tick())
        assertEquals(3, started.size)
    }

    @Test fun synchronousRegistrationExceptionDoesNotTearDownReceiver() {
        var attempts = 0
        val broken = ConnectAdvertisement(::Any, { attempts++; error("NSD busy") }, {}, { clock })
        assertFalse(broken.tick())
        assertFalse(broken.tick())
        clock += 3_000
        assertFalse(broken.tick())
        assertEquals(2, attempts)
    }

    @Test fun receiverReusesItsPortAndFallsBackWhenBusy() {
        val loopback = InetAddress.getLoopbackAddress()
        val first = ServerSocket().use { it.bindReceiver(loopback, 0); it.localPort }
        ServerSocket().use { restarted ->
            restarted.bindReceiver(loopback, first)
            assertEquals(first, restarted.localPort)
            ServerSocket().use { other ->
                other.bindReceiver(loopback, first)
                assertNotEquals(first, other.localPort)
                assertEquals(loopback, other.inetAddress)
            }
        }
    }

    private val identity = ConnectIdentity("issuer", "account", "1", "mobile", setOf("a", "b"))
    private val bedroom = SavedTv(SavedTv.scopeOf(identity), "a", "Bedroom", "Bedroom", "192.168.1.109:42853")
    private val living = bedroom.copy(pin = "b", name = "Living", service = "Living", address = "192.168.1.121:35045")

    @Test fun historyMigratesSingleTvKeepsBothRoomsAndDropsRevokedOrOtherProfiles() {
        val migrated = rememberedTvs(identity, bedroom, emptyList())
        val both = rememberedTvs(identity, living, migrated)
        val moved = bedroom.copy(address = "192.168.1.110:42853")
        assertEquals(listOf(moved, living), rememberedTvs(identity, moved, both))
        assertEquals(listOf(living), rememberedTvs(identity.copy(approvedKeys = setOf("b")), null, both))
        assertTrue(rememberedTvs(identity.copy(profile = "2"), null, both).isEmpty())
        assertTrue(rememberedTvs(identity.copy(localKey = "replacement"), null, both).isEmpty())
    }

    @Test fun directAddressWorksWithoutDnsAndRetriesCanFindMovedTv() = runBlocking {
        val direct = ConnectLan.parse(bedroom.address)
        val moved = InetSocketAddress("192.168.1.110", 42853)
        assertEquals(direct, savedEndpoint(bedroom, 0, { true }) { error("must skip DNS") })
        assertEquals(moved, savedEndpoint(bedroom, 1, { true }) { moved })
        assertEquals(direct, savedEndpoint(bedroom, 1, { true }) { error("DNS unavailable") })
        assertEquals(direct, savedEndpoint(bedroom, 2, { true }) { moved })
        assertEquals(moved, savedEndpoint(bedroom, 0, { it == moved }) { moved })
        val outside = runCatching { savedEndpoint(bedroom, 0, { false }) { moved } }
        assertTrue(outside.exceptionOrNull() is java.io.IOException)
        val cancelled = runCatching { savedEndpoint(bedroom, 1, { true }) { throw CancellationException() } }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
    }
}
