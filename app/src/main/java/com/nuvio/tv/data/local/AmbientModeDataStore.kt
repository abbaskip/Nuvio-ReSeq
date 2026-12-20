package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.AmbientModeSettings
import com.nuvio.tv.domain.model.ScreensaverSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class AmbientModeDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        const val FEATURE = "ambient_mode_settings"
        // Android document grants only work on this device. Keep them out of profile sync.
        internal const val LOCAL_PHOTOS = "ambient_local_photos"
    }

    private fun store() = factory.get(profileManager.activeProfileId.value, FEATURE)

    private val enabledKey = booleanPreferencesKey("ambient_enabled")
    private val timeoutMinutesKey = intPreferencesKey("ambient_timeout_minutes")
    private val catalogKeysKey = stringPreferencesKey("ambient_catalog_keys")
    private val photoUrisKey = stringSetPreferencesKey("photos")
    private val folderKey = booleanPreferencesKey("folder")

    val settings: Flow<AmbientModeSettings> = profileManager.activeProfileId.flatMapLatest { pid ->
        combine(factory.get(pid, FEATURE).data, factory.get(pid, LOCAL_PHOTOS).data) { prefs, local ->
            AmbientModeSettings(
                enabled = prefs[enabledKey] ?: true,
                timeoutMinutes = prefs[timeoutMinutesKey] ?: AmbientModeSettings.DEFAULT_TIMEOUT_MINUTES,
                catalogKeys = decodeKeys(prefs[catalogKeysKey]),
                photoUris = local[photoUrisKey].orEmpty(),
                photoFolder = local[folderKey] ?: false
            )
        }
    }.distinctUntilChanged()

    suspend fun setEnabled(enabled: Boolean) {
        store().edit { it[enabledKey] = enabled }
    }

    suspend fun setSource(source: ScreensaverSource, uris: Set<String> = emptySet()) {
        val pid = profileManager.activeProfileId.value
        val photos = source == ScreensaverSource.PHOTOS || source == ScreensaverSource.FOLDER
        if (photos && uris.isEmpty()) return
        factory.get(pid, LOCAL_PHOTOS).edit {
            if (photos) {
                it[photoUrisKey] = uris
                it[folderKey] = source == ScreensaverSource.FOLDER
            } else it.clear()
        }
        factory.get(pid, FEATURE).edit { it[enabledKey] = source != ScreensaverSource.SYSTEM }
    }

    suspend fun setTimeoutMinutes(minutes: Int) {
        store().edit { it[timeoutMinutesKey] = minutes }
    }

    suspend fun setCatalogKeys(keys: List<String>) {
        val limited = keys.distinct().take(AmbientModeSettings.MAX_CATALOGS)
        store().edit { it[catalogKeysKey] = JSONArray(limited).toString() }
    }

    private fun decodeKeys(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { index -> array.getString(index) }
        }.getOrDefault(emptyList())
    }
}
