package com.nuvio.tv.core.playbackqueue

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.Closeable
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.*

internal object ConnectKeys {
    private const val TLS_KEY_PREFIX = "reseq-connect-v2-"
    private const val LEGACY_KEY_PREFIX = "reseq-connect-v1-"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    fun alias(issuer: String, subject: String, profile: String): String {
        val value = listOf(issuer, subject, profile).joinToString("") { "${it.length}:$it" }
        return TLS_KEY_PREFIX + MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    @Synchronized fun localCertificate(alias: String): X509Certificate {
        require(alias.startsWith(TLS_KEY_PREFIX))
        val keys = store()
        val existing = keys.getCertificate(alias) as? X509Certificate
        if (existing != null && runCatching { existing.checkValidity() }.isSuccess) return existing
        if (existing != null) keys.deleteEntry(alias)
        val now = System.currentTimeMillis()
        run {
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            generator.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                // Some 32-bit Android TLS providers wrap the default 2048 expiry into 1911.
                .setCertificateNotBefore(java.util.Date(now - 86_400_000L))
                .setCertificateNotAfter(java.util.Date(now + 5L * 365 * 86_400_000L))
                // Conscrypt signs the already-hashed TLS transcript with the non-exportable key.
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE).build())
            generator.generateKeyPair()
        }
        return keys.getCertificate(alias) as X509Certificate
    }
    @Synchronized fun forget() {
        val keys = store()
        keys.aliases().toList()
            .filter { it.startsWith(TLS_KEY_PREFIX) || it.startsWith(LEGACY_KEY_PREFIX) }
            .forEach(keys::deleteEntry)
    }

    fun fingerprint(cert: X509Certificate) = MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
        .joinToString("") { "%02x".format(it) }

    fun pairingTls(directory: () -> ConnectIdentity?): SSLContext {
        val initial = requireNotNull(directory())
        val localAlias = alias(initial.issuer, initial.subject, initial.profile)
        val cert = localCertificate(localAlias)
        val key = store().getKey(localAlias, null) as PrivateKey
        return pairingTls(localAlias, cert, key, directory)
    }

    internal fun pairingTls(localAlias: String, cert: X509Certificate, key: PrivateKey,
        directory: () -> ConnectIdentity?): SSLContext {
        val initialScope = requireNotNull(directory())
        val own = fingerprint(cert)
        val km = object : X509ExtendedKeyManager() {
            override fun getPrivateKey(alias: String?) = key.takeIf { alias == localAlias }
            override fun getCertificateChain(alias: String?) = arrayOf(cert).takeIf { alias == localAlias }
            override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = arrayOf(localAlias).takeIf { type == "EC" }
            override fun getServerAliases(type: String?, issuers: Array<out Principal>?) = getClientAliases(type, issuers)
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: java.net.Socket?) =
                localAlias.takeIf { types?.contains("EC") == true }
            override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: java.net.Socket?) = localAlias.takeIf { type == "EC" }
            override fun chooseEngineClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) =
                chooseClientAlias(types, issuers, null)
            override fun chooseEngineServerAlias(type: String?, issuers: Array<out Principal>?, engine: SSLEngine?) =
                chooseServerAlias(type, issuers, null)
        }
        val tm = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            private fun check(chain: Array<out X509Certificate>?) {
                val peer = chain?.singleOrNull() ?: throw CertificateException("Unverified device")
                peer.checkValidity()
                val proof = directory() ?: throw CertificateException("Verification unavailable")
                // TLS proves possession here. ConnectPairing authorizes keys before any control traffic.
                if (!initialScope.sameScope(proof) || proof.localKey != own || peer.publicKey.algorithm != "EC" ||
                    fingerprint(peer) == own) throw CertificateException("Ineligible pairing key")
            }
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
        }
        return SSLContext.getInstance("TLS").apply { init(arrayOf(km), arrayOf(tm), null) }
    }
}

/** Foreground owner closes this registration, listener and all clients together. */
internal class NativeReceiver private constructor(
    private val nsd: NsdManager, private val socket: SSLServerSocket, private val destination: ConnectDestination, private val lan: ConnectLan,
    private val enrollment: ConnectEnrollment, private val appContext: Context, name: String,
) : Closeable {
    val address: String get() = lan.displayAddress(socket.localPort)
    fun available(): Boolean {
        val current = ConnectLan.current(appContext)
        return !closed.get() && current?.network == lan.network && current.address == lan.address
    }
    private val observers = ConcurrentHashMap<String, () -> Unit>()
    fun publish() { observers.values.forEach { it() } }
    private val peers = ConcurrentHashMap.newKeySet<SSLSocket>()
    private val workers = Executors.newFixedThreadPool(5)
    private val slots = Semaphore(4)
    private val notifications = Executors.newFixedThreadPool(4)
    private val closed = AtomicBoolean()
    private val multicast = connectMulticastLock(appContext)
    private inner class Advert : NsdManager.RegistrationListener {
        override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) = advertisement.failed(this)
        override fun onServiceRegistered(info: NsdServiceInfo) = advertisement.ready(this)
        override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
        override fun onServiceUnregistered(info: NsdServiceInfo) = advertisement.failed(this)
    }
    private val advertisement: ConnectAdvertisement<Advert> = ConnectAdvertisement(
        listener = { Advert() },
        register = { listener ->
            nsd.registerService(NsdServiceInfo().apply {
                serviceName = connectServiceName(name)
                serviceType = SERVICE
                if (android.os.Build.VERSION.SDK_INT >= 33) network = lan.network
                port = socket.localPort
                setAttribute("v", CONNECT_MAJOR.toString())
                setAttribute("endpoint", lan.displayAddress(socket.localPort))
            }, NsdManager.PROTOCOL_DNS_SD, listener)
        },
        unregister = { nsd.unregisterService(it) },
        now = android.os.SystemClock::elapsedRealtime,
    )

    fun ensureAdvertised() = advertisement.tick()

    private fun listen() {
        workers.execute {
            try {
                while (!closed.get()) {
                    val peer = socket.accept() as SSLSocket
                    if (!lan.contains(peer.inetAddress) || !slots.tryAcquire()) { peer.close(); continue }
                    peers.add(peer)
                    if (closed.get()) { peer.close(); break }
                    workers.execute {
                        try { peer.use { handle(it) } } catch (_: Exception) { /* A disconnected peer owns no playback. */ }
                        finally { peers.remove(peer); slots.release() }
                    }
                }
            } catch (_: Exception) { close() }
        }
    }

    private fun handle(peer: SSLSocket) {
        peer.soTimeout = 5000
        peer.startHandshake()
        val fingerprint = ConnectKeys.fingerprint(peer.session.peerCertificates.single() as X509Certificate)
        val input = peer.inputStream
        val output = peer.outputStream
        val identity = enrollment.current() ?: return
        peer.soTimeout = PAIRING_TIMEOUT_MS + 5_000
        if (!ConnectPairing.receive(input, output, identity, fingerprint,
                { peerKey -> enrollment.confirm(identity, peerKey) }, { enrollment.remember(identity, fingerprint) })) return
        if (!identity.sameScope(enrollment.current())) return
        val reply = destination.attach(fingerprint, CONNECT_MAJOR)
        val session = reply.session
        try {
            fun send(r: RemoteReply) = synchronized(output) {
                ConnectFrames.write(output, ConnectFrames.json.encodeToString(RemoteReply.serializer(), r))
            }
            send(reply)
            if (session == null) return
            val queued = AtomicBoolean()
            val dirty = AtomicBoolean()
            observers[session] = {
                dirty.set(true)
                if (queued.compareAndSet(false, true)) notifications.execute {
                    try {
                        do {
                            dirty.set(false)
                            val next = synchronized(output) { destination.observe(session, fingerprint).also(::send) }
                            if (next.result == "denied") { peer.close(); break }
                            queued.set(false)
                        } while (dirty.get() && queued.compareAndSet(false, true))
                    } catch (_: Exception) { runCatching { peer.close() } }
                }
            }
            observers[session]?.invoke()
            peer.soTimeout = 30_000
            while (!closed.get()) {
                val command = ConnectFrames.json.decodeFromString<RemoteCommand>(ConnectFrames.read(input))
                if (command.session != session) break
                val result = synchronized(output) { destination.command(fingerprint, command).also(::send) }
                if (result.result == "denied") break
            }
        } finally { if (session != null) { observers.remove(session); destination.disconnect(session) } }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        advertisement.close()
        multicast?.close()
        runCatching { socket.close() }
        peers.forEach { runCatching { it.close() } }
        workers.shutdownNow()
        notifications.shutdownNow()
    }

    companion object {
        const val SERVICE = "_nuvio-rc._tcp"
        fun foreground(context: Context, name: String, enrollment: ConnectEnrollment, destination: ConnectDestination): NativeReceiver? {
            if (enrollment.current() == null) return null
            val lan = ConnectLan.current(context) ?: return null
            val tls = ConnectKeys.pairingTls(enrollment::current)
            val server = tls.serverSocketFactory.createServerSocket() as SSLServerSocket
            try {
                server.enabledProtocols = server.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
                server.needClientAuth = true
                val prefs = context.getSharedPreferences("connect_receiver", Context.MODE_PRIVATE)
                server.bindReceiver(lan.address, prefs.getInt("port", 0))
                prefs.edit().putInt("port", server.localPort).apply()
                return NativeReceiver(context.getSystemService(NsdManager::class.java), server, destination, lan, enrollment, context, name).also { it.listen() }
            } catch (e: Exception) { server.close(); throw e }
        }
    }
}
