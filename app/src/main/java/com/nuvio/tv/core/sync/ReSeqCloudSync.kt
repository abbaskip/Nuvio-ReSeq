package com.nuvio.tv.core.sync

import android.content.Context
import android.content.SharedPreferences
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

// Session state is cleared at sign-out. Keep explicit device choices separate so the
// next sign-in respects them. Only hashed server/account identifiers are stored here.
internal class CloudDevicePolicy(private val choices: SharedPreferences) {
    fun enabled(id: String) = !choices.getBoolean("off:$id", false)

    fun setEnabled(id: String, enabled: Boolean) {
        choices.edit().apply {
            if (enabled) remove("off:$id") else putBoolean("off:$id", true)
        }.apply()
    }

    fun rememberAccount(id: String) {
        if (!choices.contains("last")) choices.edit().putString("last", id).apply()
    }

    fun checkAccount(id: String, local: CloudFields, remote: CloudFields, choice: CloudChoice) {
        // Sign-out clears profile stores but can leave device-wide playlists and guide URLs.
        if (choice == CloudChoice.MERGE && choices.getString("last", id) != id &&
            listOf("playlists", "epg_sources").any { it in local && local[it] != remote[it] }) {
            throw CloudConflict()
        }
    }

    fun synced(id: String) = choices.edit().putString("last", id).apply()
}

data class ReSeqCloudState(
    val available: Boolean = false,
    val enabled: Boolean = false,
    val busy: Boolean = false,
    val conflict: Boolean = false,
    val message: String = "Sign in to Nuvio and open the primary profile."
)

@OptIn(FlowPreview::class)
@Singleton
class ReSeqCloudSync @Inject constructor(
    @ApplicationContext context: Context,
    private val auth: AuthManager,
    private val server: ServerConfiguration,
    private val profiles: ProfileManager,
    private val profileSync: ProfileSyncService,
    private val api: Postgrest,
    private val identity: SyncClientIdentity,
    private val setup: dagger.Lazy<ReSeqCloudSetup>
) {
    private val store = context.getSharedPreferences(CLOUD_PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val foreground = MutableStateFlow(false)
    private val policy = CloudDevicePolicy(context.getSharedPreferences("reseq_cloud_choices", Context.MODE_PRIVATE))
    private val owner = MutableStateFlow<String?>(null)
    @Volatile private var profilesReadyFor: String? = null
    private val mutex = Mutex()
    private val status = MutableStateFlow(ReSeqCloudState())
    val state = status.asStateFlow()
    private fun binding(user: String) = fingerprint(server.backendUrl + "/" + user)

    init {
        scope.launch {
            auth.authState.collect { session ->
                when (session) {
                    AuthState.Loading -> Unit
                    AuthState.SignedOut -> {
                        owner.value = null
                        profilesReadyFor = null
                        store.edit().clear().apply()
                    }
                    is AuthState.FullAccount -> if (server.isSecure) {
                        val id = binding(session.userId)
                        policy.rememberAccount(id)
                        bind(id)
                    }
                }
            }
        }
        scope.launch {
            combine(auth.authState, profiles.activeProfileId, owner) { session, profile, saved ->
                val user = (session as? AuthState.FullAccount)?.userId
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
                        setup.get().changes().onStart { emit(Unit) }.debounce(5000).retryWhen { error, _ ->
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

    @Synchronized private fun bind(id: String) {
        if (auth.currentUserId?.let(::binding) != id) return
        val enabled = policy.enabled(id)
        if (!enabled || store.getString("owner", null) != id) {
            val edit = store.edit().clear()
            if (enabled) edit.putString("owner", id)
            edit.apply()
        }
        owner.value = id.takeIf { enabled }
    }

    fun enable() {
        val user = auth.currentUserId ?: return
        if (!state.value.available || !profiles.isPrimaryProfileActive || !server.isSecure) return
        val id = binding(user)
        policy.setEnabled(id, true)
        bind(id)
        syncNow()
    }

    fun disable() {
        val user = auth.currentUserId ?: return
        if (!profiles.isPrimaryProfileActive) return
        val id = binding(user)
        policy.setEnabled(id, false)
        bind(id)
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
                if (profilesReadyFor != user) {
                    // Share the normal startup pull and its freshness check. A new install
                    // must not upload its temporary default profile before Nuvio restores it.
                    profileSync.pullFromRemote().getOrThrow()
                    check(isCurrent(user))
                    profilesReadyFor = user
                }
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
        policy.checkAccount(binding(user), before, remote, choice)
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
        policy.synced(binding(user))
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
