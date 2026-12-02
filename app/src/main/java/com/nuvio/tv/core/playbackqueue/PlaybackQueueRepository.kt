package com.nuvio.tv.core.playbackqueue

import android.content.Context
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ServerConfigurationStore
import com.nuvio.tv.domain.model.AuthState
import kotlinx.coroutines.channels.Channel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class QueueScope(val issuer: String, val account: String, val profile: Int, val generation: Long = 0)

data class ScopedQueue(val owner: QueueScope, val queue: PlaybackQueue)

@Singleton
class PlaybackQueueRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val auth: AuthManager,
    private val profiles: ProfileManager,
    private val servers: ServerConfigurationStore,
) {
    private var previousScope: QueueScope? = null
    private var generation = 0L
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val recovered = mutableSetOf<QueueScope>()
    private val file = File(context.noBackupFilesDir, "playback-queue-v1.db")
    private val storage = QueueStorage(file)
    private val visible = MutableStateFlow<ScopedQueue?>(null)
    val state = visible.asStateFlow()
    private val issue = MutableStateFlow<String?>(null)
    val error = issue.asStateFlow()

    private val commands = Channel<Pair<QueueScope, (PlaybackQueue) -> PlaybackQueue>>(Channel.UNLIMITED)

    init {
        io.launch {
            for ((owner, command) in commands) {
                runCatching { update(owner, command) }.onFailure { issue.value = "Could not update the playback queue." }
            }
        }
        io.launch {
            combine(auth.authState, profiles.activeProfileReady, profiles.activeProfileId) { _, _, _ -> scopeNow() }
                .collect { owner ->
                    if (visible.value?.owner != owner) visible.value = null
                    if (owner != null) runCatching { update(owner) { it } }
                        .onFailure { issue.value = "The saved playback queue could not be opened." }
                }
        }
    }

    @Synchronized private fun scopeNow(): QueueScope? {
        val active = resolvedScope()
        if (active != previousScope) { generation++; previousScope = active }
        return active?.copy(generation = generation)
    }

    private fun resolvedScope(): QueueScope? {
        if (!profiles.activeProfileReady.value) return null
        val profile = profiles.activeProfileId.value
        if (profiles.isProfileDeleted(profile)) return null
        val user = when (val account = auth.authState.value) {
            AuthState.Loading -> return null
            AuthState.SignedOut -> ""
            is AuthState.FullAccount -> account.userId
        }
        return QueueScope(if (user.isEmpty()) "" else servers.loadActive().backendUrl, user, profile)
    }

    fun owner(): QueueScope? = scopeNow()

    internal suspend fun removeProfile(profile: Int) = withContext(Dispatchers.IO) {
        lock.withLock {
            val subject = when (val user = auth.authState.value) {
                is AuthState.FullAccount -> user.userId
                AuthState.SignedOut -> ""
                AuthState.Loading -> return@withLock
            }
            val issuer = if (subject.isEmpty()) "" else servers.loadActive().backendUrl
            storage.remove(QueueScope(issuer, subject, profile))
            val old = visible.value?.owner
            if (old != null && old.profile == profile && old.account == subject && old.issuer == issuer) {
                scopeNow()
                visible.value = null
                recovered.remove(old)
            }
        }
    }

    suspend fun update(owner: QueueScope, change: (PlaybackQueue) -> PlaybackQueue): PlaybackQueue? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (scopeNow() != owner) return@withLock null
                val cached = visible.value?.takeIf { it.owner == owner }?.queue
                val updated = storage.update(owner, cached, owner !in recovered, change)
                recovered.clear()
                recovered += owner
                if (scopeNow() == owner) visible.value = ScopedQueue(owner, updated)
                updated
            }
        }

    fun submit(owner: QueueScope, change: (PlaybackQueue) -> PlaybackQueue) {
        commands.trySend(owner to change)
    }

    @Volatile private var playerAdmission: String? = null
    fun enterPlayer(): String = PlaybackQueue.uuid().also { playerAdmission = it }
    fun acceptsPlayer(admission: String?) = admission != null && admission == playerAdmission

    private var delivered: String? = null

    @Synchronized
    fun claimLaunch(owner: QueueScope, token: String): Boolean {
        if (owner != owner() || state.value?.queue?.pending?.token != token || delivered == token) return false
        playerAdmission = null
        delivered = token
        return true
    }

    fun dismissError() { issue.value = null }
}

