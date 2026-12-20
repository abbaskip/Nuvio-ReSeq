package com.nuvio.tv.data.local

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.nuvio.tv.domain.model.DiscoverLocation
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import java.io.File

private class ScopedDataStore(
    val store: DataStore<Preferences>,
    val scope: CoroutineScope,
    val job: Job
)

internal val discoverLocationMigration = object : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        legacySearchDiscoverEnabledKey in currentData

    override suspend fun migrate(currentData: Preferences): Preferences {
        val mutable = currentData.toMutablePreferences()
        val legacy = mutable[legacySearchDiscoverEnabledKey]
        if (legacy != null && mutable[discoverLocationKey] == null) {
            val rememberedLocation = mutable[lastNonOffDiscoverLocationKey]?.let {
                runCatching { DiscoverLocation.valueOf(it) }.getOrNull()
            }?.takeIf { it != DiscoverLocation.OFF }
            val resolved = if (legacy && rememberedLocation != null) {
                rememberedLocation
            } else {
                DiscoverLocation.fromLegacySearchDiscoverEnabled(legacy)
            }
            mutable[discoverLocationKey] = resolved.name
        }
        mutable.remove(legacySearchDiscoverEnabledKey)
        return mutable.toPreferences()
    }

    override suspend fun cleanUp() = Unit
}

@Singleton
class ProfileDataStoreFactory @Inject constructor(
    @ApplicationContext private val context: Context
) {
    // Persist installation provenance before opening profile stores. PackageManager timestamps
    // distinguish an actual new installation from an update with unset preferences.
    private val freshInstallDefaultsEnabled: Boolean = run {
        val policy = context.getSharedPreferences("reseq_install_defaults", Context.MODE_PRIVATE)
        if (policy.contains("enabled")) policy.getBoolean("enabled", false)
        else {
            val fresh = runCatching {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                info.firstInstallTime > 0L && info.firstInstallTime == info.lastUpdateTime
            }.getOrDefault(false)
            if (fresh && !policy.edit().putBoolean("enabled", true).commit()) {
                throw java.io.IOException("Unable to persist installation defaults policy")
            }
            fresh
        }
    }

    private val cache = ConcurrentHashMap<String, ScopedDataStore>()
    private val deletedProfileIds = ConcurrentHashMap.newKeySet<Int>()
    private val lock = Any()
    private val retainedStandaloneDataStoreNames = setOf(
        "app_onboarding",
        "auth_session_notice_store",
        "debug_settings",
        "device_local_player_prefs",
        "profile_lock_state",
        "profile_settings",
        "sentry_settings",
        "torrent_settings",
        "tv_channel_prefs"
    )
    private val localOnlyNonSyncedFeatureNames = setOf(
        AmbientModeDataStore.LOCAL_PHOTOS,
        PlayerSettingsDataStore.DIAGNOSTICS_FEATURE
    )

    /** Set of DataStore file names that were reset due to corruption during this session. */
    val corruptedFileNames: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun get(profileId: Int, featureName: String): DataStore<Preferences> {
        val fileName = if (profileId == 1) featureName else "${featureName}_p$profileId"
        synchronized(lock) {
            cache[fileName]?.let { return it.store }
            return createAndCache(fileName).store
        }
    }

    suspend fun clearProfile(profileId: Int) {
        if (profileId == 1) return
        deletedProfileIds.add(profileId)
        val suffix = "_p$profileId"
        val keysToRemove = synchronized(lock) {
            cache.keys.filter { it.endsWith(suffix) }
        }
        for (key in keysToRemove) {
            val scoped = synchronized(lock) { cache[key] } ?: continue
            runCatching { scoped.store.edit { it.clear() } }
            // Cancel the scope so DataStore releases the file from its active-files
            // registry. Keep the entry in `cache` until `job.join()` finishes so no
            // concurrent `get()` can create a second DataStore for the same path.
            withContext(NonCancellable) {
                scoped.job.cancel()
                scoped.job.join()
                synchronized(lock) {
                    if (cache[key] === scoped) {
                        cache.remove(key)
                    }
                }
            }
        }
    }

    suspend fun clearProfileScopedData() = withContext(Dispatchers.IO) {
        val cachedStores = synchronized(lock) { cache.toMap() }
        cachedStores.values.forEach { scoped ->
            runCatching { scoped.store.edit { it.clear() } }
        }
        deletedProfileIds.clear()
        corruptedFileNames.clear()

        val cachedFileNames = cachedStores.keys.mapTo(mutableSetOf()) { "$it.preferences_pb" }
        val dataStoreDir = File(context.filesDir, "datastore")
        if (!dataStoreDir.exists()) return@withContext
        dataStoreDir.listFiles()?.forEach { file ->
            if (file.name !in cachedFileNames && isProfileScopedDataStoreFile(file.name)) {
                file.delete()
            }
        }
    }

    fun isProfileDeleted(profileId: Int): Boolean = profileId in deletedProfileIds

    fun markProfileCreated(profileId: Int) {
        deletedProfileIds.remove(profileId)
    }

    private fun isProfileScopedDataStoreFile(fileName: String): Boolean {
        if (!fileName.endsWith(".preferences_pb")) return false
        val dataStoreName = fileName.removeSuffix(".preferences_pb")
        return dataStoreName !in retainedStandaloneDataStoreNames
    }

    private fun isLocalOnlyNonSyncedDataStore(fileName: String): Boolean =
        localOnlyNonSyncedFeatureNames.any { feature ->
            fileName == feature || fileName.startsWith("${feature}_p")
        }

    private fun createAndCache(fileName: String): ScopedDataStore {
        val job = SupervisorJob()
        val scope = CoroutineScope(Dispatchers.IO + job)
        val migrations = if (fileName == "layout_settings" || fileName.startsWith("layout_settings_p")) {
            listOf(discoverLocationMigration)
        } else {
            emptyList()
        }
        // Ensure the datastore directory exists — prevents ENOENT on first read
        // when a profile-scoped file hasn't been created yet.
        val dataStoreDir = File(context.filesDir, "datastore")
        if (!dataStoreDir.exists()) {
            dataStoreDir.mkdirs()
        }
        // DataStore 1.1.x (okio-based) can throw FileNotFoundException if the file
        // doesn't exist yet and a race condition occurs. Pre-create an empty file
        // to avoid this edge case (DataStore will overwrite on first write).
        val targetFile = File(dataStoreDir, "$fileName.preferences_pb")
        val existingSettingsFile = targetFile.exists()
        if (!existingSettingsFile) {
            try { targetFile.createNewFile() } catch (_: Exception) { }
        }
        val feature = fileName.replace(Regex("_p[0-9]+$"), "")
        val installMigrations = if (freshInstallDefaultsEnabled && !existingSettingsFile &&
            feature in setOf("player_settings", "layout_settings", "trailer_settings")) {
            listOf(FreshInstallDefaults(feature))
        } else emptyList()
        fun open(storeScope: CoroutineScope) = PreferenceDataStoreFactory.create(
            corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { ex ->
                Log.e("ProfileDataStoreFactory", "DataStore corrupted ($fileName): ${ex.message} — attempting shadow copy recovery")
                val recovered = recoverFromShadowCopy(fileName)
                if (recovered != null) {
                    Log.i("ProfileDataStoreFactory", "DataStore recovered from shadow copy ($fileName)")
                    recovered
                } else {
                    Log.e("ProfileDataStoreFactory", "DataStore shadow copy unavailable ($fileName) — resetting to empty preferences")
                    if (!isLocalOnlyNonSyncedDataStore(fileName)) {
                        corruptedFileNames.add(fileName)
                    }
                    emptyPreferences()
                }
            },
            scope = storeScope,
            migrations = installMigrations + migrations + listOfNotNull(TrailerLayoutDefaultsMigration.forFeature(feature)),
            produceFile = { context.preferencesDataStoreFile(fileName) }
        )

        val store = when (feature) {
            WATCH_PROGRESS_ARCHIVE_FEATURE, "watched_items_preferences", "simkl_sync", "trakt_library" ->
                IdlePreferencesStore(scope, open = ::open)
            else -> open(scope)
        }
        val wrappedStore = ShadowCopyDataStore(store, scope) { writeShadowCopy(fileName) }

        val scoped = ScopedDataStore(wrappedStore, scope, job)
        cache[fileName] = scoped
        return scoped
    }

    private fun writeShadowCopy(fileName: String): Boolean {
        val directory = File(context.filesDir, "datastore")
        val source = File(directory, "$fileName.preferences_pb")
        val backup = File(directory, "$fileName.preferences_pb.bak")
        // Keep the last complete copy readable if a write fails or the process stops.
        // The profile suffix also lets normal profile cleanup remove an interrupted copy.
        val pending = File(directory, ".pending-$fileName.preferences_pb.bak")
        return try {
            if (!source.isFile) return false
            // A committed clear may serialize to zero bytes. It must replace the old backup too.
            source.inputStream().use { input ->
                pending.outputStream().use { output -> input.copyTo(output) }
            }
            check(pending.renameTo(backup)) { "Cannot replace preferences backup" }
            true
        } catch (e: Exception) {
            pending.delete()
            Log.w("ProfileDataStoreFactory", "Failed to write shadow copy for $fileName: ${e.message}")
            false
        }
    }

    private fun recoverFromShadowCopy(fileName: String): Preferences? {
        val backupFile = File(File(context.filesDir, "datastore"), "$fileName.preferences_pb.bak")
        if (!backupFile.exists() || backupFile.length() == 0L) return null
        return try {
            val source = backupFile.inputStream().use { input ->
                okio.Buffer().apply { readFrom(input) }
            }
            val preferences = kotlinx.coroutines.runBlocking {
                androidx.datastore.preferences.core.PreferencesSerializer.readFrom(source)
            }
            Log.i("ProfileDataStoreFactory", "Parsed shadow copy for $fileName (${preferences.asMap().size} keys)")
            preferences
        } catch (e: Exception) {
            Log.w("ProfileDataStoreFactory", "Shadow copy recovery failed for $fileName: ${e.message}")
            null
        }
    }
}


/** All readers share the first successful emission. Only one writer per store may
 * copy its committed file. A burst of edits needs at most one more pass, which
 * always reads the latest file instead of replaying a queue of old preferences. */
internal class ShadowCopyDataStore(
    private val delegate: DataStore<Preferences>,
    scope: CoroutineScope,
    writeCopy: () -> Boolean
) : DataStore<Preferences> {
    private val requested = AtomicBoolean()
    private val writes = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (signal in writes) {
                // The first signal may have resumed a waiting receiver before its
                // dispatcher ran. Include any edit already buffered before we read.
                writes.tryReceive()
                requested.set(writeCopy())
            }
        }
    }

    override val data = delegate.data.onEach { prefs ->
        if (!requested.get() && prefs.asMap().isNotEmpty() && requested.compareAndSet(false, true)) {
            writes.trySend(Unit)
        }
    }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        val result = delegate.updateData(transform)
        requested.set(true)
        writes.trySend(Unit)
        return result
    }
}
