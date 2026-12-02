package com.nuvio.tv.core.playbackqueue

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

@RunWith(AndroidJUnit4::class)
class NativeConnectPairingDeviceTest {
    @Test fun pairThenReconnectAndEnqueueWhileTheSameMoviePlays() {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val namespace = UUID.randomUUID().toString()
        val aliases = listOf("TV-$namespace", "phone-$namespace").map { ConnectKeys.alias("fixture", it, "1") }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val certs = aliases.map(ConnectKeys::localCertificate)
            val keys = certs.map(ConnectKeys::fingerprint)
            val identities = keys.map { ConnectIdentity("fixture", "account", "1", it, emptySet()) }.toMutableList()
            val peers = java.util.concurrent.CopyOnWriteArrayList<String>()
            val first = QueueAction(QueueMedia("movie", "tt1", "tt1", "Playing"))
            val second = QueueAction(QueueMedia("movie", "tt2", "tt2", "Queued"))
            var queue = PlaybackQueue().playNow(first, "original").started("original", first.media)
            val destination = ConnectDestination({ queue }, { change -> change(queue).also { queue = it } },
                { identities[0] }, { 1L }, object : RemotePlayer {
                    override fun stop(instance: String): Boolean = error("Unexpected Stop")
                    override fun setPaused(instance: String, paused: Boolean): Boolean = error("Unexpected Pause")
                    override fun seek(instance: String, positionMs: Long): Boolean = error("Unexpected Seek")
                })
            repeat(2) { attempt ->
                val contexts = aliases.mapIndexed { i, alias ->
                    ConnectKeys.pairingTls(alias, certs[i], store.getKey(alias, null) as PrivateKey) { identities[i] }
                }
                (contexts[0].serverSocketFactory.createServerSocket(0, 1, InetAddress.getLoopbackAddress()) as SSLServerSocket).use { listener ->
                    listener.needClientAuth = true
                    val served = worker.submit<Boolean> {
                        (listener.accept() as SSLSocket).use { tls ->
                            tls.soTimeout = 8000
                            tls.startHandshake()
                            val peer = ConnectKeys.fingerprint(tls.session.peerCertificates.single() as X509Certificate)
                            check(ConnectPairing.receive(tls.inputStream, tls.outputStream, identities[0], peer,
                                { peers.add(it); true }, { identities[0] = identities[0].copy(approvedKeys = setOf(peer)); true }))
                            val attach = destination.attach(peer, CONNECT_MAJOR)
                            ConnectFrames.write(tls.outputStream, ConnectFrames.json.encodeToString(attach))
                            if (attempt == 1) {
                                val command = ConnectFrames.json.decodeFromString<RemoteCommand>(ConnectFrames.read(tls.inputStream))
                                check(destination.command(peer, command).result == "applied")
                            }
                            destination.disconnect(requireNotNull(attach.session))
                            true
                        }
                    }
                    (contexts[1].socketFactory.createSocket(listener.inetAddress, listener.localPort) as SSLSocket).use { tls ->
                        tls.soTimeout = 8000
                        tls.startHandshake()
                        val peer = ConnectKeys.fingerprint(tls.session.peerCertificates.single() as X509Certificate)
                        ConnectPairing.initiate(tls.inputStream, tls.outputStream, identities[1], peer,
                            { peers.add(it); true }, { identities[1] = identities[1].copy(approvedKeys = setOf(peer)); true })
                        val reply = ConnectFrames.json.decodeFromString<RemoteReply>(ConnectFrames.read(tls.inputStream))
                        assertEquals("original", reply.snapshot?.instance)
                        if (attempt == 1) ConnectFrames.write(tls.outputStream, ConnectFrames.json.encodeToString(
                            RemoteCommand(session = requireNotNull(reply.session), epoch = requireNotNull(reply.snapshot).epoch,
                                id = UUID.randomUUID().toString(), operation = RemoteOperation.ENQUEUE, action = second)))
                    }
                    assertTrue(served.get(8, TimeUnit.SECONDS))
                    assertEquals(2, peers.size)
                    assertEquals(keys.toSet(), peers.toSet())
                }
            }
            assertEquals("original", queue.current?.instance)
            assertEquals(second, queue.entries.single().action)
        } finally { worker.shutdownNow(); aliases.forEach(store::deleteEntry) }
    }
}
