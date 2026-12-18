package com.nuvio.tv.data.privatehome

import com.nuvio.tv.core.usenet.*
import com.nuvio.tv.data.remote.dto.*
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
import kotlinx.coroutines.withTimeoutOrNull

internal enum class PrivateUsenetSource(val label: String) {
    DIRECT(BuiltInUsenetService.GROUP_NAME), NZB_INDEX(NzbIndex.NAME)
}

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
    private val client: NewznabClient,
    // Query and detail caches belong only to this unlocked session.
    private val nzbIndex: NzbIndex = NzbIndex(NzbIndexClient { settings.searchAgent })
) {
    val sources = PrivateUsenetSource.entries.filter {
        if (it == PrivateUsenetSource.DIRECT) config.ready else config.nzbIndexReady
    }

    suspend fun automatic(item: MetaPreviewDto, meta: MetaDto?, video: VideoDto?,
        source: PrivateUsenetSource = sources.first(),
        filename: suspend () -> String?): List<UsenetRelease> = withContext(Dispatchers.IO) {
        val initial = PrivateScene(item, meta, video)
        val first = initial.queries.firstOrNull()
        if (first != null) {
            val found = search(first, video, initial, source)
            if (found.isNotEmpty()) return@withContext found
        }
        // The stream endpoint runs alongside the first search. Only wait for a filename on a miss.
        val scene = PrivateScene(item, meta, video, filename())
        for (query in scene.queries.filterNot { it.equals(first, ignoreCase = true) }.take(2)) {
            val found = search(query, video, scene, source)
            if (found.isNotEmpty()) return@withContext found
        }
        emptyList()
    }

    suspend fun search(query: String, video: VideoDto?, scene: PrivateScene? = null,
        source: PrivateUsenetSource = sources.first()): List<UsenetRelease> = withContext(Dispatchers.IO) {
        require(source in sources && query.isNotBlank())
        if (source == PrivateUsenetSource.NZB_INDEX) {
            var latest = emptyList<UsenetRelease>()
            return@withContext withTimeoutOrNull(15_000L) {
                nzbIndex.search(query, config, rank = { if (scene == null) 0 else scene.rank(it) }) { latest = it }
            } ?: latest.ifEmpty { throw IOException() }
        }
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
                    val limit = config.indexerResults(indexer)
                    privateRequest { client.privateFiles(indexer, query, request,
                        if (scene == null || limit in 1..100) limit else 100) }
                }
            }.awaitAll().filterNotNull()
            if (replies.isEmpty()) continue
            answered = true
            val ranks = mutableMapOf<String, Int>()
            val found = replies.flatten().filter { release ->
                if (scene == null) true else {
                    val rank = scene.rank(release.title) ?: return@filter false
                    ranks[release.title] = rank
                    true
                }
            }
            val results = if (config.hideDuplicates) NewznabProtocol.withoutDuplicates(found, config, series = series) else found
            val sorted = NewznabProtocol.arrange(results, config, series = series, rank = { ranks[it.title] ?: 0 })
            if (sorted.isNotEmpty()) return@withContext sorted
        }
        if (!answered) throw IOException()
        emptyList()
    }

    suspend fun open(release: UsenetRelease, video: VideoDto?): String {
        val raw = release.nzbIndexVideo != null
        require(if (raw) config.nzbIndexReady && release.indexerId == NzbIndex.SOURCE_KEY
            else config.ready && config.indexers.any { it.enabled && it.id == release.indexerId })
        val stream = if (raw) release.nzbIndexStream(null, config, settings, video?.season, video?.episode ?: video?.number)
        else Stream(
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
