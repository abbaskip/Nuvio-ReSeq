package com.nuvio.tv.core.playbackqueue

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import android.util.AtomicFile
import com.nuvio.tv.data.remote.supabase.SupabaseProfile
import com.nuvio.tv.data.remote.supabase.SupabaseProfileLockState
import com.nuvio.tv.data.local.ServerConfigurationStore
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class RosterEntry(@SerialName("session_id") val id: String, @SerialName("is_current") val current: Boolean)

/** Approval always belongs to the exact backend profile row and public key. */
@Singleton
class ConnectEnrollment @Inject constructor(@ApplicationContext context: Context, private val auth: Auth,
    private val database: Postgrest, private val queues: PlaybackQueueRepository, private val servers: ServerConfigurationStore) {
    private val approvals = AtomicFile(File(context.noBackupFilesDir, "connect-approved-v1.json"))
    private val lock = Mutex()
    private val proof = MutableStateFlow<VerifiedDirectory?>(null)
    internal val state = proof.asStateFlow()
    @Volatile private var owner: QueueScope? = null
    @Volatile private var unlocked: Pair<String, Int>? = null
    private val pending = MutableStateFlow<String?>(null)
    val approvalRequest = pending.asStateFlow()
    private val json = Json { ignoreUnknownKeys = true }
    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            queues.state.collect { current ->
                if (owner != null && owner != current?.owner) { forget(); owner = null }
            }
        }
    }
    fun available() = ConnectDeployments.qualified(servers.loadActive().backendUrl.trimEnd('/'))

    internal fun current(): VerifiedDirectory? {
        val d = proof.value ?: return null
        val now = SystemClock.elapsedRealtime()
        return d.takeIf { owner == queues.owner() && available() && now >= it.checkedAt && now < it.validUntil }
    }

    internal fun localUnlock(subject: String, profile: Int) { unlocked = subject to profile }
    internal fun invalidate() { proof.value = null; pending.value = null; unlocked = null }
    internal fun requestApproval(key: String) {
        if (current()?.enrolled(key, SystemClock.elapsedRealtime()) == true) pending.compareAndSet(null, key)
    }

    internal suspend fun approve(key: String) = withContext(Dispatchers.IO) { lock.withLock {
        val d = current() ?: return@withLock
        if (pending.value != key || !d.enrolled(key, SystemClock.elapsedRealtime())) return@withLock
        val marks = readApprovals().toMutableSet()
        require(marks.size < 128)
        marks += mark(d.issuer, d.subject, d.profile, key)
        saveApprovals(marks)
        proof.value = d.copy(approvedKeys = d.approvedKeys + key)
        pending.value = null
    } }

    internal fun deny() { pending.value = null }
    internal suspend fun forget() = withContext(Dispatchers.IO) { lock.withLock {
        invalidate()
        approvals.delete()
        ConnectKeys.forget()
    } }

    /** No backend write is attempted for an unqualified deployment. All input comes from our own verified HTTPS session. */
    internal suspend fun refresh(enroll: Boolean): Boolean = withContext(Dispatchers.IO) { lock.withLock {
        val scope = queues.owner()
        if (scope == null || scope.account.isBlank() || !available()) { invalidate(); return@withLock false }
        val issuer = scope.issuer.trimEnd('/')
        val started = SystemClock.elapsedRealtime()
        val token = auth.currentAccessTokenOrNull() ?: return@withLock false
        val user = auth.retrieveUserForCurrentSession(false)
        require(user.id == scope.account)
        val claims = json.parseToJsonElement(Base64.decode(token.split('.')[1], Base64.URL_SAFE or Base64.NO_WRAP)
            .toString(Charsets.UTF_8)).jsonObject
        require(claims["sub"]?.jsonPrimitive?.content == user.id && claims["iss"]?.jsonPrimitive?.content == issuer + "/auth/v1")
        val ttl = (requireNotNull(claims["exp"]?.jsonPrimitive?.long) * 1000 - System.currentTimeMillis()).coerceAtMost(900_000)
        require(ttl > 0)
        val rows = database.rpc("list_my_sessions").decodeList<RosterEntry>()
        require(rows.size in 1..64)
        val self = rows.single { it.current }
        require(self.id == claims["session_id"]?.jsonPrimitive?.content)
        val profile = database.rpc("sync_pull_profiles").decodeList<SupabaseProfile>().single { it.profileIndex == scope.profile }
        val profileId = requireNotNull(profile.id)
        require(profile.userId == user.id && UUID.fromString(profileId).toString() == profileId)
        val locks = database.rpc("sync_pull_profile_locks").decodeList<SupabaseProfileLockState>()
        val protected = locks.single { it.profileIndex == scope.profile }.pinEnabled
        if (protected && unlocked != (user.id to scope.profile)) { invalidate(); return@withLock false }
        val key = ConnectKeys.fingerprint(ConnectKeys.localCertificate(ConnectKeys.alias(issuer, user.id, profileId)))
        val ownField = field(issuer, user.id, self.id)
        val ownValue = "$profileId.$key"
        var metadata = user.userMetadata ?: JsonObject(emptyMap())
        if (metadata[ownField]?.jsonPrimitive?.content != ownValue) {
            if (!enroll) { invalidate(); return@withLock false }
            require(metadata.keys.count { it.startsWith(PREFIX) } < 64 || ownField in metadata)
            auth.updateUser { data = buildJsonObject { put(ownField, ownValue) } }
            val fresh = auth.retrieveUserForCurrentSession(false)
            require(fresh.id == user.id)
            metadata = fresh.userMetadata ?: return@withLock false
            require(metadata[ownField]?.jsonPrimitive?.content == ownValue)
        }
        require(scope == queues.owner() && auth.currentAccessTokenOrNull() == token)
        val keys = rows.mapNotNull { row ->
            val record = (metadata[field(issuer, user.id, row.id)] as? JsonPrimitive)?.content ?: return@mapNotNull null
            if (!record.startsWith("$profileId.")) null else record.substringAfter('.').takeIf { it.matches(HEX_KEY) }
        }.toSet()
        require(key in keys)
        val saved = readApprovals()
        owner = scope
        proof.value = VerifiedDirectory(issuer, user.id, profileId, key, keys, keys.filterTo(mutableSetOf()) {
            mark(issuer, user.id, profileId, it) in saved
        }, started, started + ttl, true)
        true
    } }

    private fun readApprovals(): Set<String> = if (approvals.baseFile.exists())
        json.decodeFromString<Set<String>>(approvals.readFully().toString(Charsets.UTF_8)) else emptySet()
    private fun saveApprovals(values: Set<String>) {
        val stream = approvals.startWrite()
        try { stream.write(json.encodeToString(values).toByteArray()); approvals.finishWrite(stream) }
        catch (e: Exception) { approvals.failWrite(stream); throw e }
    }

    private fun mark(vararg parts: String) = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("") {
        "${it.length}:$it"
    }.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun field(issuer: String, subject: String, session: String) = PREFIX + mark("session-v1", issuer, subject, session)
    companion object {
        private const val PREFIX = "reseq_connect_v1_"
        private val HEX_KEY = Regex("[0-9a-f]{64}")
    }
}
