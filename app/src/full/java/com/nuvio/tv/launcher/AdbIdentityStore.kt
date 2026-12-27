package com.nuvio.tv.launcher

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import com.nuvio.tv.core.profile.ProfileCipher
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.AEADBadTagException
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.util.Date

internal data class AdbIdentity(val privateKey: PrivateKey, val certificate: X509Certificate)

// libadb uses the RSA key for both classic ADB and TLS. Wrap the software key with
// Android Keystore, scoped to the installation, never to a profile or a synced backup.
internal class AdbIdentityStore(
    private val cipher: ProfileCipher = ProfileCipher("reseq.adb.identity.v1")
) {
    private var cached: AdbIdentity? = null

    @Synchronized
    fun load(context: Context): AdbIdentity {
        cached?.let { return it }
        val file = AtomicFile(File(context.noBackupFilesDir, "adb-identity-v1"))
        val identity = try {
            decode(cipher.decrypt(INSTALLATION, file.readFully().decodeToString()))
        } catch (missing: FileNotFoundException) {
            if (file.baseFile.exists()) throw missing
            create(file)
        } catch (_: AEADBadTagException) {
            // The device lost its wrapping key. A new identity needs fresh TV consent.
            create(file)
        }
        cached = identity
        return identity
    }

    private fun create(file: AtomicFile): AdbIdentity {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val name = X500Name("CN=ReSeq ADB")
        val holder = JcaX509v3CertificateBuilder(
            name, BigInteger(128, SecureRandom()).setBit(127), Date(now - 86_400_000L),
            Date(now + 3650L * 86_400_000L), name, keys.public
        ).build(JcaContentSignerBuilder("SHA256withRSA").build(keys.private))
        val certificate = JcaX509CertificateConverter().getCertificate(holder)
        val value = Base64.encodeToString(keys.private.encoded, Base64.NO_WRAP) + "." +
            Base64.encodeToString(certificate.encoded, Base64.NO_WRAP)
        val encrypted = cipher.encrypt(INSTALLATION, value).encodeToByteArray()
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (failure: Throwable) {
            file.failWrite(output)
            throw failure
        }
        check(file.readFully().contentEquals(encrypted)) { "Could not save ADB identity" }
        return AdbIdentity(keys.private, certificate)
    }

    private fun decode(value: String): AdbIdentity {
        val (key, cert) = value.split('.', limit = 2)
        return AdbIdentity(
            KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(key, Base64.NO_WRAP))),
            CertificateFactory.getInstance("X.509")
                .generateCertificate(Base64.decode(cert, Base64.NO_WRAP).inputStream()) as X509Certificate
        )
    }

    private companion object { const val INSTALLATION = 0 }
}
