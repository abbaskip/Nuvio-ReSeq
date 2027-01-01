package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.gemini.AiHttpException
import com.nuvio.tv.data.repository.DiscoveryException
import com.nuvio.tv.data.repository.DiscoveryFailure
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.SyncClientIdentity
import com.nuvio.tv.core.sync.putSyncOriginClientId
import com.nuvio.tv.data.remote.supabase.SupabaseHomeCatalogSettingsBlob
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.CatalogDocument
import com.nuvio.tv.domain.model.CustomCatalog
import com.nuvio.tv.domain.model.DiscoveryRecord
import com.nuvio.tv.domain.model.editLists
import com.nuvio.tv.domain.model.managedLists
import com.nuvio.tv.domain.model.refreshedWith
import java.util.UUID
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import javax.inject.Inject
import javax.inject.Singleton

internal data class CatalogOwner(val user: String?, val profile: Int)

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class CustomCatalogStore @Inject internal constructor(
    private val factory: ProfileDataStoreFactory,
    private val profiles: ProfileManager,
    private val auth: AuthManager,
    private val api: Postgrest,
    private val identity: SyncClientIdentity,
    private val refresh: dagger.Lazy<LiveCatalogRefresh>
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
        entry?.let { (owner, doc) -> owner to doc.managedLists().filterNot { it.deleted } }
    }.distinctUntilChanged()
    val catalogs = library.map { entry ->
        entry?.second.orEmpty().map { it.copy(live = null) }
    }.distinctUntilChanged()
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
        update(owner) { doc -> doc.editLists(System.currentTimeMillis(), change) }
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
            if (owner != null) syncVisibleOwner(owner)
        }
    }

    // Wake on edits or on the next retry, even if the normal two-minute sync is still far away.
    internal suspend fun syncVisibleOwner(owner: CatalogOwner, clock: () -> Long = System::currentTimeMillis) = coroutineScope {
        val wake = Channel<Unit>(Channel.CONFLATED)
        launch(start = CoroutineStart.UNDISPATCHED) { changes.collect { wake.trySend(Unit) } }
        while (isActive) {
            var wait = 120_000L
            try {
                lock.withLock {
                    if (owner.user != null) sync(owner)
                    refreshDue(owner, clock)
                    val now = clock()
                    val retry = lists(owner).mapNotNull { it.live?.takeUnless { rule -> rule.paused }?.nextRetry }
                        .filter { it > now }.minOrNull()
                    if (retry != null) wait = minOf(wait, retry - now)
                }
                failed.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed.value = owner
            }
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }

    private suspend fun sync(owner: CatalogOwner) {
        try {
            reconcile(owner)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (owner != owner() || !auth.refreshSessionIfJwtExpired(e)) throw e
            reconcile(owner)
        }
    }

    private suspend fun lists(owner: CatalogOwner) = decode(store(owner).data.first()[key]).managedLists()

    // Serialize with sync. A claim wakes the loop again for other due catalogs and backs off
    // even if Android stops the activity during the request. Guests need no network sync.
    internal suspend fun refreshDue(owner: CatalogOwner, clock: () -> Long = System::currentTimeMillis) {
        val now = clock()
        val list = lists(owner).firstOrNull { !it.deleted && it.live?.due(now) == true } ?: return
        val loader = refresh.get()
        if (owner != owner() || !loader.configured(owner.profile)) return
        val rule = requireNotNull(list.live)
        val claim = rule.copy(attempt = now, claim = UUID.randomUUID().toString(), requested = false, retryAt = 0)
        edit(owner) { lists ->
            val index = lists.indexOfFirst { it.id == list.id && !it.deleted && it.live == rule }
            if (index >= 0) lists[index] = lists[index].copy(live = claim)
        }
        if (owner.user != null) {
            // Publish the claim, then reread after simultaneous writers have had time to settle.
            sync(owner)
            delay(1500)
            sync(owner)
        }
        if (owner != owner() || lists(owner).none { it.id == list.id && !it.deleted && it.live == claim }) return
        var minimumWait = 0L
        val matches = try {
            withTimeoutOrNull(180_000L) { loader.load(owner.profile, rule) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            minimumWait = minimumRetryWait(error)
            null
        }
        val finished = clock()
        currentCoroutineContext().ensureActive()
        if (owner != owner()) return
        // Honor pauses, removals or deletion from a second device during a slow AI request.
        if (owner.user != null) sync(owner)
        edit(owner) { lists ->
            val index = lists.indexOfFirst { it.id == list.id && !it.deleted && it.live == claim }
            if (index < 0) return@edit
            val current = lists[index]
            val updated = matches?.let { current.refreshedWith(it.items, it.reasons, finished) }
            lists[index] = if (updated == null || updated == current) {
                // A valid response with no eligible titles is not a transient provider error.
                current.copy(live = claim.afterFailure(finished, if (matches == null) minimumWait else LONG_RETRY))
            } else updated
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

private const val LONG_RETRY = 6 * 60 * 60_000L
private const val RATE_LIMIT_RETRY = 10 * 60_000L

internal fun minimumRetryWait(error: Exception): Long = when (error) {
    is AiHttpException -> maxOf(error.retryAfterMs, when (error.status) {
        429 -> RATE_LIMIT_RETRY
        408, in 500..599 -> 0L
        else -> LONG_RETRY
    })
    is DiscoveryException -> when (error.failure) {
        DiscoveryFailure.RATE_LIMIT -> RATE_LIMIT_RETRY
        DiscoveryFailure.CONFIGURATION -> LONG_RETRY
        DiscoveryFailure.NETWORK -> 0L
    }
    else -> 0L
}
