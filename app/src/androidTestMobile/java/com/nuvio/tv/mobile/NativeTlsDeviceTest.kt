package com.nuvio.tv.mobile

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.core.playbackqueue.*
import java.net.InetAddress
import java.security.KeyStore
import java.security.PrivateKey
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeTlsDeviceTest {
    @Test fun twoIndependentAndroidKeystoreKeysAuthenticateWithoutExportingPrivateMaterial() {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val issuer = "https://device-fixture.invalid"
        val profile = UUID.randomUUID().toString()
        val aliases = listOf("test-receiver", "test-controller").map { ConnectKeys.alias(issuer, it, profile) }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val certs = aliases.map(ConnectKeys::localCertificate)
            val prints = certs.map(ConnectKeys::fingerprint)
            val contexts = aliases.mapIndexed { i, alias ->
                val key = store.getKey(alias, null) as PrivateKey
                assertNull(key.encoded)
                val proof = VerifiedDirectory(issuer, "fixture-account", profile, prints[i], prints.toSet(), prints.toSet(), 1, 1000, true)
                ConnectKeys.mutualTls(alias, certs[i], key, { proof }, { 2L })
            }
            (contexts[0].serverSocketFactory.createServerSocket(0, 1, InetAddress.getLoopbackAddress()) as SSLServerSocket).use { receiver ->
                receiver.needClientAuth = true
                receiver.soTimeout = 8000
                val seen = worker.submit<String> {
                    (receiver.accept() as SSLSocket).use { peer ->
                        peer.soTimeout = 8000
                        peer.startHandshake()
                        val fp = ConnectKeys.fingerprint(peer.session.peerCertificates.single() as java.security.cert.X509Certificate)
                        ConnectFrames.write(peer.outputStream, "verified")
                        fp
                    }
                }
                (contexts[1].socketFactory.createSocket(InetAddress.getLoopbackAddress(), receiver.localPort) as SSLSocket).use { phone ->
                    phone.soTimeout = 8000
                    phone.startHandshake()
                    assertEquals(prints[0], ConnectKeys.fingerprint(phone.session.peerCertificates.single() as java.security.cert.X509Certificate))
                    assertEquals("verified", ConnectFrames.read(phone.inputStream))
                }
                assertEquals(prints[1], seen.get(8, TimeUnit.SECONDS))
            }
        } finally {
            worker.shutdownNow()
            aliases.forEach(store::deleteEntry)
        }
    }
}
