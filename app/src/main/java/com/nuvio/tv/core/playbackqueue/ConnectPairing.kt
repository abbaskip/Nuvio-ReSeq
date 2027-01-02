package com.nuvio.tv.core.playbackqueue

import kotlinx.serialization.Serializable
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

internal const val CONNECT_MAJOR = 3
internal const val PAIRING_TIMEOUT_MS = 90_000

@Serializable
private data class PairHello(val major: Int, val nonce: String, val scope: String, val remembered: Boolean)
@Serializable
private data class PairChallenge(val result: String, val nonce: String = "", val scope: String = "", val confirm: Boolean = true)
@Serializable
private data class PairConsent(val approved: Boolean)
internal class PairingFailure(message: String) : java.io.IOException(message)

/** The channel already proves possession of both TLS keys. Only pairing frames are allowed here. */
internal object ConnectPairing {
    fun digest(vararg parts: String): String = MessageDigest.getInstance("SHA-256").digest(
        parts.joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8)
    ).joinToString("") { "%02x".format(it) }

    private fun validNonce(value: String) = runCatching { UUID.fromString(value).toString() }.getOrNull() == value
    private fun fresh() = UUID.randomUUID().toString()
    private fun eligibility(d: ConnectIdentity, role: String, phone: String, tv: String, a: String, b: String = "") =
        digest("reseq-connect-v3", role, d.issuer, d.email, d.subject, d.profile, phone, tv, a, b)

    private inline fun <reified T> read(input: InputStream): T = ConnectFrames.json.decodeFromString(ConnectFrames.read(input))
    private inline fun <reified T> write(output: OutputStream, value: T) =
        ConnectFrames.write(output, ConnectFrames.json.encodeToString(value))

    fun receive(input: InputStream, output: OutputStream, d: ConnectIdentity, phone: String,
        approve: (String) -> Boolean, remember: () -> Boolean): Boolean {
        val hello = read<PairHello>(input)
        if (hello.major != CONNECT_MAJOR || !validNonce(hello.nonce) || phone == d.localKey ||
            hello.scope != eligibility(d, "phone", phone, d.localKey, hello.nonce)) {
            write(output, PairChallenge("ineligible"))
            return false
        }
        val nonce = fresh()
        val proof = eligibility(d, "tv", phone, d.localKey, hello.nonce, nonce)
        val confirm = !hello.remembered || !d.permits(phone)
        write(output, PairChallenge("eligible", nonce, proof, confirm))
        // Automatic reconnects cannot consent to a new pairing. Read the phone's
        // decision before opening a TV prompt that could never succeed.
        val other = read<PairConsent>(input)
        val accepted = other.approved && (!confirm || approve(phone)) && remember()
        write(output, PairConsent(accepted))
        return accepted
    }

    fun initiate(input: InputStream, output: OutputStream, d: ConnectIdentity, tv: String,
        approve: (String) -> Boolean, remember: () -> Boolean) {
        val nonce = fresh()
        val known = d.permits(tv)
        write(output, PairHello(CONNECT_MAJOR, nonce, eligibility(d, "phone", d.localKey, tv, nonce), known))
        val reply = read<PairChallenge>(input)
        if (reply.result != "eligible") throw PairingFailure("Use the same signed-in account and unlocked profile on both devices, and check both app versions.")
        val proof = eligibility(d, "tv", d.localKey, tv, nonce, reply.nonce)
        require(validNonce(reply.nonce) && tv != d.localKey && reply.scope == proof && (known || reply.confirm))
        val accepted = !reply.confirm || approve(tv)
        write(output, PairConsent(accepted))
        if (!read<PairConsent>(input).approved || !accepted)
            throw PairingFailure("Pairing was declined or expired. Select the TV to try again.")
        if (!remember()) throw PairingFailure("TV approved. Could not save the pairing on this phone. Check the active profile.")
    }
}
