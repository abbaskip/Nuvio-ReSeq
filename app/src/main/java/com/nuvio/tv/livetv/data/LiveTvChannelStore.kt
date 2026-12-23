package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The channel list with your renames, numbers, group names and channel name editor applied.
 * One shared copy for the whole app: before, every screen built its own, so each change was
 * worked out two or three times over.
 */
@Singleton
class LiveTvChannelStore @Inject constructor(
    private val repository: LiveTvRepository,
    private val prefs: LiveTvPreferences,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Channels with the user's renames and renumbering applied. */
    val displayChannels: StateFlow<List<LiveChannel>> = combine(
        repository.channels, prefs.userState, prefs.settings, repository.epgLogos,
        // Only the playlists that prefer the guide's logos (not every saved playlist change).
        prefs.playlists.map { list -> list.filter { it.logoSource == "epg" }.mapTo(HashSet()) { it.id } as Set<String> }
            .distinctUntilChanged()
    ) { channels, user, s, epgLogos, preferEpg ->
        withLogos(named(channels, user, s), epgLogos, preferEpg)
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * Each playlist's logo choice: "Prefer logos from playlist" keeps the playlist's own (the
     * guide's when it has none); "Prefer logos from EPG" uses the guide's (the playlist's when
     * the guide has none).
     */
    private fun withLogos(
        channels: List<LiveChannel>,
        epgLogos: Map<String, String>,
        preferEpg: Set<String>
    ): List<LiveChannel> {
        if (epgLogos.isEmpty()) return channels
        return channels.map { c ->
            val fromGuide = epgLogos[c.key]
            val logo = if (c.sourceId in preferEpg) fromGuide ?: c.logo
            else c.logo?.takeIf { it.isNotBlank() } ?: fromGuide
            if (logo == c.logo) c else c.copy(logo = logo)
        }
    }

    private fun named(
        channels: List<LiveChannel>,
        user: com.nuvio.tv.livetv.model.LiveUserState,
        s: com.nuvio.tv.livetv.model.LiveTvSettings
    ): List<LiveChannel> = run {
        // Channel name editor: prefixes/suffixes removed from names you haven't renamed yourself.
        val terms = com.nuvio.tv.livetv.model.ChannelNameEditor.terms(s.nameRemovals)
        val cleaned = cleanedNames(channels, s.nameRemovals, terms)
        applyChannelEdits(channels, user, cleaned)
    }

    // Channel name editor results, kept until the channel list or the terms change. Cleaning
    // tens of thousands of names took long enough that renames seemed to take 20-30 seconds.
    @Volatile private var cleanedFor: Pair<List<LiveChannel>, String>? = null
    @Volatile private var cleanedCache: Map<String, String> = emptyMap()

    private fun cleanedNames(channels: List<LiveChannel>, raw: String, terms: List<String>): Map<String, String> {
        if (terms.isEmpty()) {
            cleanedFor = null
            cleanedCache = emptyMap()
            return emptyMap()
        }
        val key = cleanedFor
        if (key != null && key.first === channels && key.second == raw) return cleanedCache
        // Each name is only worked out once: the results are kept by name (in memory and on
        // disk), so starting the app or a playlist update only cleans names it hasn't seen.
        val memo = nameMemo(raw)
        var added = false
        val out = HashMap<String, String>(channels.size)
        channels.forEach { c ->
            val n = memo[c.name] ?: com.nuvio.tv.livetv.model.ChannelNameEditor.clean(c.name, terms).also {
                memo[c.name] = it
                added = true
            }
            if (n != c.name) out[c.key] = n
        }
        cleanedCache = out
        cleanedFor = channels to raw
        if (added) saveMemo(raw, channels, memo)
        return out
    }

    // Only the changed names above stay resident. The complete lookup belongs on disk.
    private val memoFile by lazy { java.io.File(java.io.File(context.filesDir, "livetv"), "name_editor_cache.txt") }
    private var saveJob: kotlinx.coroutines.Job? = null

    // The cleaning rules are part of the header, so saved results from older rules are dropped.
    private fun memoHeader(raw: String) = "v2|" + raw.replace('\n', ' ')

    private fun nameMemo(raw: String): MutableMap<String, String> {
        val fresh = HashMap<String, String>()
        // Saved results only count when they were made with exactly these terms.
        runCatching {
            if (memoFile.exists()) memoFile.bufferedReader().use { r ->
                if (r.readLine() == memoHeader(raw)) {
                    while (true) {
                        val line = r.readLine() ?: break
                        val tab = line.indexOf('\t')
                        if (tab > 0) fresh[line.substring(0, tab)] = line.substring(tab + 1)
                    }
                }
            }
        }
        return fresh
    }

    /** Saves the results a few seconds later, keeping only names still in the channel list. */
    private fun saveMemo(raw: String, channels: List<LiveChannel>, current: Map<String, String>) {
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(3_000)
            val names = channels.mapTo(HashSet()) { it.name }
            runCatching {
                memoFile.parentFile?.mkdirs()
                val tmp = java.io.File(memoFile.parentFile, memoFile.name + ".tmp")
                tmp.bufferedWriter().use { w ->
                    w.write(memoHeader(raw)); w.newLine()
                    for ((name, cleaned) in current) {
                        if (name !in names || '\n' in name || '\t' in name || '\n' in cleaned) continue
                        w.write(name); w.write("\t"); w.write(cleaned); w.newLine()
                    }
                }
                if (!tmp.renameTo(memoFile)) { memoFile.delete(); tmp.renameTo(memoFile) }
            }
        }
    }

}

internal fun applyChannelEdits(
    channels: List<LiveChannel>,
    user: com.nuvio.tv.livetv.model.LiveUserState,
    cleaned: Map<String, String>
): List<LiveChannel> {
    if (user.channelNames.isEmpty() && user.channelNumbers.isEmpty() && user.groupNames.isEmpty() && cleaned.isEmpty()) {
        return channels
    }

    /** "playlist|tvg-id" from a channel key, or null when the channel has no tvg-id. */
    fun stableId(key: String): String? {
        val parts = key.split('|', limit = 3)
        if (parts.size < 3 || parts[1].isBlank()) return null
        return parts[0] + "|" + parts[1]
    }

    fun <T> stableIndex(byKey: Map<String, T>): Map<String, T> {
        val out = HashMap<String, T>()
        byKey.forEach { (k, v) -> stableId(k)?.let { out.putIfAbsent(it, v) } }
        return out
    }

    // Carry edits across provider renames only for keys which disappeared. Two existing
    // variants sharing a tvg-id must keep separate edits. Index edits, not the full playlist.
    val missing = HashSet(user.channelNames.keys)
    missing.addAll(user.channelNumbers.keys)
    for (channel in channels) {
        if (missing.isEmpty()) break
        missing.remove(channel.key)
    }
    val namesById = stableIndex(user.channelNames.filterKeys { it in missing })
    val numbersById = stableIndex(user.channelNumbers.filterKeys { it in missing })
    val fallback = namesById.isNotEmpty() || numbersById.isNotEmpty()
    return channels.map { c ->
        val id = if (fallback) stableId(c.key) else null
        val name = user.channelNames[c.key] ?: id?.let { namesById[it] } ?: cleaned[c.key] ?: c.name
        val number = user.channelNumbers[c.key] ?: id?.let { numbersById[it] } ?: c.number
        val group = user.groupNames[c.groupId] ?: c.group
        if (name == c.name && number == c.number && group == c.group) c
        else c.copy(name = name, number = number, group = group)
    }
}
