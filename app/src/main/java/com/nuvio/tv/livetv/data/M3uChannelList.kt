package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.PlaylistSource

/** One numbering and de-duplication sequence across all enabled playlists, in provider order. */
internal class M3uChannelList(private val multi: Boolean) {
    val channels = ArrayList<LiveChannel>()
    private val usedKeys = HashSet<String>()
    private var counter = 1

    fun appendFrom(pl: PlaylistSource): (M3uEntry) -> Unit {
        val defaultHeaders = if (pl.userAgent.isBlank()) emptyMap() else mapOf("User-Agent" to pl.userAgent)
        val guideId = pl.guidePlaylistId
        val playlistName = pl.guidePlaylistName
        val catalogName = if (pl.isAddon) pl.guideCatalogName else null
        val catalogGroupId = if (pl.isAddon) "$guideId::${pl.id}" else null
        return { e ->
            val groupTitle = e.group?.ifBlank { null } ?: "Uncategorized"
            val baseKey = if (pl.isAddon && AddonLiveChannels.isReference(e.url)) "${pl.id}|${e.url}"
                else "${pl.id}|${e.tvgId ?: ""}|${e.name}"
            var key = baseKey
            var n = 2
            while (!usedKeys.add(key)) { key = "$baseKey#${n++}" }
            val number = e.chno ?: counter
            counter = maxOf(counter, number) + 1
            val headers = when {
                e.headers.isEmpty() -> defaultHeaders
                defaultHeaders.isEmpty() || "User-Agent" in e.headers -> e.headers
                else -> e.headers + defaultHeaders
            }
            channels += LiveChannel(
                key = key,
                sourceId = pl.id,
                sourceName = playlistName,
                guidePlaylistId = guideId,
                addonGenre = if (pl.isAddon) groupTitle else null,
                name = e.name,
                tvgId = e.tvgId,
                tvgName = e.tvgName,
                logo = e.logo,
                groupId = catalogGroupId ?: if (multi) "${pl.id}::$groupTitle" else groupTitle,
                group = catalogName ?: groupTitle,
                number = number,
                url = e.url,
                headers = headers,
                catchup = e.catchup,
                drm = e.drm
            )
        }
    }
}
