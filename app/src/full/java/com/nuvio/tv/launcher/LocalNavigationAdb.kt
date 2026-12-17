package com.nuvio.tv.launcher

import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.IOException
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.util.Date
import java.util.concurrent.TimeUnit

internal object LocalNavigationAdb {
    private const val LOOPBACK = "127.0.0.1"
    const val NETWORK_PORT = 5555
    private const val PACKAGE = "io.github.abbaskip.nuvioreseq"
    private const val OP = "ACCESS_RESTRICTED_SETTINGS"
    private const val SERVICE = "$PACKAGE/com.nuvio.tv.launcher.TvKeys"

    enum class Result { Enabled, PermissionAllowed }

    // ADB's TLS library caches its SSL context in this process. Keep the same temporary
    // identity for pairing and retries, and never store its private key on disk.
    private val identity by lazy {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val name = X500Name("CN=ReSeq TV")
        val certificate = JcaX509v3CertificateBuilder(
            name, BigInteger(128, SecureRandom()).setBit(127), Date(now - 86_400_000),
            Date(now + 86_400_000), name, keys.public
        ).build(JcaContentSignerBuilder("SHA256withRSA").build(keys.private))
        keys.private to JcaX509CertificateConverter().getCertificate(certificate)
    }

    fun enable(packageName: String, port: Int, pairingPort: Int?, code: String?): Result {
        require(packageName == PACKAGE && port in 1..65535)
        require(pairingPort == null || pairingPort in 1..65535 && code?.matches(Regex("[0-9]{6}")) == true)
        val adb = object : AbsAdbConnectionManager() {
            override fun getPrivateKey() = identity.first
            override fun getCertificate() = identity.second
            override fun getDeviceName() = "ReSeq-TV"
        }
        adb.setApi(Build.VERSION.SDK_INT)
        adb.setTimeout(45, TimeUnit.SECONDS)
        try {
            if (pairingPort != null && code != null && !adb.pair(LOOPBACK, pairingPort, code)) {
                throw IOException("Pairing failed")
            }
            if (!adb.connect(LOOPBACK, port)) throw IOException("Connection failed")
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            return adb.openStream("shell:$enableCommand").use { stream ->
                val result = stream.openInputStream().bufferedReader().useLines { lines ->
                    lines.map(String::trim).firstOrNull { it.startsWith("RESEQ_") }
                }
                when (result) {
                    "RESEQ_ENABLED" -> Result.Enabled
                    "RESEQ_ALLOWED" -> Result.PermissionAllowed
                    "RESEQ_MANAGED" -> throw ManagedTvException()
                    else -> throw IOException("Android did not confirm the permission change")
                }
            }
        } finally {
            adb.disconnect()
        }
    }

    private val enableCommand = """
        user=${'$'}(am get-current-user)
        case "${'$'}user" in ''|*[!0-9]*) echo RESEQ_DENIED; exit;; esac
        if [ "${'$'}(dpm list-owners)" != 'no owners' ]; then echo RESEQ_MANAGED; exit; fi
        if ! cmd appops set --user "${'$'}user" $PACKAGE $OP allow ||
            ! cmd appops get --user "${'$'}user" $PACKAGE $OP | grep -q '^$OP: allow'; then
            echo RESEQ_DENIED; exit
        fi
        services=${'$'}(settings --user "${'$'}user" get secure enabled_accessibility_services) || { echo RESEQ_ALLOWED; exit; }
        case "${'$'}services" in
            ''|null) updated='$SERVICE';;
            *) case ":${'$'}services:" in
                *':$SERVICE:'*) updated="${'$'}services";;
                *) updated="${'$'}services:$SERVICE";;
            esac;;
        esac
        if { [ "${'$'}updated" = "${'$'}services" ] ||
             settings --user "${'$'}user" put secure enabled_accessibility_services "${'$'}updated"; } &&
            settings --user "${'$'}user" put secure accessibility_enabled 1 &&
            [ "${'$'}(settings --user "${'$'}user" get secure accessibility_enabled)" = 1 ]; then
            saved=${'$'}(settings --user "${'$'}user" get secure enabled_accessibility_services)
            case ":${'$'}saved:" in *':$SERVICE:'*) echo RESEQ_ENABLED; exit;; esac
        fi
        echo RESEQ_ALLOWED
    """.trimIndent()

    class ManagedTvException : IOException()
}
