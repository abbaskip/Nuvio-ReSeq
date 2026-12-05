package com.nuvio.tv.mobile

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.nuvio.tv.core.playbackqueue.NativeReceiver
import com.nuvio.tv.ui.components.ConnectViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class MobileConnectDiscoveryTest {
    @get:Rule val compose = createAndroidComposeRule<MobileActivity>()

    @Test fun alreadyAdvertisedTvIsDiscovered() = verifyDiscovery(tvFirst = true)

    @Test fun tvStartingAfterPickerOpensIsDiscovered() = verifyDiscovery(tvFirst = false)

    private fun verifyDiscovery(tvFirst: Boolean) {
        val controller = compose.runOnIdle {
            ViewModelProvider(compose.activity)[ConnectViewModel::class.java].controller
        }
        val nsd = compose.activity.getSystemService(NsdManager::class.java)
        val service = NsdServiceInfo().apply {
            serviceName = "ReSeq test " + UUID.randomUUID()
            serviceType = NativeReceiver.SERVICE
            port = 12345
        }
        val name = CompletableDeferred<String>()
        val advert = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) { name.complete(info.serviceName) }
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {
                name.completeExceptionally(AssertionError("NSD registration failed ($code)"))
            }
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
        }
        try {
            if (!tvFirst) controller.discover()
            nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, advert)
            runBlocking {
                withTimeout(20_000) {
                    val registeredName = name.await()
                    if (tvFirst) controller.discover()
                    controller.devices.first { devices -> devices.any { it.service.serviceName == registeredName } }
                }
            }
        } finally {
            controller.stopDiscovery()
            runCatching { nsd.unregisterService(advert) }
        }
    }
}
