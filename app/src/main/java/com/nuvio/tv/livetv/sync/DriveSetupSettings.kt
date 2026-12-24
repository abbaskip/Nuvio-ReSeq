package com.nuvio.tv.livetv.sync

import com.nuvio.tv.core.gemini.AiProvider
import com.nuvio.tv.core.usenet.UsenetConfiguration
import com.nuvio.tv.core.usenet.UsenetSettings
import com.nuvio.tv.core.usenet.UsenetSourceConfiguration
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.livetv.sports.SportsGeminiCredentials
import com.nuvio.tv.livetv.tvheadend.TvheadendServer
import com.nuvio.tv.livetv.tvheadend.TvheadendServerStore
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject

internal const val SETUP_PREFIX = "reseq_setup:"
internal const val SETUP_PLAYBACK = "${SETUP_PREFIX}playback"
private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

/** Ordinary backup entries. Missing means unknown (including older backups), empty means
 * explicitly cleared since the last sync. Never export a fresh install's defaults as edits. */
class DriveSetupSettings internal @Inject constructor(
    private val sources: UsenetSourceSettings,
    private val playback: UsenetSettings,
    private val player: PlayerSettingsDataStore,
    private val tvheadend: TvheadendServerStore,
    private val ai: SportsGeminiCredentials,
    private val debrid: DebridSettingsDataStore
) {
    internal fun hasUsenet(id: Int) = sources.read(id) != UsenetSourceConfiguration()

    internal fun changes(profiles: List<UserProfile>) = merge(
        sources.changes.map { Unit }, playback.settings.map { Unit }, tvheadend.revision.map { Unit },
        ai.changes.map { Unit }, *profiles.flatMap {
            listOf(player.autoplayChanges(it.id), debrid.driveChanges(it.id))
        }.toTypedArray()
    )

    internal suspend fun capture(data: JSONObject, profiles: List<UserProfile>, base: JSONObject?) {
        fun put(key: String, value: String) {
            data.put(key, JSONObject().put("t", "str").put("v", value))
        }
        // Older clients can echo unrecognised entries through Live TV preferences.
        // Only the current profile stores may supply credentials.
        data.keys().asSequence().filter { it.startsWith(SETUP_PREFIX) }.toList().forEach(data::remove)
        playback.settings.value.takeUnless { it == UsenetConfiguration() }?.let { put(SETUP_PLAYBACK, json.encodeToString(it)) }
        for (profile in profiles) {
            val id = profile.id
            val prefix = "$SETUP_PREFIX$id:"
            val config = sources.read(id)
            if (config != UsenetSourceConfiguration()) put(prefix + "usenet", json.encodeToString(config.normalized()))
            player.exportUsenetAutoplay(id).toSortedMap().forEach { (key, value) ->
                put(prefix + "autoplay:$key", value.toString())
            }
            tvheadend.read(id)?.let { put(prefix + "tvheadend", it.encode()) }
            ai.backupSettings(id).forEach { (key, value) -> put(prefix + "ai:$key", value) }
            debrid.exportDriveSettings(id).forEach { (key, value) -> put(prefix + "debrid:$key", value) }
        }
        base?.keys()?.forEach { key ->
            if (key.startsWith(SETUP_PREFIX) && !data.has(key) &&
                (key == SETUP_PLAYBACK || profiles.any { key.startsWith("$SETUP_PREFIX${it.id}:") &&
                    base.optJSONObject("reseq_profile:${it.id}")?.optString("v") == it.name })) put(key, "")
        }
    }

    /** Decode and validate every profile before the first write. Serialization exceptions may
     * include fragments of the input, so never forward them to the settings screen. */
    internal suspend fun prepare(data: JSONObject, profiles: List<UserProfile>): suspend () -> Unit {
        val writes = mutableListOf<suspend () -> Unit>()
        try {
            val fields = data.keys().asSequence().filter { it.startsWith(SETUP_PREFIX) }.associateWith { key ->
                require(key == SETUP_PLAYBACK || profiles.any { key.startsWith("$SETUP_PREFIX${it.id}:") &&
                    data.optJSONObject("reseq_profile:${it.id}")?.optString("v") == it.name })
                val entry = data.getJSONObject(key)
                require(entry.getString("t") == "str")
                entry.getString("v")
            }
            fields[SETUP_PLAYBACK]?.let { raw ->
                val saved = if (raw.isEmpty()) UsenetConfiguration() else json.decodeFromString<UsenetConfiguration>(raw)
                playback.validate(saved)
                if (saved != playback.settings.value) writes += { playback.update(saved) }
            }
            for (profile in profiles) {
                val id = profile.id
                val prefix = "$SETUP_PREFIX$id:"
                if (fields.keys.none { it.startsWith(prefix) }) continue
                val current = player.exportUsenetAutoplay(id)
                val autoplay = current.toMutableMap()
                val previous = ai.backupSettings(id)
                val settings = previous.toMutableMap()
                val debridFields = mutableMapOf<String, String>()
                for ((key, raw) in fields) {
                    if (!key.startsWith(prefix)) continue
                    val field = key.removePrefix(prefix)
                    when {
                        field == "usenet" -> {
                            val saved = if (raw.isEmpty()) UsenetSourceConfiguration()
                                else json.decodeFromString<UsenetSourceConfiguration>(raw).normalized()
                            saved.validate()
                            if (saved != sources.read(id)) writes += { sources.update(saved, id) }
                        }
                        field.startsWith("autoplay:") -> {
                            val name = field.substringAfter(':')
                            if (raw.isEmpty()) autoplay.remove(name) else autoplay[name] = json.parseToJsonElement(raw)
                        }
                        field == "tvheadend" -> {
                            val server = if (raw.isEmpty()) null else requireNotNull(TvheadendServer.decode(raw)).also {
                                require(it.htspPort in 1..65535 && TvheadendServer.address(it.editableAddress()) == it.address)
                            }
                            if (tvheadend.read(id)?.encode() != server?.encode()) writes += { tvheadend.save(id, server) }
                        }
                        field.startsWith("debrid:") -> debridFields[field.substringAfter(':')] = raw
                        field.startsWith("ai:") -> {
                            val name = field.substringAfter(':')
                            val providers = AiProvider.entries.map { it.id }
                            if (name == "provider") require(raw.isEmpty() || raw in providers)
                            else require(name in providers && name != AiProvider.GEMINI.id && raw.length <= 8192)
                            if (raw.isEmpty()) settings.remove(name) else settings[name] = raw
                        }
                        else -> error("Unknown setup field")
                    }
                }
                if (debridFields.isNotEmpty()) writes += debrid.prepareDriveRestore(id, debridFields)
                if (current != autoplay) {
                    val decoded = player.decodeUsenetAutoplay(autoplay)
                    require(decoded.size == autoplay.size)
                    writes += { player.restoreUsenetAutoplay(id, decoded) }
                }
                if (previous != settings) writes += { ai.restoreSettings(id, previous, settings) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error("Invalid profile settings in Drive. Check the backup and matching profiles.")
        }
        return { writes.forEach { it() } }
    }

    internal suspend fun importLegacy(setup: DriveUsenetSetup) {
        playback.validate(setup.playback)
        val autoplay = setup.profiles.associate { profile ->
            profile.configuration.validate()
            com.nuvio.tv.data.local.validateStreamSourceSelections(profile.sourceOrder)
            profile.id to player.decodeUsenetAutoplay(profile.autoplay)
        }
        setup.profiles.forEach { profile ->
            sources.update(profile.configuration.normalized(), profile.id)
            player.restoreUsenetAutoplay(profile.id, autoplay.getValue(profile.id))
        }
        playback.update(setup.playback)
    }
}
