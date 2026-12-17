package com.nuvio.tv.data.repository

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingHistoryItem
import com.nuvio.tv.core.tracking.TrackingHistoryWriter
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingMutationResult
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.domain.model.WatchProgress
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TraktTrackingHistoryWriter @Inject constructor(
    private val service: TraktProgressService,
    private val episodeMapping: TraktEpisodeMappingService,
    private val profileManager: ProfileManager
) : TrackingHistoryWriter {
    override val providerId = TrackingProviderId.TRAKT

    override suspend fun addToHistory(
        profileId: Int,
        items: Collection<TrackingHistoryItem>
    ): TrackingMutationResult {
        if (profileId != profileManager.activeProfileId.value) return TrackingMutationResult(0)
        val groups = items.map { item ->
            val explicitTime = item.watchedAtEpochMs.takeIf { item.userSelectedWatchTime }
            item.media.forHistoryWrite().toWatchProgress(item.watchedAtEpochMs) to explicitTime
        }.groupBy({ (progress, time) -> progress.contentId to time }, { it.first })
        for ((key, group) in groups) {
            check(profileManager.activeProfileId.value == profileId) { "Trakt profile changed during mapping" }
            if (group.size > 1 && group.all { it.season != null && it.episode != null }) {
                service.markSeasonWatchedBatch(group, key.second, nativeNumbering = true)
            } else {
                group.forEach { item ->
                    service.markAsWatched(item, item.name.takeIf(String::isNotBlank), null, nativeNumbering = true)
                }
            }
        }
        return TrackingMutationResult(items.size)
    }

    override suspend fun addOfflineWatch(profileId: Int, item: TrackingHistoryItem): TrackingMutationResult {
        if (profileManager.activeProfileId.value != profileId || item.isWholeSeriesMark) return TrackingMutationResult(0)
        val row = item.media.forHistoryWrite().toWatchProgress(requireNotNull(item.watchedAtEpochMs))
        check(profileManager.activeProfileId.value == profileId) { "Trakt profile changed during mapping" }
        service.markAsWatched(row, item.media.title, item.media.year,
            nativeNumbering = true, requireAdded = true)
        return TrackingMutationResult(1)
    }

    override suspend fun removeFromHistory(
        profileId: Int,
        items: Collection<TrackingMediaReference>
    ): TrackingMutationResult {
        if (profileId != profileManager.activeProfileId.value) return TrackingMutationResult(0)
        items.map { it.forHistoryWrite() }.groupBy(TrackingMediaReference::stableKey).values.forEach { group ->
            check(profileManager.activeProfileId.value == profileId) { "Trakt profile changed during mapping" }
            val first = group.first()
            val episodes = group.mapNotNull { media ->
                media.episode?.season?.let { season -> season to media.episode.number }
            }
            if (episodes.size == group.size && episodes.size > 1) {
                service.removeSeasonFromHistoryBatch(first.contentId(), episodes,
                    mappingResolved = group.all { it.episode?.numberingProvider == "trakt" })
            } else {
                group.forEach { media ->
                    service.removeFromHistory(
                        contentId = media.contentId(),
                        videoId = media.catalog?.videoId,
                        season = media.episode?.season,
                        episode = media.episode?.number,
                        mappingResolved = media.episode?.numberingProvider == "trakt"
                    )
                }
            }
        }
        return TrackingMutationResult(items.size)
    }

    private suspend fun TrackingMediaReference.forHistoryWrite(): TrackingMediaReference {
        val reference = episode ?: return this
        val season = reference.season ?: return this
        if (reference.numberingProvider == "trakt") return this
        val resolution = episodeMapping.resolveTraktEpisode(contentId(), catalog?.contentType ?: "series",
            catalog?.videoId, season, reference.number, reference.title)
        val mapped = when (resolution) {
            TraktEpisodeResolution.Unavailable -> throw java.io.IOException("Could not verify Trakt episode numbering")
            TraktEpisodeResolution.Unchanged -> reference
            is TraktEpisodeResolution.Mapped -> reference.copy(season = resolution.entry.season, number = resolution.entry.episode)
        }
        return copy(episode = mapped.copy(numberingProvider = "trakt"))
    }

    private fun TrackingMediaReference.toWatchProgress(watchedAtEpochMs: Long?): WatchProgress {
        val contentId = contentId()
        val contentType = if (kind == TrackingMediaKind.MOVIE) "movie" else "series"
        val season = episode?.season
        val episodeNumber = episode?.number
        return WatchProgress(
            contentId = contentId,
            contentType = contentType,
            name = title?.takeIf(String::isNotBlank) ?: contentId,
            poster = null,
            backdrop = null,
            logo = null,
            videoId = catalog?.videoId
                ?: if (season != null && episodeNumber != null) "$contentId:$season:$episodeNumber" else contentId,
            season = season,
            episode = episodeNumber,
            episodeTitle = episode?.title,
            position = 1L,
            duration = 1L,
            lastWatched = watchedAtEpochMs ?: System.currentTimeMillis(),
            progressPercent = 100f,
            traktEpisodeId = episode?.traktId
        )
    }

    private fun TrackingMediaReference.contentId(): String = catalog?.contentId
        ?.takeIf(String::isNotBlank)
        ?: ids.preferredContentId()
        ?: title?.trim()?.takeIf(String::isNotBlank)
        ?: throw IllegalArgumentException("Trakt history mutation requires an identity")

    private fun TrackingExternalIds.preferredContentId(): String? =
        imdb?.takeIf(String::isNotBlank)
            ?: tmdb?.let { "tmdb:$it" }
            ?: trakt?.let { "trakt:$it" }
            ?: tvdb?.takeIf(String::isNotBlank)?.let { "tvdb:$it" }
}
