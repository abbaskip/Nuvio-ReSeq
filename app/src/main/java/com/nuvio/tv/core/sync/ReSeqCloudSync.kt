package com.nuvio.tv.core.sync

import android.content.Context
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.remote.supabase.SupabaseProfileSettingsBlob
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.ServerConfiguration
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.postgrest.Postgrest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

internal const val CLOUD_PREFS = "reseq_cloud_sync"
data class ReSeqCloudState(
    val available: Boolean = false,
    val enabled: Boolean = false,
    val busy: Boolean = false,
    val conflict: Boolean = false,
    val message: String = "Sign in to Nuvio and open the primary profile."
)

@Singleton
class ReSeqCloudSync @Inject constructor(
    @param:ApplicationContext context: Context,
    private val auth: AuthManager,
    private val server: ServerConfiguration,
    private val profiles: ProfileManager,
    private val api: Postgrest,
    private val identity: SyncClientIdentity,
    private val setup: dagger.Lazy<ReSeqCloudSetup>
) {
    private val store = context.getSharedPreferences(CLOUD_PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val foreground = MutableStateFlow(false)
    private val owner = MutableStateFlow(store.getString("owner", null))
    private val mutex = Mutex()
    private val status = MutableStateFlow(ReSeqCloudState())
    val state = status.asStateFlow()
    private fun binding(user: String) = fingerprint(server.backendUrl + "/" + user)

    init {
        scope.launch {
            combine(auth.authState, profiles.activeProfileId, owner) { session, profile, saved ->
                val user = (session as? AuthState.FullAccount)?.userId
                if (saved != null && (session is AuthState.SignedOut || (user != null && binding(user) != saved))) {
                    store.edit().clear().apply()
                    owner.value = null
                }
                when {
                    user == null || profile != 1 -> ReSeqCloudState()
                    !server.isSecure -> ReSeqCloudState(message = "ReSeq Cloud needs an HTTPS server.")
                    saved != binding(user) -> ReSeqCloudState(available = true, message = "Off on this device")
                    else -> ReSeqCloudState(available = true, enabled = true, message = "Automatic sync is on")
                }
            }.distinctUntilChanged().collect { status.value = it }
        }
        scope.launch {
            combine(foreground, owner, auth.authState) { visible, saved, session ->
                val user = (session as? AuthState.FullAccount)?.userId
                user?.takeIf { visible && saved == binding(it) && server.isSecure }
            }.distinctUntilChanged().collectLatest { user ->
                if (user == null) return@collectLatest
                coroutineScope {
                    launch {
                        setup.get().changes().debounce(5000).retryWhen { error, _ ->
                            if (error is CancellationException) throw error
                            delay(30_000)
                            true
                        }.collect {
                            sync(user, automatic = true)
                        }
                    }
                    while (isActive) {
                        delay(120_000)
                        sync(user, automatic = true)
                    }
                }
            }
        }
    }

    fun setForeground(visible: Boolean) { foreground.value = visible }

    fun enable() {
        val user = auth.currentUserId ?: return
        if (!state.value.available || !profiles.isPrimaryProfileActive || !server.isSecure) return
        val id = binding(user)
        store.edit().putString("owner", id).apply()
        owner.value = id
        syncNow()
    }

    fun disable() {
        owner.value = null
        store.edit().clear().apply()
    }

    fun syncNow() = request(CloudChoice.MERGE)
    fun useDevice() = request(CloudChoice.DEVICE)
    fun useCloud() = request(CloudChoice.CLOUD)

    private fun request(choice: CloudChoice) {
        val user = auth.currentUserId ?: return
        if (!profiles.isPrimaryProfileActive || !isCurrent(user)) return
        scope.launch { sync(user, choice) }
    }

    private fun isCurrent(user: String) = auth.currentUserId == user && server.isSecure &&
        owner.value == binding(user) && store.getString("owner", null) == owner.value

    private suspend fun sync(user: String, choice: CloudChoice = CloudChoice.MERGE, automatic: Boolean = false) {
        mutex.withLock {
            if (!isCurrent(user) || automatic && state.value.conflict) return
            fun report(message: String, busy: Boolean = false, conflict: Boolean = false) {
                if (isCurrent(user) && profiles.isPrimaryProfileActive) {
                    status.value = ReSeqCloudState(true, true, busy, conflict, message)
                }
            }
            try {
                report("Syncing…", busy = true)
                check(auth.getEffectiveUserId(fallbackToOwnIdOnFailure = false) == user)
                transfer(user, choice)
                report("Up to date")
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudConflict) {
                report("Settings differ. Choose which copy to keep.", conflict = true)
            } catch (_: CloudProfilesChanged) {
                report("Profile IDs or names differ. Match Nuvio profiles before restoring, or replace the cloud copy.", conflict = true)
            } catch (_: Exception) {
                // API and serialization exceptions can contain private request or response data.
                report("Sync paused. Check your account, connection and settings, then retry.")
            } finally {
                if (state.value.busy) report("Sync paused")
            }
        }
    }

    private suspend fun transfer(user: String, choice: CloudChoice) {
        val local = setup.get()
        val users = local.users()
        val remote = pull(user)
        val before = local.capture(users)
        val hashes = Json.decodeFromString<CloudFields>(store.getString("baseline", null) ?: "{}")
        val next = reconcileCloud(before, remote, hashes, choice, local.removedTvdbKeys(users))
        val apply = local.prepare(users, before, next)
        check(isCurrent(user) && users == local.users())
        if (next != remote) {
            // The settings API replaces the whole document and offers no conditional write.
            if (pull(user) != remote) throw CloudConflict()
            check(local.capture(users) == before)
            val params = parameters {
                put("p_settings_json", cloudDocument(next))
                putSyncOriginClientId(identity)
            }
            rpc(user, "sync_push_profile_settings_blob", params)
            if (pull(user) != next) throw CloudConflict()
        }
        if (next != before) {
            check(local.capture(users) == before && isCurrent(user))
            apply()
            check(local.capture(users) == next)
        }
        check(isCurrent(user))
        val result = Json.encodeToString(next.mapValues { fingerprint(it.value) })
        check(store.edit().putString("baseline", result).commit())
    }

    private fun parameters(extra: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("p_profile_id", 1)
        put("p_platform", RESEQ_PLATFORM)
        extra()
    }

    private suspend fun pull(user: String): CloudFields {
        val rows = rpc(user, "sync_pull_profile_settings_blob", parameters())
            .decodeList<SupabaseProfileSettingsBlob>()
        check(rows.size <= 1 && rows.all { it.profileId == 1 })
        return cloudFields(rows.firstOrNull()?.settingsJson)
    }

    private suspend fun rpc(user: String, name: String, params: JsonObject): io.github.jan.supabase.postgrest.result.PostgrestResult {
        check(isCurrent(user))
        return try {
            api.rpc(name, params)
        } catch (error: Exception) {
            if (error is CancellationException || !auth.refreshSessionIfJwtExpired(error)) throw error
            check(isCurrent(user))
            api.rpc(name, params)
        }.also { check(isCurrent(user)) }
    }
}
