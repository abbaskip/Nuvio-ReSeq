package com.nuvio.tv.data.simkl

import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

private val snapshotJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

interface SimklSyncStorage {
    suspend fun loadSnapshot(profileId: Int): SimklSyncSnapshot? =
        load(profileId)?.takeIf { it.isNotBlank() }?.let { snapshotJson.decodeFromString<SimklSyncSnapshot>(it) }
    suspend fun saveSnapshot(profileId: Int, snapshot: SimklSyncSnapshot) =
        save(profileId, snapshotJson.encodeToString(snapshot))
    suspend fun load(profileId: Int): String?
    suspend fun save(profileId: Int, payload: String)
    suspend fun remove(profileId: Int)
    suspend fun loadPlayback(profileId: Int): String? = null
    suspend fun savePlayback(profileId: Int, payload: String) {}
    suspend fun clearPlayback(profileId: Int) {}
}

@Singleton
class AndroidSimklSyncStorage @Inject constructor(
    private val factory: ProfileDataStoreFactory
) : SimklSyncStorage {
    // Keep the profile-scoped transaction and playback revision together. Stream UTF-8
    // through gzip so neither DataStore nor the encoder needs a full history-sized String.
    @OptIn(ExperimentalSerializationApi::class)
    override suspend fun loadSnapshot(profileId: Int): SimklSyncSnapshot? = withContext(Dispatchers.IO) {
        val prefs = factory.get(profileId, FEATURE_NAME).data.first()
        val legacy = prefs[SNAPSHOT_KEY]
        if (legacy != null) return@withContext legacy.takeIf { it.isNotBlank() }?.let {
            snapshotJson.decodeFromString<SimklSyncSnapshot>(it)
        }
        prefs[COMPRESSED_KEY]?.let { bytes ->
            GZIPInputStream(bytes.inputStream()).use { snapshotJson.decodeFromStream<SimklSyncSnapshot>(it) }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    override suspend fun saveSnapshot(profileId: Int, snapshot: SimklSyncSnapshot) = withContext(Dispatchers.IO) {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { snapshotJson.encodeToStream(snapshot, it) }
        factory.get(profileId, FEATURE_NAME).edit { prefs ->
            prefs[COMPRESSED_KEY] = bytes.toByteArray()
            prefs.remove(SNAPSHOT_KEY)
            prefs.remove(PLAYBACK_KEY)
        }
        clearPlaybackBestEffort(profileId)
    }

    override suspend fun load(profileId: Int): String? {
        val prefs = factory.get(profileId, FEATURE_NAME).data.first()
        return prefs[SNAPSHOT_KEY] ?: prefs[COMPRESSED_KEY]?.let { bytes ->
            GZIPInputStream(bytes.inputStream()).bufferedReader().use { it.readText() }
        }
    }

    override suspend fun save(profileId: Int, payload: String) {
        factory.get(profileId, FEATURE_NAME).edit { preferences ->
            preferences[SNAPSHOT_KEY] = payload
            preferences.remove(COMPRESSED_KEY)
            preferences.remove(PLAYBACK_KEY)
        }
        clearPlaybackBestEffort(profileId)
    }

    override suspend fun remove(profileId: Int) {
        factory.get(profileId, FEATURE_NAME).edit { preferences ->
            preferences.remove(SNAPSHOT_KEY)
            preferences.remove(COMPRESSED_KEY)
            preferences.remove(PLAYBACK_KEY)
        }
        clearPlaybackBestEffort(profileId)
    }

    override suspend fun loadPlayback(profileId: Int): String? {
        val current = factory.get(profileId, PLAYBACK_FEATURE_NAME).data.first()[PLAYBACK_KEY]
        if (current != null) return current.ifEmpty { null }
        return factory.get(profileId, FEATURE_NAME).data.first()[PLAYBACK_KEY]
    }

    override suspend fun savePlayback(profileId: Int, payload: String) {
        factory.get(profileId, PLAYBACK_FEATURE_NAME).edit { preferences ->
            preferences[PLAYBACK_KEY] = payload
        }
    }

    override suspend fun clearPlayback(profileId: Int) {
        factory.get(profileId, PLAYBACK_FEATURE_NAME).edit { preferences ->
            preferences[PLAYBACK_KEY] = ""
        }
    }

    private suspend fun clearPlaybackBestEffort(profileId: Int) {
        try {
            clearPlayback(profileId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The new snapshot revision already makes the old playback override unusable.
        }
    }

    private companion object {
        const val FEATURE_NAME = "simkl_sync"
        const val PLAYBACK_FEATURE_NAME = "simkl_playback"
        val COMPRESSED_KEY = byteArrayPreferencesKey("snapshot_gzip_v1")
        val SNAPSHOT_KEY = stringPreferencesKey("snapshot")
        val PLAYBACK_KEY = stringPreferencesKey("playback")
    }
}
