package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.TvMix
import com.nuvio.tv.domain.model.TvMixShow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

internal const val DISCOVERY_MIX = "discovery-mix-"

internal fun decodeTvMix(raw: String): TvMix {
    val mix = Gson().fromJson(raw, TvMix::class.java)
    require(mix.id.isNotBlank() && mix.name.isNotBlank() && mix.name.length <= 100)
    require(mix.shows.all { it.id.isNotBlank() && it.name.isNotBlank() && it.type in listOf("series", "tv", "anime") })
    require(mix.shows.indices.all { i -> mix.shows.take(i).none { it.sameShow(mix.shows[i]) } })
    return mix
}

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class TvMixStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profiles: ProfileManager,
    private val cloud: CustomCatalogStore? = null
) {
    private val gson = Gson()
    private fun store(id: Int) = factory.get(id, "tv_mix")
    fun observe(id: Int): kotlinx.coroutines.flow.Flow<List<TvMix>> {
        val synced = cloud?.records(id, DISCOVERY_MIX) ?: return local(id)
        return combine(local(id), synced) { existing, records ->
            val shared = records.mapNotNull { record ->
                runCatching { decodeTvMix(requireNotNull(record.value)) }.getOrNull()
                    ?.takeIf { it.id == record.id && it.shows.all { show -> show.addonBaseUrl == null } }
            }
            (shared + existing).distinctBy { it.id }.sortedBy { it.name.lowercase() }
        }
    }

    private fun local(id: Int) = store(id).data.map { prefs ->
        prefs.asMap().mapNotNull { (key, value) ->
            if (!key.name.startsWith("mix:")) null else runCatching { decodeTvMix(value as String) }.getOrNull()
        }.sortedWith(compareBy<TvMix> { it.name.lowercase() }.thenBy { it.id })
    }
    val mixes = profiles.activeProfileId.flatMapLatest(::observe)
    private suspend fun updateSynced(profile: Int, id: String, change: (TvMix?) -> TvMix?) {
        requireNotNull(cloud).updateRecord(profile, id) { previous ->
            change(previous?.let(::decodeTvMix))?.let { mix ->
                // Source addresses can contain provider credentials. Keep only portable show data.
                val safe = mix.copy(shows = mix.shows.map { it.copy(addonBaseUrl = null) })
                gson.toJson(safe).also(::decodeTvMix)
            }
        }
    }

    suspend fun save(profileId: Int, mix: TvMix) {
        if (mix.id.startsWith(DISCOVERY_MIX)) return updateSynced(profileId, mix.id) { mix }
        val raw = gson.toJson(mix)
        decodeTvMix(raw)
        store(profileId).edit { it[stringPreferencesKey("mix:${mix.id}")] = raw }
    }
    suspend fun add(profileId: Int, mixId: String, show: TvMixShow) {
        if (mixId.startsWith(DISCOVERY_MIX)) return updateSynced(profileId, mixId) { requireNotNull(it).adding(show) }
        store(profileId).edit { prefs ->
            val key = stringPreferencesKey("mix:$mixId")
            val current = prefs[key]?.let(::decodeTvMix) ?: error("Mix no longer exists")
            val updated = current.adding(show)
            val raw = gson.toJson(updated)
            decodeTvMix(raw)
            prefs[key] = raw
        }
    }
    suspend fun delete(profileId: Int, id: String) {
        if (id.startsWith(DISCOVERY_MIX)) return updateSynced(profileId, id) { null }
        store(profileId).edit { it.remove(stringPreferencesKey("mix:$id")) }
    }
    suspend fun updateShow(profileId: Int, mixId: String, showId: String, transform: (TvMixShow) -> TvMixShow?) {
        if (mixId.startsWith(DISCOVERY_MIX)) return updateSynced(profileId, mixId) { current ->
            val mix = requireNotNull(current)
            mix.copy(shows = mix.shows.mapNotNull { if (it.id == showId) transform(it) else it })
        }
        store(profileId).edit { prefs ->
            val key = stringPreferencesKey("mix:$mixId")
            val mix = prefs[key]?.let(::decodeTvMix) ?: return@edit
            if (mix.shows.none { it.id == showId }) return@edit
            prefs[key] = gson.toJson(mix.copy(shows = mix.shows.mapNotNull { if (it.id == showId) transform(it) else it }))
        }
    }
    suspend fun updateDefault(profileId: Int, mixId: String, mode: com.nuvio.tv.domain.model.TvMixPlayMode) {
        if (mixId.startsWith(DISCOVERY_MIX)) return updateSynced(profileId, mixId) { requireNotNull(it).withDefault(mode) }
        store(profileId).edit { prefs ->
            val key = stringPreferencesKey("mix:$mixId")
            val mix = prefs[key]?.let(::decodeTvMix) ?: error("Mix no longer exists")
            prefs[key] = gson.toJson(mix.withDefault(mode))
        }
    }
    suspend fun export(profileId: Int): Map<String, String> = store(profileId).data.first().asMap()
        .mapNotNull { (key, value) -> if (key.name.startsWith("mix:")) key.name to (value as String) else null }.toMap()
    suspend fun restore(profileId: Int, values: Map<String, String>) {
        validateTvMixBackup(values)
        store(profileId).edit { prefs ->
            prefs.clear()
            values.forEach { (key, value) -> prefs[stringPreferencesKey(key)] = value }
        }
    }
}

internal fun validateTvMixBackup(values: Map<String, String>) {
    values.forEach { (key, value) -> require(key == "mix:${decodeTvMix(value).id}") { "Invalid TV Mix backup" } }
}
