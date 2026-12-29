package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.SyncClientIdentity
import com.nuvio.tv.core.sync.putSyncOriginClientId
import com.nuvio.tv.data.remote.supabase.SupabaseHomeCatalogSettingsBlob
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.CatalogDocument
import com.nuvio.tv.domain.model.CustomCatalog
import com.nuvio.tv.domain.model.DiscoveryRecord
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import javax.inject.Inject
import javax.inject.Singleton

internal data class CatalogOwner(val user: String?, val profile: Int)

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class CustomCatalogStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profiles: ProfileManager,
    private val auth: AuthManager,
    private val api: Postgrest,
    private val identity: SyncClientIdentity
) {
    private val key = stringPreferencesKey("catalogs")
    private val empty = CatalogDocument(1, emptyList())
    private val lock = Mutex()
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val failed = MutableStateFlow<CatalogOwner?>(null)
    internal fun owner() = CatalogOwner(auth.currentUserId, profiles.activeProfileId.value)
    private val owners = combine(auth.authState, profiles.activeProfileId) { state, profile ->
        if (state is AuthState.Loading) null else CatalogOwner((state as? AuthState.FullAccount)?.userId, profile)
    }.distinctUntilChanged()
    private fun store(owner: CatalogOwner) = factory.get(owner.profile, "custom_catalogs_" + (owner.user ?: "guest"))
    private fun decode(raw: String?) = raw?.let { Json.decodeFromString<CatalogDocument>(it) } ?: empty

    private val documents = owners.flatMapLatest { owner ->
        if (owner == null) flowOf(null) else store(owner).data.map { prefs ->
            owner to decode(prefs[key])
        }
    }
        .flowOn(Dispatchers.Default)
    internal val library = documents.map { entry ->
        entry?.let { (owner, doc) -> owner to doc.lists.filterNot { it.deleted } }
    }.distinctUntilChanged()
    val catalogs = library.map { it?.second.orEmpty() }
    internal fun records(profile: Int, prefix: String) = documents.map { data ->
        data?.takeIf { it.first.profile == profile }?.second?.records.orEmpty()
            .filter { it.id.startsWith(prefix) && it.value != null }
    }.distinctUntilChanged()

    internal suspend fun updateRecord(profile: Int, id: String, change: (String?) -> String?) {
        val owner = owner()
        check(owner.profile == profile && owner.user != null)
        update(owner) { doc ->
            val old = doc.records.find { it.id == id }
            check(old == null || old.value != null)
            val value = change(old?.value)
            val record = DiscoveryRecord(id, maxOf(System.currentTimeMillis(), (old?.updated ?: 0) + 1), value)
            doc.copy(records = doc.records.filterNot { it.id == id } + record)
        }
    }
    internal val syncFailed = combine(failed, owners) { error, current -> error != null && error == current }

    internal suspend fun edit(owner: CatalogOwner, change: (MutableList<CustomCatalog>) -> Unit) {
        update(owner) { doc -> doc.copy(lists = doc.lists.toMutableList().apply(change)) }
    }

    private suspend fun update(owner: CatalogOwner, change: (CatalogDocument) -> CatalogDocument) {
        store(owner).edit { prefs ->
            check(owner == owner())
            prefs[key] = Json.encodeToString(change(decode(prefs[key])))
        }
        changes.tryEmit(Unit)
    }

    /** Run only while the TV or phone is visible. A new session always reconciles offline edits. */
    suspend fun syncWhileVisible() = withContext(Dispatchers.IO) {
        owners.collectLatest { owner ->
            if (owner?.user == null) return@collectLatest
            merge(changes, flow { while (true) { emit(Unit); delay(120_000) } }).conflate().collect {
                try {
                    lock.withLock {
                        try {
                            reconcile(owner)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (owner != owner() || !auth.refreshSessionIfJwtExpired(e)) throw e
                            reconcile(owner)
                        }
                    }
                    failed.value = null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed.value = owner
                }
            }
        }
    }

    internal suspend fun reconcile(owner: CatalogOwner) {
        check(owner == owner())
        val params = buildJsonObject {
            put("p_profile_id", owner.profile)
            put("p_platform", "reseq_custom_catalogs_v1")
        }
        val rows = api.rpc("sync_pull_home_catalog_settings", params).decodeList<SupabaseHomeCatalogSettingsBlob>()
        require(rows.size <= 1 && rows.all { it.profileId == owner.profile })
        // Refuse unknown formats. A failed read must never cause a replacement write.
        val remote = rows.firstOrNull()?.let { Json.decodeFromJsonElement<CatalogDocument>(it.settingsJson) } ?: empty
        val merged = store(owner).edit { prefs ->
            check(owner == owner())
            val local = decode(prefs[key])
            val result = if (local == remote) local else local.merge(remote)
            if (result != local) prefs[key] = Json.encodeToString(result)
        }
        val document = decode(merged[key])
        if (document == remote) return
        val payload = buildJsonObject {
            params.forEach { (k, v) -> put(k, v) }
            put("p_settings_json", Json.encodeToJsonElement(document))
            putSyncOriginClientId(identity)
        }
        currentCoroutineContext().ensureActive()
        check(owner == owner())
        api.rpc("sync_push_home_catalog_settings", payload)
    }
}
