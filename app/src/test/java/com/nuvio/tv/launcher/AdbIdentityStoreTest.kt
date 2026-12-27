package com.nuvio.tv.launcher

import android.app.Application
import android.util.Base64
import com.nuvio.tv.core.profile.ProfileCipher
import io.mockk.every
import io.mockk.spyk
import java.io.File
import java.security.Signature
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class AdbIdentityStoreTest {
    // Robolectric has no Android Keystore. Substitute just the wrapping key.
    private fun store(key: SecretKey): AdbIdentityStore {
        val cipher = spyk(ProfileCipher("test.adb"))
        every { cipher["secretKey"]() } returns key
        return AdbIdentityStore(cipher)
    }

    @Test fun freshProcessLoadsSameEncryptedIdentityAndCanSign() {
        val app = RuntimeEnvironment.getApplication()
        val key = KeyGenerator.getInstance("AES").generateKey()
        val first = store(key)
        val original = first.load(app)
        assertSame(original, first.load(app))
        val saved = File(app.noBackupFilesDir, "adb-identity-v1").readText()
        assertFalse(saved.contains(Base64.encodeToString(original.privateKey.encoded, Base64.NO_WRAP)))
        val restored = store(key).load(app)
        assertArrayEquals(original.certificate.encoded, restored.certificate.encoded)
        restored.certificate.checkValidity(java.util.Date(System.currentTimeMillis() + 365L * 86_400_000L))
        val signature = Signature.getInstance("SHA256withRSA")
        val message = "reconnect".encodeToByteArray()
        signature.initSign(restored.privateKey)
        signature.update(message)
        val signed = signature.sign()
        signature.initVerify(original.certificate.publicKey)
        signature.update(message)
        assertTrue(signature.verify(signed))
    }

    @Test fun lostWrappingKeyRequiresNewApprovalOnlyOnce() {
        val app = RuntimeEnvironment.getApplication()
        val generator = KeyGenerator.getInstance("AES")
        val old = store(generator.generateKey()).load(app)
        val replacement = generator.generateKey()
        val new = store(replacement).load(app)
        assertNotEquals(old.certificate.publicKey, new.certificate.publicKey)
        assertEquals(new.certificate, store(replacement).load(app).certificate)
    }

    @Test fun wirelessReconnectAcceptsBothFieldsBlankButNeverPartialPairingDetails() {
        assertTrue(LocalNavigationAdb.validPairing(44000, "", ""))
        assertTrue(LocalNavigationAdb.validPairing(44000, "44321", "012345"))
        assertFalse(LocalNavigationAdb.validPairing(44000, "44000", "012345"))
        assertFalse(LocalNavigationAdb.validPairing(44000, "44321", ""))
        assertFalse(LocalNavigationAdb.validPairing(44000, "", "012345"))
        assertFalse(LocalNavigationAdb.validPairing(44000, "44321", "12345"))
    }
}
