package com.nuvio.tv.updater

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import com.nuvio.tv.updater.model.AppUpdate
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.updateDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "update_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { ex ->
        android.util.Log.e("UpdatePreferences", "DataStore corrupted: ${ex.message} — resetting to empty")
        emptyPreferences()
    }
)

internal data class DownloadedUpdate(val tag: String, val path: String, val size: Long?, val digest: String?)
internal data class RecordedCheck(val timeMs: Long, val release: AppUpdate?, val beta: Boolean, val ignoredTag: String?)

@Singleton
class UpdatePreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dataStore = context.updateDataStore

    private val ignoredTagKey = stringPreferencesKey("ignored_release_tag")
    private val lastCheckAtKey = longPreferencesKey("last_check_at_ms")
    private val frequencyKey = stringPreferencesKey("update_check_frequency")
    // Older cached checks contain the universal selection even when the release has a device-specific APK.
    private val checkedReleaseKey = stringPreferencesKey("checked_release_by_abi")
    private val updateBannerEnabledKey = booleanPreferencesKey("update_banner_enabled")
    private val autoInstallEnabledKey = booleanPreferencesKey("auto_install_enabled")
    private val downloadedTagKey = stringPreferencesKey("downloaded_release_tag")
    private val downloadedApkPathKey = stringPreferencesKey("downloaded_apk_path")
    private val downloadedSizeKey = longPreferencesKey("downloaded_apk_size")
    private val downloadedDigestKey = stringPreferencesKey("downloaded_apk_digest")
    private val autoInstalledTagKey = stringPreferencesKey("auto_installed_release_tag")
    private val autoInstallNoticeEnabledKey = booleanPreferencesKey("auto_install_notice_enabled")

    private val betaKey = booleanPreferencesKey("beta_channel")
    val beta = dataStore.data.map { it[betaKey] ?: VersionUtils.isPrerelease(com.nuvio.tv.BuildConfig.VERSION_NAME) }

    suspend fun setBeta(enabled: Boolean) {
        dataStore.edit {
            it[betaKey] = enabled
            it.remove(checkedReleaseKey)
            it.remove(lastCheckAtKey)
            it.remove(downloadedTagKey)
            it.remove(downloadedApkPathKey)
            it.remove(downloadedSizeKey)
            it.remove(downloadedDigestKey)
        }
    }

    val ignoredTag: Flow<String?> = dataStore.data.map { prefs ->
        prefs[ignoredTagKey]
    }

    val checkFrequency: Flow<UpdateCheckFrequency> = dataStore.data.map { prefs ->
        UpdateCheckFrequency.entries.firstOrNull { it.name == prefs[frequencyKey] }
            ?: if (prefs[updateBannerEnabledKey] == false && prefs[autoInstallEnabledKey] != true) {
                UpdateCheckFrequency.NEVER
            } else UpdateCheckFrequency.ALWAYS
    }

    val updateBannerEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[updateBannerEnabledKey] ?: true
    }

    val autoInstallEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[autoInstallEnabledKey] ?: false
    }

    internal suspend fun automaticDownloadsActive(): Boolean {
        val prefs = dataStore.data.first()
        return prefs[autoInstallEnabledKey] == true && prefs[frequencyKey] != UpdateCheckFrequency.NEVER.name
    }

    /** Release tag and APK path of the update already downloaded, if any, so it survives the app being closed. */
    internal val downloadedUpdate: Flow<DownloadedUpdate?> = dataStore.data.map { prefs ->
        val tag = prefs[downloadedTagKey]
        val path = prefs[downloadedApkPathKey]
        if (tag != null && path != null && (prefs[betaKey] != false || !VersionUtils.isPrerelease(tag))) DownloadedUpdate(tag, path, prefs[downloadedSizeKey], prefs[downloadedDigestKey]) else null
    }

    /** Release the idle job last installed without asking, so the next launch can say the app was updated. */
    val autoInstalledTag: Flow<String?> = dataStore.data.map { prefs ->
        prefs[autoInstalledTagKey]
    }

    val autoInstallNoticeEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[autoInstallNoticeEnabledKey] ?: true
    }

    suspend fun setIgnoredTag(tag: String?) {
        dataStore.edit { prefs ->
            if (tag == null) prefs.remove(ignoredTagKey) else prefs[ignoredTagKey] = tag
        }
    }

    suspend fun setCheckFrequency(value: UpdateCheckFrequency) {
        dataStore.edit { it[frequencyKey] = value.name }
    }

    // Observe a single DataStore snapshot so a channel change never pairs an old APK with the new channel.
    internal val recordedCheck: Flow<RecordedCheck?> = dataStore.data.map(::readCheck).distinctUntilChanged()

    private fun readCheck(prefs: Preferences): RecordedCheck? {
        val time = prefs[lastCheckAtKey] ?: return null
        val encoded = prefs[checkedReleaseKey] ?: return null
        val release = try {
            Json.decodeFromString<AppUpdate?>(encoded)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return RecordedCheck(time, release, prefs[betaKey] ?: VersionUtils.isPrerelease(com.nuvio.tv.BuildConfig.VERSION_NAME),
            prefs[ignoredTagKey])
    }

    suspend fun cachedCheck(frequency: UpdateCheckFrequency, scheduled: Boolean = false): Result<AppUpdate>? {
        val check = recordedCheck.first() ?: return null
        val now = System.currentTimeMillis()
        val due = if (scheduled) frequency.remainingMs(check.timeMs, now) == 0L else frequency.isDue(check.timeMs, now)
        if (due) return null
        return check.release?.let { Result.success(it) } ?: Result.failure(NoEligibleUpdateException())
    }

    suspend fun recordCheck(release: AppUpdate?) {
        dataStore.edit { prefs ->
            prefs[lastCheckAtKey] = System.currentTimeMillis()
            prefs[checkedReleaseKey] = Json.encodeToString(release)
        }
    }

    suspend fun setUpdateBannerEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[updateBannerEnabledKey] = enabled
        }
    }

    suspend fun setAutoInstallEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[autoInstallEnabledKey] = enabled
        }
    }

    internal suspend fun setDownloadedUpdate(record: DownloadedUpdate?) {
        dataStore.edit { prefs ->
            if (record == null) {
                prefs.remove(downloadedTagKey)
                prefs.remove(downloadedApkPathKey)
            } else {
                prefs[downloadedTagKey] = record.tag
                prefs[downloadedApkPathKey] = record.path
            }
            if (record?.size == null) prefs.remove(downloadedSizeKey) else prefs[downloadedSizeKey] = record.size
            if (record?.digest == null) prefs.remove(downloadedDigestKey) else prefs[downloadedDigestKey] = record.digest
        }
    }

    suspend fun setAutoInstallNoticeEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[autoInstallNoticeEnabledKey] = enabled
        }
    }

    suspend fun setAutoInstalledTag(tag: String?) {
        dataStore.edit { prefs ->
            if (tag == null) prefs.remove(autoInstalledTagKey) else prefs[autoInstalledTagKey] = tag
        }
    }

}
