package com.nuvio.tv.core.sync

import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.validateStreamSourceSelections
import com.nuvio.tv.data.tvdb.TvdbCredentialStore
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.sync.*
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import org.json.JSONObject

private val lists = setOf("playlists", "epg_sources")
private val providers = setOf("tvdb", "tmdb", "gemini")

// Reuse the existing validated importers, without involving Google sign-in, Drive files,
// private integrations, session tokens, or the device's library and playback history.
class ReSeqCloudSetup @Inject constructor(
    private val profiles: ProfileDataStore,
    private val live: LiveTvPreferences,
    private val repository: dagger.Lazy<LiveTvRepository>,
    private val setup: DriveSetupSettings,
    private val tvdb: TvdbCredentialStore,
    private val providerKeys: DriveProviderKeys,
    private val addons: AddonPreferences
) {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal fun changes() = profiles.profilesList.flatMapLatest { users ->
        merge(live.changes, setup.changes(users), tvdb.changes.map { Unit },
            *users.map { providerKeys.observe(it.id).map { Unit } }.toTypedArray(),
            *users.filterNot { it.usesPrimaryAddons }.map { addons.streamSourceSelectionChanges(it.id) }.toTypedArray())
    }

    internal suspend fun users() = profiles.profilesList.first().also { require(it.any(UserProfile::isPrimary)) }

    internal suspend fun capture(users: List<UserProfile>): CloudFields {
        val data = live.exportForSync(sourcesOnly = true)
        setup.capture(data, users, null)
        return buildMap {
            for (name in data.keys()) {
                val value = data.getJSONObject(name).getString("v")
                if (name !in lists || value != "[]") put(name, value)
            }
            for (user in users) {
                val id = user.id
                put("reseq_profile:$id", user.name)
                if (!user.usesPrimaryAddons) {
                    addons.exportStreamSourceSelections(id, includeInstalledFallback = false)["order"]
                        ?.let { put("source_order:$id", it) }
                }
                tvdb.read(id)?.let { put("key:$id:tvdb", it) }
                providerKeys.observe(id).first().forEach { (provider, value) ->
                    if (provider in providers) put("key:$id:$provider", value)
                }
            }
        }
    }

    internal fun removedTvdbKeys(users: List<UserProfile>) =
        users.filter { tvdb.explicitlyRemoved(it.id) }.map { "key:${it.id}:tvdb" }.toSet()

    internal suspend fun prepare(
        users: List<UserProfile>, before: CloudFields, target: CloudFields
    ): suspend () -> Unit {
        val fields = validatedSetup(users, before, target)
        val applySetup = setup.prepare(fields, users)
        val sourceChanges = lists.filter { before[it] != target[it] }
        return {
            check(users() == users)
            applySetup()
            for (user in users) {
                val order = "source_order:${user.id}"
                target[order]?.takeIf { it != before[order] }?.let {
                    addons.restoreCloudOrder(user.id, before[order], it)
                }
                for (service in providers) {
                    val key = "key:${user.id}:$service"
                    if (target[key] == before[key]) continue
                    if (service == "tvdb") tvdb.replaceIfUnchanged(user.id, before[key], target[key])
                    else providerKeys.restore(user.id, service, before[key].orEmpty(), target[key].orEmpty())
                }
            }
            if (sourceChanges.isNotEmpty()) {
                val sources = JSONObject()
                for (key in sourceChanges) sources.put(key, fields.getJSONObject(key))
                repository.get().reloadAfterSync(live.importFromSync(sources, sourcesOnly = true))
            }
        }
    }
}

internal fun validatedSetup(users: List<UserProfile>, before: CloudFields, target: CloudFields): JSONObject {
    val names = users.associate { "reseq_profile:${it.id}" to it.name }
    if (target.filterKeys { it.startsWith("reseq_profile:") } != names) throw CloudProfilesChanged()
    val allowed = users.flatMap { user -> providers.map { "key:${user.id}:$it" } }.toSet()
    val data = JSONObject()
    for (name in before.keys + target.keys) {
        if (name.startsWith("source_order:")) {
            require(users.any { !it.usesPrimaryAddons && name == "source_order:${it.id}" })
            target[name]?.let { validateStreamSourceSelections(mapOf("order" to it)) }
            continue
        }
        if (name in allowed) {
            target[name]?.let { require(it.isNotBlank() && it.length <= 8192) }
            continue
        }
        require(name in lists || name in names || name.startsWith(SETUP_PREFIX))
        val value = target[name] ?: if (name in lists) "[]" else ""
        data.put(name, JSONObject().put("t", "str").put("v", value))
    }
    return driveBackupData(JSONObject().put("format", 1).put("data", data))
}
