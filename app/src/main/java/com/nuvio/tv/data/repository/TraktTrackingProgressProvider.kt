package com.nuvio.tv.data.repository

import com.nuvio.tv.core.tracking.TrackingProgressProvider
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first

@Singleton
class TraktTrackingProgressProvider @Inject constructor(
    private val service: TraktProgressService,
    private val authDataStore: TraktAuthDataStore
) : TrackingProgressProvider {
    override val providerId = TrackingProviderId.TRAKT
    override val isAuthenticated = authDataStore.isEffectivelyAuthenticated
    override suspend fun pauseRemovalAccount() = authDataStore.getCurrentState().let { it.userSlug ?: it.username ?: it.createdAt?.toString() }
    override val ownsCompletedHistoryProjection = true
    override val clearsLocalProgressOnSelection = true
    override val allProgress = service.observeAllProgress()
    override val remoteProgressLoaded = service.observeRemoteProgressLoaded()
    override val watchedMovieIds = service.observeAllWatchedMovieIds()
    override fun movieCompletionTimes(profileId: Int) = service.movieCompletionTimes(profileId)
    override fun confirmsRemovedWatch(profileId: Int, event: WatchProgress) = service.confirmsRemovedWatch(profileId, event)
    override val nextUpSeeds = service.observeWatchedShowSeeds()
    override suspend fun completedNextUpHistory(contentId: String) = service.completedNextUpHistory(contentId)

    override fun episodeProgress(contentId: String) = service.observeEpisodeProgress(contentId)

    override fun airedEpisodeOrder(contentId: String) = service.observeAiredEpisodes(contentId)

    override fun isWatched(
        contentId: String,
        videoId: String?,
        season: Int?,
        episode: Int?
    ): Flow<Boolean> = if (season != null && episode != null) {
        service.observeEpisodeProgress(contentId).map { progress ->
            progress[season to episode]?.isCompleted() == true
        }
    } else {
        service.observeMovieWatched(contentId, videoId)
    }

    override suspend fun watchedShowEpisodes() = service.getWatchedShowEpisodes()
    override suspend fun cachedWatchedShowIds(profileId: Int, watchedDuring: LongRange?) = service.cachedWatchedShowIds(profileId, watchedDuring)

    override suspend fun showIdSiblings() = service.getShowIdSiblings()

    override suspend fun refresh(intent: TrackingRefreshIntent) = service.refreshNow()
    override suspend fun refreshForContinueWatching(intent: TrackingRefreshIntent) = service.refreshForContinueWatching()
    override suspend fun confirmedContinueWatchingProgress() = service.confirmedContinueWatchingProgress() + nextUpSeeds.first()
    override suspend fun watchBaseline(target: TrackingMediaReference) = com.nuvio.tv.core.tracking.TrackingWatchBaseline(target, false, null)
    override suspend fun removeWatchEvent(target: TrackingMediaReference, event: com.nuvio.tv.core.tracking.TrackingWatchEvent) =
        service.removeDatedWatchEvent(target, event)

    override suspend fun removeEpisodePause(target: TrackingMediaReference, resume: WatchProgress, guard: com.nuvio.tv.core.tracking.EpisodePauseGuard?) =
        service.removeEpisodePause(target, resume, guard = guard)

    override suspend fun removeProgress(contentId: String, season: Int?, episode: Int?) =
        service.removeProgress(contentId, season, episode)

    override fun applyOptimisticProgress(progress: WatchProgress, quiet: Boolean) {
        if (quiet) service.updateOptimisticProgressQuietly(progress) else service.applyOptimisticProgress(progress)
    }

    override fun applyOptimisticRemoval(contentId: String, season: Int?, episode: Int?) =
        service.applyOptimisticRemoval(contentId, season, episode)

    override fun clearOptimistic() = service.clearOptimistic()

    override fun retainsLocalProgress(contentId: String): Boolean =
        shouldRetainTraktLocalProgress(contentId)

    override fun retainsLocalWatchedEpisode(item: WatchedItem): Boolean =
        shouldRetainTraktLocalWatchedEpisode(item)

    override fun isHiddenFromProgress(contentId: String): Boolean =
        service.isShowHiddenFromProgress(contentId)

    override fun shouldUseAsNextUpSeed(progress: WatchProgress, nowEpochMs: Long): Boolean =
        shouldUseTraktNextUpSeed(progress, nowEpochMs)

    override fun normalizeParentContentId(parentContentId: String, videoId: String?): String =
        resolveEffectiveContentId(parentContentId, videoId)

    override suspend fun prepareNextUpSeed(progress: WatchProgress): WatchProgress {
        val season = progress.season ?: return progress
        val episode = progress.episode ?: return progress
        return service.remapEpisodeSeedToAddon(
            contentId = progress.contentId,
            contentType = progress.contentType,
            season = season,
            episode = episode,
            episodeTitle = progress.episodeTitle
        )?.let { remapped ->
            progress.copy(
                season = remapped.season,
                episode = remapped.episode,
                videoId = remapped.videoId ?: progress.videoId
            )
        } ?: progress
    }
}

internal fun shouldRetainTraktLocalProgress(contentId: String): Boolean =
    !isTraktCompatibleId(contentId)

internal fun shouldRetainTraktLocalWatchedEpisode(item: WatchedItem): Boolean =
    item.season != null &&
        item.episode != null &&
        (item.contentType.equals("series", ignoreCase = true) ||
            item.contentType.equals("tv", ignoreCase = true))

internal fun shouldUseTraktNextUpSeed(progress: WatchProgress, nowEpochMs: Long): Boolean {
    if (!progress.isCompleted()) return false
    if (progress.source != WatchProgress.SOURCE_TRAKT_PLAYBACK) return true
    val explicitPercent = progress.progressPercent ?: return false
    if (explicitPercent < 95f) return false
    return nowEpochMs - progress.lastWatched in 0..3 * 60_000L
}
