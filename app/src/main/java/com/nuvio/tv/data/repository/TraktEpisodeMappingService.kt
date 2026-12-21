package com.nuvio.tv.data.repository

import android.util.Log
import com.nuvio.tv.data.remote.api.TraktApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.nuvio.tv.data.cache.LookupDisk
import com.nuvio.tv.data.cache.lookup
import javax.inject.Inject
import javax.inject.Singleton

internal sealed interface TraktEpisodeResolution {
    data object Unchanged : TraktEpisodeResolution
    data object Unavailable : TraktEpisodeResolution
    data class Mapped(val entry: EpisodeMappingEntry) : TraktEpisodeResolution
}

@Singleton
class TraktEpisodeMappingService @Inject constructor(
    private val traktApi: TraktApi,
    private val traktAuthService: TraktAuthService,
    private val addonEpisodeListService: AddonEpisodeListService,
    private val profiles: com.nuvio.tv.core.profile.ProfileManager,
    private val orders: com.nuvio.tv.data.tvdb.TvdbOrderStore,
    disk: LookupDisk? = null
) {
    companion object {
        private const val TAG = "TraktEpMapSvc"
    }

    internal suspend fun isTraktAuthenticated(): Boolean =
        traktAuthService.getCurrentAuthState().isAuthenticated

    private suspend fun mappingScope(contentId: String?, videoId: String? = null): Pair<String, Boolean> {
        val profile = profiles.activeProfileId.value
        val aliases = listOfNotNull(contentId?.trim(), videoId?.substringBeforeLast(':')?.substringBeforeLast(':'))
        val selection = orders.selected(profile, aliases)
        return "$profile|$selection" to (selection == null)
    }

    private val cacheMutex = Mutex()
    private val mappingCache = com.nuvio.tv.livetv.data.boundedCache<String, EpisodeMappingEntry>(256)
    private val traktEpisodesCache = disk.lookup<List<EpisodeMappingEntry>>("trakt.episodes", 512) { it.size }
    private val reverseMappingCache = disk.lookup<EpisodeMappingEntry>("trakt.verifiedReverse.v1", 256)
    private val catalogs = EpisodeCatalogFingerprints()
    private val positionalMatches = com.nuvio.tv.livetv.data.boundedCache<String, EpisodeMappingEntry>(256)
    private val traktEpisodesInFlight = mutableMapOf<String, CompletableDeferred<List<EpisodeMappingEntry>>>()

    internal suspend fun prefetchEpisodeMapping(
        contentId: String?,
        contentType: String?,
        videoId: String?,
        season: Int?,
        episode: Int?
    ): EpisodeMappingEntry? {
        return resolveEpisodeMapping(contentId, contentType, videoId, season, episode)
    }

    /**
     * Pre-fetches addon episode data for [contentIds] so that subsequent calls to
     * [resolveAddonEpisodeMapping] hit the cache. Limits concurrency to [concurrency].
     */
    internal suspend fun prefetchAddonEpisodes(
        contentIds: List<String>,
        concurrency: Int = 8
    ) = addonEpisodeListService.prefetch(contentIds, concurrency)

    internal suspend fun resolveAddonEpisodeMapping(
        contentId: String?,
        contentType: String?,
        season: Int?,
        episode: Int?,
        episodeTitle: String? = null
    ): EpisodeMappingEntry? {
        if (!traktAuthService.getCurrentAuthState().isAuthenticated) return null

        val requestedSeason = season ?: return null
        val requestedEpisode = episode ?: return null
        val resolvedContentId = contentId?.takeIf { it.isNotBlank() } ?: return null
        val resolvedContentType = contentType?.takeIf { it.isNotBlank() } ?: return null
        val (scope, defaultMetadata) = mappingScope(resolvedContentId)
        val reverseKey = scope + "|" + reverseCacheKey(
            contentId = resolvedContentId,
            contentType = resolvedContentType,
            season = requestedSeason,
            episode = requestedEpisode,
            title = episodeTitle
        )
        val addonEpisodes = getAddonEpisodes(resolvedContentId, resolvedContentType)
        if (addonEpisodes.isEmpty()) return null

        val addonHasEpisode = addonEpisodes.any {
            it.season == requestedSeason && it.episode == requestedEpisode
        }
        if (defaultMetadata && addonHasEpisode) return null
        val showLookupId = resolveShowLookupId(contentId = resolvedContentId, videoId = null) ?: return null
        val traktEpisodes = getTraktEpisodes(showLookupId)
        if (traktEpisodes.isEmpty()) return null
        if (addonHasEpisode && hasSameSeasonStructure(addonEpisodes, traktEpisodes)) {
            return null
        }

        val key = "$reverseKey|${catalogs.of(addonEpisodes)}|${catalogs.of(traktEpisodes)}"
        (cacheMutex.withLock { positionalMatches[key] } ?: reverseMappingCache.load(key))?.let { cached ->
            return cached.takeIf { mappingScope(resolvedContentId).first == scope }
        }
        var matchedByTitle = false
        val mapped = reverseRemapEpisodeByTitleOrIndex(
            requestedSeason = requestedSeason,
            requestedEpisode = requestedEpisode,
            requestedTitle = episodeTitle,
            addonEpisodes = addonEpisodes,
            traktEpisodes = traktEpisodes,
            onUniqueTitle = { matchedByTitle = true }
        ) ?: return null

        if (mappingScope(resolvedContentId).first != scope) return null
        if (matchedByTitle) reverseMappingCache.save(key, mapped)
        else cacheMutex.withLock { positionalMatches[key] = mapped }
        return mapped
    }

    internal suspend fun getCachedEpisodeMapping(
        contentId: String?,
        contentType: String?,
        videoId: String?,
        season: Int?,
        episode: Int?
    ): EpisodeMappingEntry? {
        val scope = mappingScope(contentId, videoId).first
        val key = scope + "|" + (cacheKey(contentId, contentType, videoId, season, episode) ?: return null)
        return cacheMutex.withLock { mappingCache[key] }
    }

    internal suspend fun resolveEpisodeMapping(
        contentId: String?,
        contentType: String?,
        videoId: String?,
        season: Int?,
        episode: Int?,
        episodeTitle: String? = null
    ): EpisodeMappingEntry? =
        (resolveTraktEpisode(contentId, contentType, videoId, season, episode, episodeTitle) as? TraktEpisodeResolution.Mapped)?.entry

    internal suspend fun resolveTraktEpisode(
        contentId: String?,
        contentType: String?,
        videoId: String?,
        season: Int?,
        episode: Int?,
        episodeTitle: String? = null
    ): TraktEpisodeResolution {
        if (!traktAuthService.getCurrentAuthState().isAuthenticated) return TraktEpisodeResolution.Unchanged

        val (scope, defaultMetadata) = mappingScope(contentId, videoId)
        val key = scope + "|" + (cacheKey(contentId, contentType, videoId, season, episode) ?: return TraktEpisodeResolution.Unchanged)
        cacheMutex.withLock {
            mappingCache[key]?.let { return TraktEpisodeResolution.Mapped(it) }
        }

        val requestedSeason = season ?: return TraktEpisodeResolution.Unchanged
        val requestedEpisode = episode ?: return TraktEpisodeResolution.Unchanged
        val resolvedContentId = contentId?.takeIf { it.isNotBlank() } ?: return TraktEpisodeResolution.Unchanged
        val resolvedContentType = contentType?.takeIf { it.isNotBlank() } ?: return TraktEpisodeResolution.Unchanged

        val addonEpisodes = getAddonEpisodes(resolvedContentId, resolvedContentType)
        if (addonEpisodes.isEmpty()) return TraktEpisodeResolution.Unavailable

        val showLookupId = resolveShowLookupId(contentId = resolvedContentId, videoId = videoId) ?: return TraktEpisodeResolution.Unchanged
        val traktEpisodes = getTraktEpisodes(showLookupId)
        if (traktEpisodes.isEmpty()) return TraktEpisodeResolution.Unavailable

        if (hasSameSeasonStructure(addonEpisodes, traktEpisodes)) {
            return TraktEpisodeResolution.Unchanged
        }

        val mapped = remapEpisodeByTitleOrIndex(
            requestedSeason = requestedSeason,
            requestedEpisode = requestedEpisode,
            requestedVideoId = videoId,
            requestedTitle = episodeTitle,
            addonEpisodes = addonEpisodes,
            traktEpisodes = traktEpisodes,
            preferSameNumberOverIndex = defaultMetadata
        ) ?: return TraktEpisodeResolution.Unavailable

        if (mappingScope(contentId, videoId).first != scope) return TraktEpisodeResolution.Unavailable
        cacheMutex.withLock {
            mappingCache[key] = mapped
        }
        return TraktEpisodeResolution.Mapped(mapped)
    }

    private suspend fun getAddonEpisodes(
        contentId: String,
        contentType: String
    ): List<EpisodeMappingEntry> = addonEpisodeListService.episodes(contentId, contentType)

    private suspend fun getTraktEpisodes(showLookupId: String): List<EpisodeMappingEntry> {
        val deferred = CompletableDeferred<List<EpisodeMappingEntry>>()
        val pending = cacheMutex.withLock {
            traktEpisodesCache.peek(showLookupId)?.let { return it }
            traktEpisodesInFlight.getOrPut(showLookupId) { deferred }
        }
        if (pending !== deferred) return pending.await()

        var episodes = emptyList<EpisodeMappingEntry>()
        try {
            episodes = traktEpisodesCache.load(showLookupId) ?: fetchTraktEpisodes(showLookupId).also {
                if (it.isNotEmpty()) traktEpisodesCache.save(showLookupId, it)
            }
            return episodes
        } finally {
            withContext(NonCancellable) {
                cacheMutex.withLock {
                    traktEpisodesInFlight.remove(showLookupId)
                    deferred.complete(episodes)
                }
            }
        }
    }

    private suspend fun fetchTraktEpisodes(showLookupId: String): List<EpisodeMappingEntry> {
        val seasonsResponse = traktAuthService.executeAuthorizedRequest { authHeader ->
            traktApi.getShowSeasons(
                authorization = authHeader,
                id = showLookupId,
                extended = "episodes"
            )
        } ?: return emptyList()
        if (!seasonsResponse.isSuccessful) {
            Log.w(
                TAG,
                "getTraktEpisodes: seasons request failed code=${seasonsResponse.code()} id=$showLookupId"
            )
            return emptyList()
        }

        return seasonsResponse.body()
            .orEmpty()
            .asSequence()
            .filter { (it.number ?: 0) > 0 }
            .sortedBy { it.number }
            .flatMap { seasonDto ->
                seasonDto.episodes.orEmpty().asSequence()
                    .mapNotNull { episodeDto ->
                        val seasonNumber = episodeDto.season ?: seasonDto.number ?: return@mapNotNull null
                        val episodeNumber = episodeDto.number ?: return@mapNotNull null
                        EpisodeMappingEntry(
                            season = seasonNumber,
                            episode = episodeNumber,
                            title = episodeDto.title
                        )
                    }
            }
            .toList()
    }

    private fun cacheKey(
        contentId: String?,
        contentType: String?,
        videoId: String?,
        season: Int?,
        episode: Int?
    ): String? {
        val resolvedContentId = contentId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val resolvedContentType = contentType?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val resolvedSeason = season ?: return null
        val resolvedEpisode = episode ?: return null
        val resolvedVideoId = videoId?.trim().orEmpty()
        return "$resolvedContentType|$resolvedContentId|$resolvedVideoId|$resolvedSeason|$resolvedEpisode"
    }

    private fun reverseCacheKey(
        contentId: String,
        contentType: String,
        season: Int,
        episode: Int,
        title: String?
    ): String {
        return listOf(contentType.trim().lowercase(), contentId.trim(), season.toString(), episode.toString(), title)
            .joinToString("") { value -> "${value?.length ?: -1}:${value.orEmpty()}" }
    }

    private fun resolveShowLookupId(contentId: String?, videoId: String?): String? {
        val contentIds = toTraktIds(parseContentIds(contentId))
        if (contentIds.hasAnyId()) {
            return when {
                !contentIds.imdb.isNullOrBlank() -> contentIds.imdb
                contentIds.trakt != null -> contentIds.trakt.toString()
                !contentIds.slug.isNullOrBlank() -> contentIds.slug
                else -> null
            }
        }

        val videoIds = toTraktIds(parseContentIds(videoId))
        return when {
            !videoIds.imdb.isNullOrBlank() -> videoIds.imdb
            videoIds.trakt != null -> videoIds.trakt.toString()
            !videoIds.slug.isNullOrBlank() -> videoIds.slug
            else -> null
        }
    }
}
