package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.tv.core.streams.withInstalledSlots
import com.nuvio.tv.core.streams.streamSourceKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.livetv.ondemand.IptvStreamSources
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class AddonPreferences @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        private const val FEATURE = "addon_preferences"
    }

    private fun effectiveProfileId(): Int {
        val active = profileManager.activeProfile
        return if (active != null && active.usesPrimaryAddons) 1 else profileManager.activeProfileId.value
    }

    private fun store(profileId: Int = effectiveProfileId()) =
        factory.get(profileId, FEATURE)

    private val effectiveProfileIdFlow: Flow<Int> = combine(
        profileManager.activeProfileId,
        profileManager.profiles
    ) { activeProfileId, profiles ->
        val activeProfile = profiles.firstOrNull { it.id == activeProfileId }
        if (activeProfile?.usesPrimaryAddons == true) 1 else activeProfileId
    }.distinctUntilChanged()

    private val gson = Gson()
    private val orderedUrlsKey = stringPreferencesKey("installed_addon_urls_ordered")
    private val legacyUrlsKey = stringSetPreferencesKey("installed_addon_urls")
    private val userSetNamesKey = stringPreferencesKey("addon_user_set_names")
    private val addonEnabledStatesKey = stringPreferencesKey("installed_addon_enabled_states")
    private val manifestSuffix = "/manifest.json"
    private val orderPending = booleanPreferencesKey("device_order_pending")
    private val streamSourceOrderKey = stringPreferencesKey("stream_source_order")
    private val disabledPlaylistSourcesKey = stringSetPreferencesKey("disabled_playlist_stream_sources")

    val mixedStreamSources: Flow<Pair<List<String>, Set<String>>> = effectiveProfileIdFlow.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.map { prefs ->
            savedSourceKeys(prefs).orEmpty() to prefs[disabledPlaylistSourcesKey].orEmpty()
        }
    }

    // The editor can have a partial manifest list during refresh. A move is never
    // an uninstall. Keep absent slots and commit both orders in one profile edit.
    suspend fun setStreamSourceOrder(keys: List<String>): Boolean {
        val active = profileManager.activeProfile
        if (active != null && !active.isPrimary && active.usesPrimaryAddons) return false
        var changed = false
        store().edit { prefs ->
            val visible = keys.map(::sourceKey).distinct() - prefs[privateSourceKeys].orEmpty()
            val saved = savedSourceKeys(prefs).orEmpty()
            val next = visible.iterator()
            val order = saved.map { if (it in visible) next.next() else it } + next.asSequence().toList()
            prefs[orderPending] = true
            val current = getCurrentList(prefs)
            val reordered = restoreMatchingOrder(current, order)
            prefs[streamSourceOrderKey] = gson.toJson(withInstalledSlots(order, reordered.map(::addonKey)))
            if (current != reordered) {
                prefs[orderedUrlsKey] = gson.toJson(reordered)
                changed = true
            }
        }
        return changed
    }

    suspend fun setPlaylistStreamEnabled(key: String, enabled: Boolean) {
        val active = profileManager.activeProfile
        if (active != null && !active.isPrimary && active.usesPrimaryAddons) return
        store().edit { prefs ->
            val disabled = prefs[disabledPlaylistSourcesKey].orEmpty()
            prefs[disabledPlaylistSourcesKey] = if (enabled) disabled - key else disabled + key
        }
    }


    private fun addonKey(url: String) = streamSourceKey(canonicalizeUrl(url))

    private fun sourceKey(key: String) =
        if (key.startsWith("http://") || key.startsWith("https://")) addonKey(key) else key

    private fun savedSourceKeys(prefs: Preferences): List<String>? = prefs[streamSourceOrderKey]?.let { raw ->
        runCatching { gson.fromJson(raw, Array<String>::class.java).map(::sourceKey).distinct() }
            .getOrNull()?.minus(prefs[privateSourceKeys].orEmpty())
    }

    private fun sourceSelections(prefs: Preferences, includeInstalledFallback: Boolean = true): Map<String, String> = buildMap {
        val saved = savedSourceKeys(prefs)
        if (saved != null) {
            put("order", org.json.JSONArray(saved).toString())
        } else if (includeInstalledFallback && prefs[orderedUrlsKey] != null) {
            val urls = getCurrentList(prefs)
            val installed = urls.map(::addonKey).filter { it.matches(ADDON_KEY) }.distinct()
            if (urls != getDefaultAddons().toList() && installed.isNotEmpty()) {
                put("order", org.json.JSONArray(installed).toString())
            }
        }
        prefs[disabledPlaylistSourcesKey]?.let { put("disabled", gson.toJson(it.sorted())) }
    }

    suspend fun exportStreamSourceSelections(profileId: Int, includeInstalledFallback: Boolean = true): Map<String, String> =
        sourceSelections(store(profileId).data.first(), includeInstalledFallback)

    fun streamSourceSelectionChanges(profileId: Int): Flow<Unit> = store(profileId).data
        .map { sourceSelections(it) }.distinctUntilChanged().map { Unit }

    // Only move matching local entries. Never install a URL from Drive or move device-only entries.
    private fun restoreMatchingOrder(urls: List<String>, keys: List<String>): List<String> {
        val rank = keys.withIndex().associate { it.value to it.index }
        val keyed = urls.map { it to addonKey(it) }
        val matched = keyed.filter { it.second in rank }.sortedBy { rank.getValue(it.second) }.iterator()
        return keyed.map { (url, key) -> if (key in rank) matched.next().first else url }
    }

    private fun appendToMixedOrder(prefs: MutablePreferences, urls: List<String>) {
        val saved = savedSourceKeys(prefs) ?: return
        val added = urls.map(::addonKey).filter { it.matches(ADDON_KEY) && it !in saved }.distinct()
        if (added.isNotEmpty()) {
            prefs[orderPending] = true
            prefs[streamSourceOrderKey] = gson.toJson(saved + added)
        }
    }

    internal data class DeviceOrder(val keys: List<String>?, val pending: Boolean)

    private fun deviceOrder(prefs: Preferences) = DeviceOrder(savedSourceKeys(prefs), prefs[orderPending] == true)

    internal fun deviceOrders(profileId: Int) = store(profileId).data.map(::deviceOrder).distinctUntilChanged()

    /** ReSeq Cloud carries only explicit mixed positions, never URLs from an account refresh.
     * Leave enablement alone and mark the change for the separate per-device Drive backup. */
    internal suspend fun restoreCloudOrder(profileId: Int, expected: String?, order: String) {
        validateStreamSourceSelections(mapOf("order" to order))
        val keys = gson.fromJson(order, Array<String>::class.java).toList()
        store(profileId).edit { prefs ->
            check(sourceSelections(prefs, includeInstalledFallback = false)["order"] == expected)
            restoreOrder(prefs, keys)
            prefs[orderPending] = true
        }
    }

    // A late Drive response must never undo or acknowledge a newer local move.
    internal suspend fun acceptDeviceOrder(profileId: Int, expected: DeviceOrder, keys: List<String>) {
        validateStreamSourceSelections(mapOf("order" to org.json.JSONArray(keys).toString()))
        store(profileId).edit { prefs ->
            if (deviceOrder(prefs) != expected) return@edit
            if (keys != expected.keys) restoreOrder(prefs, keys)
            prefs.remove(orderPending)
        }
    }

    private fun restoreOrder(prefs: MutablePreferences, keys: List<String>) {
        val filtered = keys - prefs[privateSourceKeys].orEmpty()
        prefs[streamSourceOrderKey] = gson.toJson(filtered)
        val current = getCurrentList(prefs)
        val restored = restoreMatchingOrder(current, filtered)
        if (restored != current) prefs[orderedUrlsKey] = gson.toJson(restored)
    }

    suspend fun importStreamSourceSelections(profileId: Int, values: Map<String, String>, preserveOrder: Boolean = false) {
        require(profileId in 1..ProfileManager.MAX_PROFILES)
        validateStreamSourceSelections(values)
        store(profileId).edit { prefs ->
            prefs.remove(disabledPlaylistSourcesKey)
            if (!preserveOrder) {
                prefs.remove(streamSourceOrderKey)
                prefs.remove(orderPending)
                values["order"]?.let { order ->
                    restoreOrder(prefs, gson.fromJson(order, Array<String>::class.java).toList())
                    prefs[orderPending] = true
                }
            }
            values["disabled"]?.let { raw ->
                val list = org.json.JSONArray(raw)
                prefs[disabledPlaylistSourcesKey] = (0 until list.length()).map { list.getString(it) }.toSet()
            }
        }
    }

    internal fun canonicalizeUrl(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        val queryStart = trimmed.indexOf('?')
        val path = if (queryStart >= 0) trimmed.substring(0, queryStart) else trimmed
        val query = if (queryStart >= 0) trimmed.substring(queryStart) else ""
        val cleanPath = if (path.endsWith(manifestSuffix, ignoreCase = true)) {
            path.dropLast(manifestSuffix.length).trimEnd('/')
        } else {
            path.trimEnd('/')
        }
        return cleanPath + query
    }

    val installedAddonUrls: Flow<List<String>> = effectiveProfileIdFlow.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.map(::getCurrentList)
    }

    val addonEnabledStates: Flow<Map<String, Boolean>> = effectiveProfileIdFlow.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.map { preferences ->
            preferences[addonEnabledStatesKey]
                ?.let(::parseEnabledStateMap)
                .orEmpty()
        }
    }

    suspend fun ensureMigrated() {
        val ds = store()
        val prefs = ds.data.first()
        if (prefs[orderedUrlsKey] == null) {
            val legacySet = prefs[legacyUrlsKey] ?: getDefaultAddons()
            ds.edit { preferences ->
                preferences[orderedUrlsKey] = gson.toJson(legacySet.toList())
                preferences.remove(legacyUrlsKey)
            }
        }
    }

    suspend fun addAddon(url: String): Boolean {
           val active = profileManager.activeProfile
           if (active != null && !active.isPrimary && active.usesPrimaryAddons) return false
        var changed = false
        store().edit { preferences ->
            val current = getCurrentList(preferences)
            val normalizedUrl = canonicalizeUrl(url)
            if (preferences.isPrivateSource(normalizedUrl)) return@edit
            if (current.any { canonicalizeUrl(it).equals(normalizedUrl, ignoreCase = true) }) return@edit
            val saved = savedSourceKeys(preferences).orEmpty()
            val updated = current + normalizedUrl
            appendToMixedOrder(preferences, listOf(normalizedUrl))
            preferences[orderedUrlsKey] = gson.toJson(
                if (addonKey(normalizedUrl) in saved) restoreMatchingOrder(updated, saved) else updated
            )
            val states = getCurrentEnabledStates(preferences).toMutableMap()
            states[normalizedUrl] = true
            preferences[addonEnabledStatesKey] = gson.toJson(states)
            changed = true
        }
        return changed
    }

    suspend fun removeAddon(url: String): Boolean {
           val active = profileManager.activeProfile
           if (active != null && !active.isPrimary && active.usesPrimaryAddons) return false
        var changed = false
        store().edit { preferences ->
            val current = getCurrentList(preferences).toMutableList()
            val normalizedUrl = canonicalizeUrl(url)

            val indexToRemove = current.indexOfFirst {
                canonicalizeUrl(it).equals(normalizedUrl, ignoreCase = true)
            }
            if (indexToRemove != -1) {
                current.removeAt(indexToRemove)
            }
            if (indexToRemove == -1) return@edit
            preferences[orderedUrlsKey] = gson.toJson(current)
            val states = getCurrentEnabledStates(preferences).toMutableMap()
            states.remove(normalizedUrl)
            preferences[addonEnabledStatesKey] = gson.toJson(states)
            changed = true
        }
        return changed
    }

    suspend fun setAddonOrder(urls: List<String>, fromAccountSync: Boolean = false): Boolean {
        val active = profileManager.activeProfile
        if (active != null && !active.isPrimary && active.usesPrimaryAddons) return false
        var changed = false
        store().edit { preferences ->
            val incoming = urls.map(::canonicalizeUrl).filterNot { preferences.isPrivateSource(it) }
            val currentUrls = getCurrentList(preferences).map(::canonicalizeUrl)
            val saved = savedSourceKeys(preferences)
            val orderedUrls = if (fromAccountSync && !saved.isNullOrEmpty()) {
                restoreMatchingOrder(incoming, withInstalledSlots(saved, currentUrls.map(::addonKey)))
            } else incoming
            if (orderedUrls == currentUrls) return@edit
            if (!fromAccountSync && saved != null) {
                // An explicit web-manager edit can move real add-ons within each
                // group. Account refreshes must never rewrite the mixed order.
                val rank = orderedUrls.map(::addonKey).withIndex().associate { it.value to it.index }
                val order = saved.toMutableList()
                var start = 0
                for (end in 0..order.size) {
                    if (end < order.size && !IptvStreamSources.isVirtual(order[end])) continue
                    val slots = (start until end).filter { order[it] in rank }
                    val sorted = slots.map { order[it] }.sortedBy { rank.getValue(it) }
                    slots.forEachIndexed { i, slot -> order[slot] = sorted[i] }
                    start = end + 1
                }
                preferences[orderPending] = true
                preferences[streamSourceOrderKey] = gson.toJson(withInstalledSlots(order, orderedUrls.map(::addonKey)))
                appendToMixedOrder(preferences, orderedUrls)
            }
            preferences[orderedUrlsKey] = gson.toJson(orderedUrls)
            val currentStates = getCurrentEnabledStates(preferences)
            preferences[addonEnabledStatesKey] = gson.toJson(
                orderedUrls.associateWith { url -> currentStates[url] ?: true }
            )
            changed = true
        }
        return changed
    }

    suspend fun setAddonEnabled(url: String, enabled: Boolean): Boolean {
        val active = profileManager.activeProfile
        if (active != null && !active.isPrimary && active.usesPrimaryAddons) return false
        var changed = false
        store().edit { preferences ->
            val states = getCurrentEnabledStates(preferences).toMutableMap()
            val normalizedUrl = canonicalizeUrl(url)
            if (preferences.isPrivateSource(normalizedUrl)) return@edit
            if ((states[normalizedUrl] ?: true) == enabled) return@edit
            states[normalizedUrl] = enabled
            preferences[addonEnabledStatesKey] = gson.toJson(states)
            changed = true
        }
        return changed
    }

    suspend fun setAddonEnabledStates(states: Map<String, Boolean>) {
        val active = profileManager.activeProfile
        if (active != null && !active.isPrimary && active.usesPrimaryAddons) return
        store().edit { preferences ->
            preferences[addonEnabledStatesKey] = gson.toJson(
                states.mapKeys { (url, _) -> canonicalizeUrl(url) }.filterKeys { !preferences.isPrivateSource(it) }
            )
        }
    }

    private fun getCurrentList(preferences: Preferences): List<String> {
        val json = preferences[orderedUrlsKey]
        val urls = if (json != null) {
            parseUrlList(json)
        } else {
            val legacySet = preferences[legacyUrlsKey] ?: getDefaultAddons()
            legacySet.toList()
        }
        return urls.filterNot { preferences.isPrivateSource(it) }
    }

    // Private sources are never part of the public installation list, including on a
    // stale sync pull. A sharing profile inherits the filtered list, never the vault.
    internal fun privateStore(owner: Int): androidx.datastore.core.DataStore<Preferences> {
        val active = profileManager.activeProfile
        require(active != null && active.id == owner && (active.isPrimary || !active.usesPrimaryAddons))
        return store(owner)
    }

    internal fun privateBackupStore(owner: Int) = store(owner)

    internal fun hidePrivateBackupSources(prefs: MutablePreferences, hashes: Set<String>): List<String> {
        val removed = getCurrentList(prefs).filter {
            streamSourceKey(canonicalizeUrl(it).lowercase()) in hashes
        }
        removed.forEach { updateVisibility(prefs, it, makePrivate = true) }
        prefs[privateSourceKeys] = hashes
        return removed
    }

    internal fun updateVisibility(prefs: MutablePreferences, url: String, makePrivate: Boolean): Boolean {
        val base = canonicalizeUrl(url)
        fun matches(value: String) = canonicalizeUrl(value).equals(base, ignoreCase = true)
        val current = getCurrentList(prefs)
        val regular = current.filterNot(::matches)
        val keys = prefs[privateSourceKeys].orEmpty()
        val hashes = privateHashes(base)
        prefs[privateSourceKeys] = if (makePrivate) keys + hashes else keys - hashes
        prefs[orderedUrlsKey] = gson.toJson(if (makePrivate) regular else regular + base)
        prefs.remove(legacyUrlsKey)
        val enabled = getCurrentEnabledStates(prefs).filterNot { matches(it.key) }
        prefs[addonEnabledStatesKey] = gson.toJson(enabled)
        val names = prefs[userSetNamesKey]?.let(::parseNameMap).orEmpty()
        prefs[userSetNamesKey] = gson.toJson(names.filterNot { matches(it.key) })
        prefs[streamSourceOrderKey]?.let { raw ->
            val order = gson.fromJson(raw, Array<String>::class.java)
            prefs[orderPending] = true
            prefs[streamSourceOrderKey] = gson.toJson(order.filterNot { matches(it) || it in hashes })
        }
        return !makePrivate || regular.size != current.size
    }

    private fun Preferences.isPrivateSource(url: String): Boolean {
        val keys = this[privateSourceKeys] ?: return false
        return keys.isNotEmpty() && streamSourceKey(canonicalizeUrl(url).lowercase()) in keys
    }

    private fun parseUrlList(json: String): List<String> {
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            gson.fromJson(json, type) ?: getDefaultAddons().toList()
        } catch (e: Exception) {
            getDefaultAddons().toList()
        }
    }

    val userSetNames: Flow<Map<String, String>> = effectiveProfileIdFlow.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.map { preferences ->
            val json = preferences[userSetNamesKey]
            if (json != null) parseNameMap(json) else emptyMap()
        }
    }

    suspend fun setUserSetNames(names: Map<String, String>) {
        store().edit { preferences ->
            preferences[userSetNamesKey] = gson.toJson(
                names.mapKeys { (url, _) -> canonicalizeUrl(url) }.filterKeys { !preferences.isPrivateSource(it) }
            )
        }
    }

    private fun parseNameMap(json: String): Map<String, String> {
        return try {
            val type = object : TypeToken<Map<String, String>>() {}.type
            val parsed: Map<String, String> = gson.fromJson(json, type) ?: emptyMap()
            parsed.mapKeys { (url, _) -> canonicalizeUrl(url) }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun getCurrentEnabledStates(preferences: Preferences): Map<String, Boolean> {
        val json = preferences[addonEnabledStatesKey] ?: return emptyMap()
        return parseEnabledStateMap(json)
    }

    private fun parseEnabledStateMap(json: String): Map<String, Boolean> {
        return try {
            val type = object : TypeToken<Map<String, Boolean>>() {}.type
            val parsed: Map<String, Boolean> = gson.fromJson(json, type) ?: emptyMap()
            parsed.mapKeys { (url, _) -> canonicalizeUrl(url) }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun getDefaultAddons(): Set<String> = setOf(
        "https://v3-cinemeta.strem.io",
        "https://opensubtitles-v3.strem.io"
    )
}

private val ADDON_KEY = Regex("addon:[0-9a-f]{64}")

/** Source preferences never populate installed addon URLs or carry a playlist connection. */
internal fun validateStreamSourceSelections(values: Map<String, String>) {
    require(values.keys.all { it in setOf("order", "disabled") }) { "Invalid stream-source preference" }
    values.forEach { (key, raw) ->
        val array = org.json.JSONArray(raw)
        val seen = mutableSetOf<String>()
        for (i in 0 until array.length()) {
            val value = array.get(i)
            require(value is String && value.isNotBlank() && seen.add(value)) { "Invalid stream-source entry" }
            val playlist = value.startsWith("iptv-playlist:") && value.removePrefix("iptv-playlist:").isNotBlank()
            require(playlist || value == com.nuvio.tv.launcher.WatchHub.KEY || key == "order" && value.matches(ADDON_KEY)) { "Invalid stream-source key" }
        }
    }
}
