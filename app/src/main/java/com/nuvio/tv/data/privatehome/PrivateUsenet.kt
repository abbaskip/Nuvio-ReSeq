package com.nuvio.tv.data.privatehome

import com.nuvio.tv.core.usenet.*
import com.nuvio.tv.data.remote.dto.VideoDto
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.UsenetSource
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

internal fun privateFileQuery(title: String?, video: VideoDto?): String {
    val season = video?.season
    val number = video?.episode ?: video?.number
    val name = title.orEmpty().trim()
    return if (season != null && number != null) {
        "%s S%02dE%02d".format(Locale.ROOT, name, season, number).trim()
    } else listOfNotNull(video?.title, video?.name, name).firstOrNull { it.isNotBlank() }.orEmpty()
}

/** Bound to one unlocked profile. No regular stream repository, watch history or metadata services. */
internal class PrivateUsenet(
    private val config: UsenetSourceConfiguration,
    private val settings: UsenetConfiguration,
    private val client: NewznabClient
) {
    suspend fun search(query: String, video: VideoDto?): List<UsenetRelease> = withContext(Dispatchers.IO) {
        require(config.ready && query.isNotBlank())
        val season = video?.season
        val number = video?.episode ?: video?.number
        val series = season != null && number != null
        val title = if (series) query.removeSuffix(" S%02dE%02d".format(Locale.ROOT, season, number)) else query
        val request = UsenetSearchRequest(title = title, season = season, episode = number, series = series)
        val groups = config.indexers.filter { it.enabled }.groupBy { if (config.indexerFallback) it.priority else 0 }
        var answered = false
        for (group in groups.toSortedMap().values) {
            val replies = group.map { indexer ->
                async {
                    privateRequest { client.privateFiles(indexer, query, request, config.indexerResults(indexer)) }
                }
            }.awaitAll().filterNotNull()
            if (replies.isEmpty()) continue
            answered = true
            val found = replies.flatten()
            val results = if (config.hideDuplicates) NewznabProtocol.withoutDuplicates(found, config, series = series) else found
            val sorted = NewznabProtocol.arrange(results, config, series = series)
            if (sorted.isNotEmpty()) return@withContext sorted
        }
        if (!answered) throw IOException()
        emptyList()
    }

    suspend fun open(release: UsenetRelease, video: VideoDto?): String {
        require(config.ready && config.indexers.any { it.enabled && it.id == release.indexerId })
        val stream = Stream(
            name = null, title = null, description = null, url = null, ytId = null,
            infoHash = null, fileIdx = null, externalUrl = null, addonName = "Usenet", addonLogo = null,
            behaviorHints = StreamBehaviorHints(null, null, null,
                ProxyHeaders(mapOf("User-Agent" to settings.downloadAgent), emptyMap())),
            isDirectUsenet = true,
            usenet = UsenetSource(release.nzbUrl, config.servers(), emptyList(), video?.season,
                video?.episode ?: video?.number, allowPrivateNetwork = settings.allowPrivateNetwork)
        )
        return requireNotNull(UsenetPlayback.resolve(stream, privateSession = true).url)
    }
}
