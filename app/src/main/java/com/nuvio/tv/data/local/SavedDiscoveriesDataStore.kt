package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.SavedDiscovery
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import javax.inject.Inject
import javax.inject.Singleton

internal const val SYNCED_SEARCH = "discovery-search-"

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class SavedDiscoveriesDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager,
    private val cloud: CustomCatalogStore? = null
) {
    private val gson = Gson()
    private val key = stringPreferencesKey("saved_discoveries")
    fun canSync() = cloud?.owner()?.user != null

    val discoveries = profileManager.activeProfileId.flatMapLatest { profileId ->
        val local = factory.get(profileId, "advanced_discover").data.map { parse(it[key]) }
        val shared = cloud?.records(profileId, SYNCED_SEARCH) ?: return@flatMapLatest local
        combine(local, shared) { existing, records ->
            records.sortedByDescending { it.updated }.mapNotNull { record ->
                parse("[${record.value}]").singleOrNull()?.takeIf { it.id == record.id }
            } + existing
        }
    }

    suspend fun save(discovery: SavedDiscovery, profileId: Int) {
        require(discovery.name.isNotBlank() && discovery.query.validationError() == null)
        if (discovery.id.startsWith(SYNCED_SEARCH)) {
            return requireNotNull(cloud).updateRecord(profileId, discovery.id) { gson.toJson(discovery) }
        }
        factory.get(profileId, "advanced_discover").edit { prefs ->
            val current = parse(prefs[key])
            prefs[key] = gson.toJson(listOf(discovery) + current.filterNot { it.id == discovery.id })
        }
    }

    suspend fun delete(id: String, profileId: Int) {
        if (id.startsWith(SYNCED_SEARCH)) return requireNotNull(cloud).updateRecord(profileId, id) { null }
        factory.get(profileId, "advanced_discover").edit { prefs ->
            prefs[key] = gson.toJson(parse(prefs[key]).filterNot { it.id == id })
        }
    }

    internal fun parse(raw: String?): List<SavedDiscovery> = runCatching {
        val type = object : TypeToken<List<SavedDiscovery>>() {}.type
        gson.fromJson<List<SavedDiscovery>>(raw ?: "[]", type).orEmpty().filter { saved ->
            runCatching { saved.id.isNotBlank() && saved.name.isNotBlank() && saved.query.validationError() == null }.getOrDefault(false)
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())
}
