package com.nuvio.tv.core.playbackqueue

import android.content.Context
import android.database.sqlite.SQLiteDatabase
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
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class QueueScope(val issuer: String, val account: String, val profile: Int)

data class ScopedQueue(val owner: QueueScope, val queue: PlaybackQueue)

@Singleton
class PlaybackQueueRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val auth: AuthManager,
    private val profiles: ProfileManager,
    servers: ServerConfigurationStore,
) {
    private val issuer = servers.loadActive().backendUrl
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val recovered = mutableSetOf<QueueScope>()
    private val file = File(context.noBackupFilesDir, "playback-queue-v1.db")
    private val db by lazy {
        SQLiteDatabase.openOrCreateDatabase(file, null).also {
            it.execSQL("CREATE TABLE IF NOT EXISTS queue_v1 (issuer TEXT NOT NULL, account TEXT NOT NULL, profile INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(issuer, account, profile))")
        }
    }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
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

    private fun scopeNow(): QueueScope? {
        if (!profiles.activeProfileReady.value) return null
        val user = when (val account = auth.authState.value) {
            AuthState.Loading -> return null
            AuthState.SignedOut -> ""
            is AuthState.FullAccount -> account.userId
        }
        return QueueScope(if (user.isEmpty()) "" else issuer, user, profiles.activeProfileId.value)
    }

    fun owner(): QueueScope? = scopeNow()

    suspend fun update(owner: QueueScope, change: (PlaybackQueue) -> PlaybackQueue): PlaybackQueue? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (scopeNow() != owner) return@withLock null
                db.beginTransaction()
                val updated = try {
                    val cached = visible.value?.takeIf { it.owner == owner }?.queue
                    val persisted = cached ?: db.rawQuery("SELECT payload FROM queue_v1 WHERE issuer=? AND account=? AND profile=?",
                        arrayOf(owner.issuer, owner.account, owner.profile.toString())).use { cursor ->
                        if (cursor.moveToFirst()) json.decodeFromString<PlaybackQueue>(cursor.getString(0)) else PlaybackQueue()
                    }
                    val previous = if (owner in recovered || persisted.revision == 0L) persisted else persisted.recover()
                    val after = change(previous)
                    if (after != persisted) db.execSQL("INSERT OR REPLACE INTO queue_v1 VALUES (?,?,?,?)",
                        arrayOf<Any>(owner.issuer, owner.account, owner.profile, json.encodeToString(PlaybackQueue.serializer(), after)))
                    db.setTransactionSuccessful()
                    after
                } finally {
                    db.endTransaction()
                }
                recovered += owner
                if (scopeNow() == owner) visible.value = ScopedQueue(owner, updated)
                updated
            }
        }

    fun submit(owner: QueueScope, change: (PlaybackQueue) -> PlaybackQueue) {
        commands.trySend(owner to change)
    }

    private var delivered: String? = null

    @Synchronized
    fun claimLaunch(owner: QueueScope, token: String): Boolean {
        if (owner != owner() || state.value?.queue?.pending?.token != token || delivered == token) return false
        delivered = token
        return true
    }

    fun dismissError() { issue.value = null }
}

