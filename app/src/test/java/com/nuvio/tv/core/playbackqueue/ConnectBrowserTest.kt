package com.nuvio.tv.core.playbackqueue

import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import io.mockk.*
import java.io.Closeable
import org.junit.Assert.*
import org.junit.Test

class ConnectBrowserTest {
    private val nsd = mockk<NsdManager>(relaxed = true)
    private val scans = mutableListOf<NsdManager.DiscoveryListener>()
    private var clock = 0L
    private var network: Network? = mockk()
    private var locks = 0
    private val browser = ConnectBrowser(nsd, { network }, { locks++; Closeable { locks-- } }, { clock }) {}
    private val type = "_nuvio-rc._tcp."
    private val advertised = mutableMapOf<String, NsdServiceInfo>()
    private fun tv(name: String): NsdServiceInfo = mockk {
        every { serviceName } returns name
        every { serviceType } returns type
    }

    init {
        every { nsd.discoverServices(NativeReceiver.SERVICE, NsdManager.PROTOCOL_DNS_SD, capture(scans)) } answers {
            scans.last().onDiscoveryStarted(type)
            advertised.values.forEach(scans.last()::onServiceFound)
        }
    }

    @Test fun tvAlreadyAdvertisingWhenPhoneOpensIsListed() {
        advertised["TV"] = tv("TV")
        browser.start()
        assertEquals(listOf("TV"), browser.devices.value.map { it.label })
        browser.close()
        assertEquals(0, locks)
    }

    @Test fun singleTvReturnedWithoutTypeUsesTheSpecificQueryForResolution() {
        val onlyTv = mockk<NsdServiceInfo>(relaxed = true) {
            every { serviceName } returns "Only TV"
            every { serviceType } returns ""
        }
        browser.start()
        val scan = scans.single()
        scan.onServiceFound(onlyTv)
        assertSame(onlyTv, browser.devices.value.single().service)
        verify { onlyTv.serviceType = NativeReceiver.SERVICE }
        scan.onServiceLost(onlyTv)
        assertTrue(browser.devices.value.isEmpty())
        browser.close()
    }

    @Test fun phoneFirstFindsTvWithoutReopeningAndRecoversMissedSecondTv() {
        browser.start()
        val first = scans.single()
        advertised["First"] = tv("First")
        first.onServiceFound(advertised.getValue("First"))
        // The second TV came online but its announcement was missed.
        advertised["Second"] = tv("Second")
        clock += 45_000
        browser.tick()
        assertEquals(listOf("First"), browser.devices.value.map { it.label })
        first.onDiscoveryStopped(type)
        first.onServiceLost(advertised.getValue("First"))
        assertEquals(listOf("First", "Second"), browser.devices.value.map { it.label })
        assertEquals(2, scans.size)
        browser.close()
    }

    @Test fun missedAnnounceOnEmptyPickerAndMissingStopAcknowledgementRecover() {
        browser.start()
        advertised["Late"] = tv("Late")
        clock += 15_000
        browser.tick()
        clock += 3_000
        browser.tick()
        assertEquals("Late", browser.devices.value.single().label)
        scans.first().onDiscoveryStopped(type)
        assertEquals(2, scans.size)
        browser.close()
    }

    @Test fun switchWifiDropsOldNetworkRowsAndCloseIgnoresLateStop() {
        advertised["Old"] = tv("Old")
        browser.start()
        val old = scans.single()
        network = mockk()
        advertised.clear()
        advertised["New"] = tv("New")
        browser.tick()
        assertTrue(browser.devices.value.isEmpty())
        old.onDiscoveryStopped(type)
        assertEquals("New", browser.devices.value.single().label)
        assertEquals(1, locks)
        clock += 45_000
        browser.tick()
        val last = scans.last()
        browser.close()
        last.onDiscoveryStopped(type)
        browser.tick()
        assertEquals(2, scans.size)
        assertEquals(0, locks)
    }
}
