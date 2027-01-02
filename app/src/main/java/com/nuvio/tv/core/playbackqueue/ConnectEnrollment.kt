package com.nuvio.tv.core.playbackqueue

import android.content.Context
import android.util.AtomicFile
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.domain.model.AuthState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

internal data class PairPrompt(val peerKey: String, val decision: CompletableDeferred<Boolean> = CompletableDeferred())

@Singleton
class ConnectEnrollment @Inject constructor(@ApplicationContext context: Context, private val queues: PlaybackQueueRepository,
    private val auth: com.nuvio.tv.core.auth.AuthManager, locks: ProfileLockStateDataStore) {
    private val approvals = AtomicFile(File(context.noBackupFilesDir, "connect-paired-v2.json"))
    private val lock = Mutex()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pinStates = locks.pinEnabled.stateIn(io, SharingStarted.Eagerly, null)
    private val surface = MutableStateFlow<Int?>(null)
    private val backgroundOwner = MutableStateFlow<QueueScope?>(null)
    private data class Unlock(val issuer: String, val account: String, val profile: Int)
    private val unlocked = MutableStateFlow<Unlock?>(null)
    private val proof = MutableStateFlow<ConnectIdentity?>(null)
    private val pending = MutableStateFlow<PairPrompt?>(null)
    internal val approvalRequest = pending.asStateFlow()
    private val queueOwner = queues.state.map { it?.owner }.distinctUntilChanged()
    private val accountChanges = combine(queueOwner, auth.authState) { _, _ -> Unit }
    internal val eligibility = combine(accountChanges, pinStates, surface, unlocked, backgroundOwner) { _, _, _, _, _ ->
        eligibleOwner()
    }.stateIn(io, SharingStarted.Eagerly, null)

    // Restart the TV listener on login, even when the profile number hasn't changed.
    // Collect fresh state on resume rather than relying on the last cached eligibility.
    internal suspend fun collectReceiverOwners(serve: suspend (QueueScope?) -> Unit) {
        auth.authState.collectLatest { account ->
            if (account !is AuthState.FullAccount) {
                serve(null)
                return@collectLatest
            }
            combine(queueOwner, pinStates, surface, unlocked, backgroundOwner) { queued, _, _, _, _ ->
                // The signed-out queue can still be visible while startup sync switches accounts.
                // Use the emitted queue here. The listener revalidates the live owner on each
                // attempt, so a transient lookup failure during sync can retry without a new event.
                queued?.takeIf { it.account == account.userId && eligibleOwner(it) != null }
            }.distinctUntilChanged().collectLatest { owner ->
                if (owner != null) {
                    serve(owner)
                } else {
                    // A failed queue open leaves no state change to wake this collector. Retry
                    // only for a live, unlocked owner and let the queue emission start serving.
                    while (currentCoroutineContext().isActive) {
                        serve(null)
                        delay(3_000)
                        recoverReceiverQueue()
                    }
                }
            }
        }
    }

    internal fun receiverWaitMessage(): String = when (auth.authState.value) {
        AuthState.Loading -> "Checking your account…"
        AuthState.SignedOut -> "Sign in to pair a phone."
        is AuthState.FullAccount -> when {
            pinStates.value == null -> "Checking the active profile…"
            unlockedProfile() == null && backgroundOwner.value == null -> "Open an unlocked profile to pair a phone."
            else -> "Waiting for the active profile’s playback queue. Retrying…"
        }
    }

    internal suspend fun recoverReceiverQueue() {
        val account = auth.authState.value as? AuthState.FullAccount ?: return
        val live = eligibleOwner() ?: return
        if (live.account != account.userId || queues.state.value?.owner == live) return
        try {
            // update rechecks the owner under the queue lock and preserves the saved queue.
            queues.update(live) { it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Storage may still be unavailable. Leave the receiver closed until the retry.
        }
    }

    // The UI registers only after its ordinary profile selection and unlock gates have passed.
    internal val devices = proof.asStateFlow()
    internal fun unlockedProfile(): Int? {
        val p = surface.value ?: return null
        val states = pinStates.value ?: return null
        return p.takeIf { states[p] != true || eligibleOwner()?.profile == p }
    }
    internal fun enter(profile: Int) { surface.value = profile; backgroundOwner.value = null }
    internal fun leave(profile: Int, keepConnection: Boolean = false): Boolean {
        if (surface.value != profile) return false
        val retained = eligibleOwner()?.takeIf { keepConnection && pinStates.value?.get(profile) != true }
        backgroundOwner.value = retained
        if (surface.compareAndSet(profile, null)) {
            unlocked.value?.takeIf { it.profile == profile }?.let { unlocked.compareAndSet(it, null) }
            if (retained == null) proof.value = null
            deny()
        }
        return retained != null
    }

    internal suspend fun restoreApproved(expected: String, approved: (ConnectIdentity) -> Boolean): Boolean {
        val owner = queues.owner() ?: return false
        val locks = pinStates.value ?: return false
        if (locks[owner.profile] == true || surface.value != null || email().isBlank() ||
            ConnectPairing.digest(owner.issuer.trimEnd('/'),owner.account,owner.profile.toString()) != expected) return false
        val issuer = owner.issuer.trimEnd('/')
        val profile = owner.profile.toString()
        val key = ConnectKeys.fingerprint(ConnectKeys.localCertificate(ConnectKeys.alias(issuer,owner.account,profile)))
        val identity = ConnectIdentity(issuer,owner.account,profile,key,emptySet(),owner.generation,email())
        val restored = lock.withLock { identity.copy(approvedKeys = readApprovals()[scopeKey(identity)].orEmpty()) }
        if (!approved(restored) || queues.owner() != owner || surface.value != null || pinStates.value?.get(owner.profile) == true) return false
        return backgroundOwner.compareAndSet(null,owner)
    }

    internal fun releaseBackground(): Boolean {
        val retained = backgroundOwner.value ?: return false
        if (!backgroundOwner.compareAndSet(retained, null) || surface.value != null) return false
        proof.value = null
        return true
    }
    internal fun localUnlock(subject: String, profile: Int) {
        val owner = queues.owner() ?: return
        if (owner.account == subject) unlocked.value = Unlock(owner.issuer, subject, profile)
    }
    private fun email() = (auth.authState.value as? AuthState.FullAccount)?.email?.trim()?.lowercase().orEmpty()
    private fun eligibleOwner(owner: QueueScope? = queues.owner()): QueueScope? {
        owner ?: return null
        val states = pinStates.value ?: return null
        return owner.takeIf { email().isNotEmpty() && it.account.isNotBlank() && it.issuer.isNotBlank() &&
            ((surface.value == it.profile && (states[it.profile] != true || unlocked.value == Unlock(it.issuer, it.account, it.profile))) ||
                (backgroundOwner.value == it && states[it.profile] != true)) }
    }
    fun available() = eligibleOwner() != null

    internal fun current(): ConnectIdentity? {
        val owner = eligibleOwner() ?: return null
        return proof.value?.takeIf { it.email == email() && it.generation == owner.generation && it.subject == owner.account &&
            it.profile == owner.profile.toString() && it.issuer == owner.issuer.trimEnd('/') }
    }
    internal suspend fun refresh(): Boolean = withContext(Dispatchers.IO) { lock.withLock {
        val owner = eligibleOwner() ?: return@withLock false
        val issuer = owner.issuer.trimEnd('/')
        val profile = owner.profile.toString()
        val key = ConnectKeys.fingerprint(ConnectKeys.localCertificate(ConnectKeys.alias(issuer, owner.account, profile)))
        val d = ConnectIdentity(issuer, owner.account, profile, key, emptySet(), owner.generation, email())
        if (eligibleOwner() != owner) return@withLock false
        proof.value = d.copy(approvedKeys = readApprovals()[scopeKey(d)].orEmpty())
        true
    } }

    internal fun confirm(d: ConnectIdentity, peerKey: String): Boolean = runBlocking {
        val request = PairPrompt(peerKey)
        if (!d.sameScope(current()) || !pending.compareAndSet(null, request)) return@runBlocking false
        try {
            withTimeoutOrNull(PAIRING_TIMEOUT_MS.toLong()) { request.decision.await() } == true && d.sameScope(current())
        } finally { pending.compareAndSet(request, null) }
    }
    internal fun decide(request: PairPrompt, approved: Boolean) {
        if (pending.compareAndSet(request, null)) request.decision.complete(approved)
    }
    internal fun deny() { pending.value?.let { decide(it, false) } }

    internal fun remember(d: ConnectIdentity, peer: String): Boolean = runBlocking { lock.withLock {
        val active = current() ?: return@withLock false
        if (!d.sameScope(active) || peer == active.localKey || !peer.matches(Regex("[0-9a-f]{64}"))) return@withLock false
        if (active.permits(peer)) return@withLock true
        // A handshake in flight when the user revoked this peer cannot restore it.
        if (d.permits(peer)) return@withLock false
        val all = readApprovals().toMutableMap()
        if (active.approvedKeys.size >= 128) return@withLock false
        val keys = active.approvedKeys + peer
        all[scopeKey(active)] = keys
        writeApprovals(all)
        proof.value = active.copy(approvedKeys = keys)
        d.sameScope(current())
    } }

    internal suspend fun forgetPeer(expected: ConnectIdentity, peer: String): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val active = current() ?: return@withLock false
            if (!expected.sameScope(active) || !active.permits(peer)) return@withLock false
            val all = readApprovals().toMutableMap()
            val keys = active.approvedKeys - peer
            if (keys.isEmpty()) all.remove(scopeKey(active)) else all[scopeKey(active)] = keys
            writeApprovals(all)
            proof.compareAndSet(active, active.copy(approvedKeys = keys))
            pending.value?.takeIf { it.peerKey == peer }?.let { decide(it, false) }
            true
        }
    }

    private fun writeApprovals(all: Map<String, Set<String>>) {
        val stream = approvals.startWrite()
        try { stream.write(Json.encodeToString(all).toByteArray()); approvals.finishWrite(stream) }
        catch (e: Exception) { approvals.failWrite(stream); throw e }
    }
    internal suspend fun forget() = withContext(Dispatchers.IO) { lock.withLock {
        deny()
        proof.value = null
        approvals.delete()
        ConnectKeys.forget()
    } }
    private fun scopeKey(d: ConnectIdentity) = ConnectPairing.digest("trusted devices", d.issuer, d.subject, d.profile, d.localKey)
    private fun readApprovals(): Map<String, Set<String>> = if (approvals.baseFile.exists())
        Json.decodeFromString(approvals.readFully().toString(Charsets.UTF_8)) else emptyMap()
}
