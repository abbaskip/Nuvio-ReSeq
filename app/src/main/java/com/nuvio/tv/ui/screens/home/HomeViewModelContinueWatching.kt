package com.nuvio.tv.ui.screens.home

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.cw.launchWhenCwPlaybackIdle
import com.nuvio.tv.data.cw.completionActivityAt
import com.nuvio.tv.core.util.isEpisodeReleaseAired
import com.nuvio.tv.core.util.parseEpisodeReleaseInstant
import com.nuvio.tv.core.util.selectEpisodeReleaseValue
import com.nuvio.tv.data.repository.AddonEpisodeAirDate
import com.nuvio.tv.domain.model.ContinueWatchingSortMode
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.tvdbPlaybackContext
import com.nuvio.tv.domain.model.displaySeason
import com.nuvio.tv.domain.model.displayEpisode
import com.nuvio.tv.domain.model.episodeListKey
import com.nuvio.tv.domain.model.watchableEpisodes
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.normalizeLanguageCode
import com.nuvio.tv.domain.model.countryToLanguageCode
import com.nuvio.tv.ui.util.parseEpisodeReleaseDate
import com.nuvio.tv.core.tracking.RewatchRunPosition
import com.nuvio.tv.data.simkl.rewatchSessionMediaReference
import com.nuvio.tv.data.simkl.runningRewatchSessionsOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private const val CW_MAX_RECENT_PROGRESS_ITEMS = 300
private const val CW_MAX_NEXT_UP_LOOKUPS = 32
private const val CW_MAX_NEXT_UP_CONCURRENCY = 4
private const val CW_MAX_ENRICHMENT_CONCURRENCY = 4
private const val CW_PROGRESS_DEBOUNCE_MS = 500L
private const val CW_SELECTED_ORDER_TIMEOUT_MS = 22_000L

private data class ProgressSnapshot(
    val items: List<WatchProgress>,
    val nextUpSeeds: List<WatchProgress>,
    val hasLoadedRemoteProgress: Boolean
)

private data class ContinueWatchingSettingsSnapshot(
    val lease: com.nuvio.tv.data.cw.CwLease,
    val items: List<WatchProgress>,
    val nextUpSeeds: List<WatchProgress>,
    val daysCap: Int,
    val dismissedNextUp: Set<String>,
    val showUnairedNextUp: Boolean,
    val nextUpFromFurthestEpisode: Boolean,
    val continueWatchingSortMode: ContinueWatchingSortMode,
    val watchedItemsVersion: List<com.nuvio.tv.domain.model.WatchedItem>,
    val hasLoadedRemoteProgress: Boolean
)

/**
 * Lightweight projection of [Meta] for CW pipeline caching.
 * Drops cast, crew, trailers, streams, release dates, and other heavy fields
 * that are never read by continue-watching or badge evaluation.
 */
internal data class CwMetaSummary(
    val id: String,
    val name: String,
    val poster: String?,
    val backdropUrl: String?,
    val logo: String?,
    val description: String?,
    val genres: List<String>,
    val releaseInfo: String?,
    val imdbRating: Float?,
    val language: String?,
    val country: String?,
    val videos: List<CwVideoSummary>,
    val tvdbOrder: Boolean = false,
    val tvdbPending: Boolean = false
) {
    fun watchableEpisodes(): List<CwVideoSummary> {
        if (tvdbOrder) {
            val allowed = videos.map { it.asTvdbVideo() }.watchableEpisodes().mapTo(mutableSetOf()) { it.episodeListKey }
            return videos.filter { it.asTvdbVideo().episodeListKey in allowed }
        }
        val candidates = videos.filter { it.season != null && it.episode != null && (it.season ?: 0) > 0 }
        val clock = java.time.Clock.systemDefaultZone()
        fun isFutureRelease(raw: String?): Boolean = isEpisodeReleaseAired(raw, clock) == false
        val unavailableSeasons = candidates.groupBy { it.season }
            .filter { (_, eps) ->
                val first = eps.minByOrNull { it.episode ?: Int.MAX_VALUE } ?: return@filter false
                if (first.available == false) return@filter true
                isFutureRelease(first.released)
            }.keys
        return candidates
            .filter { it.season !in unavailableSeasons }
            .filter { it.available != false && !isFutureRelease(it.released) }
    }

    /**
     * Returns the start-of-day (00:00 UTC) epochMs of the earliest upcoming season's
     * first episode release date minus 7 days, or null if no upcoming seasons are known.
     * Subtracts 7 days so revalidation triggers a week before the premiere,
     * allowing the countdown badge ("Airs in X days") to appear in CW.
     * Uses start-of-day so revalidation triggers right after midnight, not at
     * the exact broadcast time.
     */
    fun earliestUpcomingSeasonMs(): Long? {
        val today = java.time.LocalDate.now()
        val sevenDaysMs = 7L * 24 * 60 * 60 * 1000
        val candidates = videos.filter { (it.season ?: 0) > 0 }
        return candidates.groupBy { it.season }
            .mapNotNull { (_, eps) ->
                val first = eps.minByOrNull { it.episode ?: Int.MAX_VALUE } ?: return@mapNotNull null
                if (first.available == false) return@mapNotNull null
                val date = parseEpisodeReleaseDate(first.released)
                if (date == null) return@mapNotNull null
                if (date.isAfter(today)) {
                    val premiereMs = date.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    // Trigger revalidation 7 days before premiere so countdown badge shows up
                    (premiereMs - sevenDaysMs).coerceAtLeast(System.currentTimeMillis())
                } else null
            }
            .minOrNull()
    }

    /**
     * Earliest not-yet-aired episode release instant (mid-season or new season).
     * Used as a revalidation deadline so currently-airing "caught up" series are
     * re-checked the day a new episode drops, instead of waiting the default 7-day TTL.
     */
    fun earliestUpcomingEpisodeMs(now: Instant = Instant.now()): Long? {
        return videos
            .asSequence()
            .filter { (it.season ?: 0) > 0 && it.available != false }
            .mapNotNull { video -> parseEpisodeReleaseInstant(video.released) }
            .filter { it.isAfter(now) }
            .minOrNull()
            ?.toEpochMilli()
    }

    /** Best revalidation deadline: next episode air time, else next-season window. */
    fun earliestRevalidationMs(now: Instant = Instant.now()): Long? =
        listOfNotNull(earliestUpcomingEpisodeMs(now), earliestUpcomingSeasonMs()).minOrNull()
}

internal data class CwVideoSummary(
    val id: String,
    val title: String?,
    val released: String?,
    val thumbnail: String?,
    val season: Int?,
    val episode: Int?,
    val overview: String?,
    val available: Boolean? = null,
    val rating: Double? = null,
    val episodeIdentity: com.nuvio.tv.domain.model.EpisodeIdentity? = null
)

private fun Meta.toCwSummary(): CwMetaSummary = CwMetaSummary(
    id = id,
    name = name,
    poster = poster,
    backdropUrl = backdropUrl,
    logo = logo,
    description = description,
    genres = genres,
    releaseInfo = releaseInfo,
    imdbRating = imdbRating,
    language = language,
    country = country,
    videos = videos.map { v ->
        CwVideoSummary(
            id = v.id,
            title = v.title,
            released = v.released,
            thumbnail = v.thumbnail,
            season = v.season,
            episode = v.episode,
            overview = v.overview,
            available = v.available,
            rating = v.rating,
            episodeIdentity = v.episodeIdentity
        )
    },
    tvdbOrder = episodeOrder?.effectiveType != null,
    tvdbPending = episodeOrder != null && episodeOrder.effectiveType == null
)

private data class NextUpTmdbData(
    val thumbnail: String?,
    val backdrop: String?,
    val poster: String?,
    val logo: String?,
    val name: String?,
    val episodeTitle: String?,
    val airDate: String?,
    val overview: String?,
    val showDescription: String?,
    val rating: Double?,
    val contentLanguage: String? = null
)

internal data class NextUpResolution(
    val season: Int,
    val episode: Int,
    val videoId: String,
    val episodeTitle: String?,
    val released: String?,
    val hasAired: Boolean,
    val airDateLabel: String?,
    val lastWatched: Long,
    val video: CwVideoSummary,
    val offeredEpisodeWatchedAt: Long?
)

private data class NextUpReleaseState(
    val sortTimestamp: Long,
    val releaseTimestamp: Long?,
    val isReleaseAlert: Boolean,
    val isNewSeasonRelease: Boolean
)

private class CwDebugSession {
    fun markPhase(value: String) = Unit
    fun logStart(
        snapshot: ContinueWatchingSettingsSnapshot,
        recentItemsCount: Int,
        recentSeedsCount: Int,
        cutoffMs: Long?
    ) = Unit
    fun recordInProgressCount(count: Int) = Unit
    fun recordNextUpBuildComplete(count: Int, elapsedMs: Long) = Unit
    fun recordLightweightRendered(count: Int, elapsedMs: Long) = Unit
    fun recordPartialRendered(count: Int, elapsedMs: Long) = Unit
    fun recordEnrichmentDelay(delayMs: Long) = Unit
    fun recordEnrichmentComplete(elapsedMs: Long, changed: Boolean) = Unit
    fun recordMetaCacheHit(progress: WatchProgress) = Unit
    fun recordMetaAttempt(
        progress: WatchProgress,
        type: String,
        candidateId: String,
        elapsedMs: Long,
        outcome: String
    ) = Unit
    fun recordMetaResolveFinished(
        progress: WatchProgress,
        elapsedMs: Long,
        success: Boolean,
        attempts: Int
    ) = Unit
    fun recordMetaTimeout() = Unit
    fun recordMetaError() = Unit
    fun recordTmdbIdLookup(progress: WatchProgress, candidateCount: Int, resolved: Boolean, elapsedMs: Long) = Unit
    fun recordTmdbIdCacheHit(progress: WatchProgress, resolved: Boolean) = Unit
    fun recordTmdbCall(kind: String, elapsedMs: Long, success: Boolean) = Unit
    fun recordNextUpAttempt(progress: WatchProgress) = Unit
    fun recordNextUpResult(progress: WatchProgress, reason: String, elapsedMs: Long, resolved: Boolean) = Unit
    fun recordNextUpCacheHit(progress: WatchProgress, resolved: Boolean, showUnairedNextUp: Boolean) = Unit
    fun logSummary(cancelled: Boolean = false) = Unit
}

@OptIn(kotlinx.coroutines.FlowPreview::class)
internal fun HomeViewModel.loadContinueWatchingPipeline() {
    cwPipelineJob?.cancel()
    cwPipelineJob = viewModelScope.launchWhenCwPlaybackIdle(Dispatchers.Default) {
        combine(
            continueWatchingRepository.settledProgress,
            combine(
                traktSettingsDataStore.continueWatchingDaysCap,
                traktSettingsDataStore.dismissedNextUpKeys,
                layoutPreferenceDataStore.showUnairedNextUp,
                layoutPreferenceDataStore.nextUpFromFurthestEpisode,
                layoutPreferenceDataStore.continueWatchingSortMode
            ) { daysCap, dismissedNextUp, showUnairedNextUp, nextUpFromFurthest, sortMode ->
                arrayOf(daysCap, dismissedNextUp, showUnairedNextUp, nextUpFromFurthest, sortMode)
            },
            cwPipelineRefreshTrigger,
            // A history edit can finish after its seed was emitted. Resolve the new
            // projection even if the remaining history and settings no longer change.
            continueWatchingRepository.projection.filterNotNull().map { it.epoch }.distinctUntilChanged(),
            cwOptimisticRewatchRuns
        ) { progressSnapshot, settingsSnapshot, _, _, pendingRuns ->
            val items = progressSnapshot.items
            val nextUpSeeds = if (pendingRuns.isEmpty()) progressSnapshot.seeds else progressSnapshot.seeds.map { seed ->
                val pending = seed.rewatchRun?.let { pendingRuns[it.contentId] } ?: return@map seed
                // An unconfirmed native episode number cannot identify a split or combined TVDB episode.
                val selected = tvdbOrderStore?.selected(progressSnapshot.lease.profileId, listOf(seed.contentId))
                if (selected != null) seed else seed.withPendingRewatchMark(pending)
            }
            @Suppress("UNCHECKED_CAST")
            val daysCap = settingsSnapshot[0] as Int
            val dismissedNextUp = withoutLiveRewatchDismissals(
                settingsSnapshot[1] as Set<String>,
                nextUpSeeds.mapNotNull { it.rewatchRun }
            )
            val showUnairedNextUp = settingsSnapshot[2] as Boolean
            val nextUpFromFurthestEpisode = settingsSnapshot[3] as Boolean
            val continueWatchingSortMode = settingsSnapshot[4] as ContinueWatchingSortMode
            ContinueWatchingSettingsSnapshot(
                lease = progressSnapshot.lease,
                items = items,
                nextUpSeeds = nextUpSeeds,
                daysCap = daysCap,
                dismissedNextUp = dismissedNextUp,
                showUnairedNextUp = showUnairedNextUp,
                nextUpFromFurthestEpisode = nextUpFromFurthestEpisode,
                continueWatchingSortMode = continueWatchingSortMode,
                watchedItemsVersion = progressSnapshot.watched,
                hasLoadedRemoteProgress = true
            )
        }.debounce(CW_PROGRESS_DEBOUNCE_MS).collectLatest { snapshot ->
            coroutineScope {
            val debug = CwDebugSession()
            val pipelineProfileId = profileManager.activeProfileId.value
            val projection = continueWatchingRepository.snapshot()
            if (snapshot.lease.profileId != projection.profileId || snapshot.lease.source != projection.source) return@coroutineScope
            val pipelineLease = continueWatchingRepository.nextUpLease(projection, snapshot.nextUpFromFurthestEpisode)
                ?: return@coroutineScope
            val pendingEpisodes = projection.members.filterValues { it.nextUp?.chooseEpisode == true }.keys
            if (pipelineLease.profileId != pipelineProfileId) return@coroutineScope
            try {
                debug.markPhase("filter-snapshot")
                val cycleStartMs = SystemClock.elapsedRealtime()
                val useTrackingProvider = watchProgressRepository.hasActiveTrackingProgressProvider()
                val items = snapshot.items
                val nextUpSeeds = snapshot.nextUpSeeds
                val daysCap = snapshot.daysCap
                val dismissedNextUp = snapshot.dismissedNextUp
                val showUnairedNextUp = snapshot.showUnairedNextUp
                val nextUpFromFurthestEpisode = snapshot.nextUpFromFurthestEpisode
                val continueWatchingSortMode = snapshot.continueWatchingSortMode
                val cutoffMs = watchProgressRepository.activeProviderContinueWatchingCutoffEpochMs(
                    daysCap = daysCap,
                    nowEpochMs = System.currentTimeMillis()
                )
                val latestActivity = com.nuvio.tv.domain.model.latestShowActivity(items, nextUpSeeds, snapshot.watchedItemsVersion)
                fun inWindow(id: String, lastWatched: Long, releaseAlert: Boolean = false) =
                    cutoffMs == null || lastWatched >= cutoffMs || (latestActivity[id] ?: 0L) >= cutoffMs || releaseAlert

                val recentItems = items
                    .asSequence()
                    .filter { progress -> cutoffMs == null || progress.lastWatched >= cutoffMs }
                    .sortedByDescending { it.lastWatched }
                    .take(CW_MAX_RECENT_PROGRESS_ITEMS)
                    .toList()

                val recentNextUpSeeds = nextUpSeeds
                    .asSequence()
                    .filter { progress -> inWindow(progress.contentId, progress.lastWatched) }
                    .sortedByDescending { latestActivity[it.contentId] ?: it.lastWatched }
                    .take(CW_MAX_RECENT_PROGRESS_ITEMS)
                    .toList()
                // All series that still have at least one watched-episode seed.
                // Used to drop cached next-up items for series whose episodes
                // have been fully unmarked as watched.
                val activeSeedContentIds = nextUpSeeds
                    .mapTo(mutableSetOf()) { it.contentId }
                // Evict in-memory next-up caches for series that lost all seeds
                // (e.g. user unmarked all episodes as watched).
                // Skip eviction when seeds haven't loaded yet to avoid wiping
                // valid cached items before Trakt responds.
                if (snapshot.hasLoadedRemoteProgress) {
                    synchronized(discoveredOlderNextUpItems) {
                        discoveredOlderNextUpItems.removeAll { it.info.contentId !in activeSeedContentIds }
                    }
                    synchronized(cwEnrichedNextUpOverlay) {
                        cwEnrichedNextUpOverlay.keys.removeAll { it !in activeSeedContentIds }
                        cwDiskSeededNextUpOverlayIds.retainAll(activeSeedContentIds)
                    }
                }

                debug.logStart(
                    snapshot = snapshot,
                    recentItemsCount = recentItems.size,
                    recentSeedsCount = recentNextUpSeeds.size,
                    cutoffMs = cutoffMs
                )

                // Load cached CW snapshots for instant render before Trakt responds
                val cachedProjection = cwEnrichmentCache.getSnapshot()
                val cachedNextUp = cachedProjection.nextUp
                val cachedInProgress = cachedProjection.inProgress
                // Build enrichment lookup from cached snapshots (replaces old CwEnrichmentEntry)
                val cachedEnrichmentFromInProgress = cachedInProgress.associateBy { it.contentId }
                val cachedEnrichmentFromNextUp = cachedNextUp.associateBy { it.contentId }

                // Seed the in-memory enrichment overlay from disk cache on first cycle
                // so that fresh builds use enriched titles/thumbnails from the start.
                if (cwEnrichedNextUpOverlay.isEmpty() && cachedNextUp.isNotEmpty()) {
                    cachedNextUp.forEach { cached ->
                        cwDiskSeededNextUpOverlayIds.add(cached.contentId)
                        cwEnrichedNextUpOverlay[cached.contentId] = NextUpInfo(
                            contentId = cached.contentId,
                            contentType = cached.contentType,
                            name = cached.name,
                            poster = cached.poster,
                            backdrop = cached.backdrop,
                            logo = cached.logo,
                            videoId = cached.videoId,
                            season = cached.season,
                            episode = cached.episode,
                            episodeTitle = cached.episodeTitle,
                            episodeDescription = cached.episodeDescription,
                            thumbnail = cached.thumbnail,
                            released = cached.released,
                            hasAired = cached.hasAired,
                            airDateLabel = cached.airDateLabel,
                            lastWatched = cached.lastWatched,
                            imdbRating = cached.imdbRating,
                            genres = cached.genres,
                            releaseInfo = cached.releaseInfo,
                            sortTimestamp = cached.sortTimestamp,
                            releaseTimestamp = cached.releaseTimestamp,
                            isReleaseAlert = cached.isReleaseAlert,
                            isNewSeasonRelease = cached.isNewSeasonRelease,
                            offeredEpisodeWatchedAt = cached.offeredEpisodeWatchedAt,
                            seedSeason = cached.seedSeason,
                            seedEpisode = cached.seedEpisode, tvdbEpisodeId = cached.tvdbEpisodeId, tvdbContext = cached.tvdbContext,
                            contentLanguage = cached.contentLanguage
                        )
                    }
                }
                // Compare before resolving or merging cards: a stale pause must not
                // suppress a lookup, occupy the cached row, or hide the resolved episode.
                val completedAt = (items.asSequence() + nextUpSeeds.asSequence())
                    .filter { isSeriesTypeCW(it.contentType) && shouldUseAsCompletedSeed(it) }
                    .groupingBy { it.contentId }.fold(Long.MIN_VALUE) { latest, episode ->
                        maxOf(latest, episode.completionActivityAt())
                    }
                val inProgressOnly = buildList {
                    val liveInProgress = deduplicateInProgress(
                        recentItems.filter { progress ->
                            projection.members[progress.contentId]?.inProgress != null && progress.isResumableForContinueWatching() &&
                                progress.lastWatched >= (completedAt[progress.contentId] ?: Long.MIN_VALUE)
                        }
                    )
                    if (liveInProgress.isNotEmpty()) {
                        liveInProgress.forEach { progress ->
                            val cached = cachedEnrichmentFromInProgress[progress.contentId]
                            val displayProgress = if (cached != null && (cached.backdrop != null || cached.poster != null || cached.logo != null || cached.name.isNotBlank())) {
                                val sameEpisode = cached.season == progress.season && cached.episode == progress.episode
                                progress.copy(
                                    backdrop = cached.backdrop ?: progress.backdrop,
                                    poster = cached.poster ?: progress.poster,
                                    logo = cached.logo ?: progress.logo,
                                    name = cached.name.takeIf { it.isNotBlank() } ?: progress.name,
                                    episodeTitle = if (sameEpisode) (progress.episodeTitle ?: cached.episodeTitle) else progress.episodeTitle,
                                    videoId = if (sameEpisode) (progress.videoId.takeIf { it.isNotBlank() } ?: cached.videoId) else progress.videoId
                                )
                            } else {
                                progress
                            }
                            add(
                                ContinueWatchingItem.InProgress(
                                    progress = displayProgress,
                                    episodeThumbnail = cached?.episodeThumbnail,
                                    episodeDescription = cached?.episodeDescription,
                                    episodeImdbRating = cached?.episodeImdbRating,
                                    genres = cached?.genres ?: emptyList(),
                                    releaseInfo = cached?.releaseInfo,
                                    contentLanguage = cached?.contentLanguage
                                )
                            )
                        }
                    }
                    if (
                        shouldRestoreCachedInProgress(
                            hasLiveInProgress = liveInProgress.isNotEmpty(),
                            hasActiveTrackingProvider = useTrackingProvider,
                            hasCachedInProgress = cachedInProgress.isNotEmpty(),
                            hasProviderItems = items.isNotEmpty(),
                            hasLoadedRemoteProgress = snapshot.hasLoadedRemoteProgress
                        )
                    ) {
                        cachedInProgress.forEach { cached ->
                            if (cached.lastWatched < (completedAt[cached.contentId] ?: Long.MIN_VALUE)) return@forEach
                            if (cutoffMs != null && cached.lastWatched < cutoffMs) return@forEach
                            val original = cachedProjection.members[cached.contentId]?.progress
                            if (original?.isResumableForContinueWatching() == false) return@forEach
                            if (original == null && cached.tvdbContext == null &&
                                !cached.homeCard().progress.isResumableForContinueWatching()) return@forEach
                            add(
                                ContinueWatchingItem.InProgress(
                                    progress = WatchProgress(
                                        contentId = cached.contentId,
                                        contentType = cached.contentType,
                                        name = cached.name,
                                        poster = cached.poster,
                                        backdrop = cached.backdrop,
                                        logo = cached.logo,
                                        videoId = cached.videoId,
                                        season = cached.season,
                                        episode = cached.episode,
                                        episodeTitle = cached.episodeTitle,
                                        position = cached.position,
                                        duration = cached.duration,
                                        lastWatched = cached.lastWatched,
                                        progressPercent = cached.progressPercent, tvdbContext = cached.tvdbContext
                                    ),
                                    episodeThumbnail = cached.episodeThumbnail,
                                    episodeDescription = cached.episodeDescription,
                                    episodeImdbRating = cached.episodeImdbRating,
                                    genres = cached.genres,
                                    releaseInfo = cached.releaseInfo
                                )
                            )
                        }
                    }
                }
                debug.recordInProgressCount(inProgressOnly.size)

                debug.markPhase("render-in-progress")
                // Render in-progress items + cached next-up immediately
                val currentSeedByContentId = nextUpSeeds
                    .filter { it.season != null && it.episode != null }
                    .associateBy({ it.contentId }, { (it.season!! to it.episode!!) })
                val cachedNextUpItems = cachedNextUp.mapNotNull { cached ->
                    // Skip if this show is already in-progress (suppression)
                    if (inProgressOnly.any { it.progress.contentId == cached.contentId }) return@mapNotNull null
                    // Skip dismissed items
                    if (nextUpDismissKey(cached.contentId, cached.seedSeason, cached.seedEpisode) in dismissedNextUp) return@mapNotNull null
                    // Recalculate release alert flags from persisted timestamps so that
                    // badges appear correctly even when the cache was written before the
                    // new season aired (fixes stale isNewSeasonRelease/isReleaseAlert/hasAired).
                    val (freshHasAired, freshIsReleaseAlert, freshIsNewSeasonRelease) = recalculateCachedReleaseBadge(cached)
                    if (!inWindow(cached.contentId, maxOf(cached.lastWatched, cached.latestSeriesActivity ?: 0L), freshIsReleaseAlert)) return@mapNotNull null
                    // Respect "show unaired" setting (use recalculated hasAired)
                    if (!freshHasAired && !showUnairedNextUp) return@mapNotNull null
                    // Drop if the series no longer has any watched-episode seeds
                    // (e.g. user unmarked all episodes as watched).
                    if (snapshot.hasLoadedRemoteProgress && cached.contentId !in activeSeedContentIds) return@mapNotNull null
                    // Skip fully-watched shows unless:
                    // - the cached item is an unaired upcoming episode (new season in 7-day window)
                    // - the series has an active seed (user is rewatching)
                    if (cached.contentId in fullyWatchedSeriesIds.fullyWatchedSeriesIds.value) {
                        if (freshHasAired && cached.contentId !in activeSeedContentIds) return@mapNotNull null
                    }
                    val currentSeed = currentSeedByContentId[cached.contentId]
                    if (currentSeed != null && cached.seedSeason != null && cached.seedEpisode != null) {
                        val (curSeason, curEpisode) = currentSeed
                        val seedAdvanced = curSeason > cached.seedSeason ||
                            (curSeason == cached.seedSeason && curEpisode > cached.seedEpisode)
                        if (seedAdvanced) return@mapNotNull null
                    }
                    ContinueWatchingItem.NextUp(
                        info = NextUpInfo(
                            contentId = cached.contentId,
                            contentType = cached.contentType,
                            name = cached.name,
                            poster = cached.poster,
                            backdrop = cached.backdrop,
                            logo = cached.logo,
                            videoId = cached.videoId,
                            season = cached.season,
                            episode = cached.episode,
                            episodeTitle = cached.episodeTitle,
                            episodeDescription = cached.episodeDescription,
                            thumbnail = cached.thumbnail,
                            released = cached.released,
                            hasAired = freshHasAired,
                            airDateLabel = cached.airDateLabel,
                            lastWatched = cached.lastWatched, latestSeriesActivity = cached.latestSeriesActivity,
                            imdbRating = cached.imdbRating,
                            genres = cached.genres,
                            releaseInfo = cached.releaseInfo,
                            sortTimestamp = if (freshIsReleaseAlert && cached.releaseTimestamp != null) cached.releaseTimestamp else cached.lastWatched,
                            releaseTimestamp = cached.releaseTimestamp,
                            isReleaseAlert = freshIsReleaseAlert,
                            isNewSeasonRelease = freshIsNewSeasonRelease,
                            offeredEpisodeWatchedAt = cached.offeredEpisodeWatchedAt,
                            seedSeason = cached.seedSeason,
                            seedEpisode = cached.seedEpisode, tvdbEpisodeId = cached.tvdbEpisodeId, tvdbContext = cached.tvdbContext,
                            contentLanguage = cached.contentLanguage
                        ), chooseEpisode = cached.chooseEpisode
                    )
                }
                debug.markPhase("build-next-up")
                val nextUpStartMs = SystemClock.elapsedRealtime()
                val publishedPartialNextUpCount = AtomicInteger(0)
                val partialPublishMutex = Mutex()
                val nextUpItems = buildLightweightNextUpItems(
                    pipelineLease = pipelineLease,
                    nextUpSeeds = recentNextUpSeeds,
                    pendingEpisodes = pendingEpisodes,
                    inProgressItems = inProgressOnly,
                    dismissedNextUp = dismissedNextUp,
                    showUnairedNextUp = showUnairedNextUp,
                    nextUpFromFurthestEpisode = nextUpFromFurthestEpisode,
                    debug = debug,
                    onPartialUpdate = { partialNextUpItems ->
                        partialPublishMutex.withLock {
                            val partialCount = partialNextUpItems.size
                            if (partialCount > publishedPartialNextUpCount.get()) {
                                publishedPartialNextUpCount.set(partialCount)
                                val freshIds = partialNextUpItems.map { it.info.contentId }.toSet()
                                val cachedPartialNextUp = partialNextUpItems.map { nextUp ->
                                    val cached = cachedEnrichmentFromNextUp[nextUp.info.contentId]
                                    if (cached != null && cached.season == nextUp.info.season && cached.episode == nextUp.info.episode) {
                                        nextUp.copy(info = nextUp.info.copy(
                                            thumbnail = nextUp.info.thumbnail ?: cached.thumbnail,
                                            backdrop = cached.backdrop ?: nextUp.info.backdrop,
                                            poster = cached.poster ?: nextUp.info.poster,
                                            logo = cached.logo ?: nextUp.info.logo,
                                            name = cached.name.takeIf { it.isNotBlank() } ?: nextUp.info.name,
                                            contentLanguage = nextUp.info.contentLanguage ?: cached.contentLanguage
                                        ))
                                    } else nextUp
                                }
                                // Keep cached next-up items for series not yet processed
                                // by the fresh pipeline so they don't disappear mid-build.
                                val retainedCached = cachedNextUpItems.filter {
                                    it.info.contentId !in freshIds
                                }
                                val partialItems = applyContinueWatchingEnrichmentOverlay(
                                    mergeContinueWatchingItems(
                                        inProgressItems = inProgressOnly,
                                        nextUpItems = cachedPartialNextUp + retainedCached,
                                        mode = continueWatchingSortMode
                                    )
                                )
                                val (partialMain, partialUpcoming) = splitUpcomingItems(partialItems, continueWatchingSortMode)
                                publishCwEnrichment(pipelineLease, partialMain + partialUpcoming)
                                debug.recordPartialRendered(
                                    count = partialItems.size,
                                    elapsedMs = SystemClock.elapsedRealtime() - cycleStartMs
                                )
                            }
                        }
                    }
                )
                debug.recordNextUpBuildComplete(
                    count = nextUpItems.size,
                    elapsedMs = SystemClock.elapsedRealtime() - nextUpStartMs
                )

                // Badge evaluation is handled exclusively by publishBadgeUpdate below,
                // which uses getWatchedShowEpisodes() as the single source of truth.
                // No seed-based heuristics here.
                val allWatchedItems = snapshot.watchedItemsVersion
                // Badges reuse episode catalogues loaded for CW. Opening a show's details
                // also validates its badge; never download all watched history just for badges.
                launch(Dispatchers.IO) {
                    cwLastShowIdSiblings = watchProgressRepository.getShowIdSiblings()
                    publishBadgeUpdate(watchProgressRepository.getWatchedShowEpisodes())
                }

                // --- CW next-up injection ---
                // Discover next-up items for older seeds and inject release alerts into CW.
                // Hidden (dropped) shows are already filtered out by observeWatchedShowSeeds().
                val conclusivelyProcessedOlderContentIds = ConcurrentHashMap.newKeySet<String>()
                val resolvedOlderNextUpContentIds = ConcurrentHashMap.newKeySet<String>()
                if (true) {
                    val allSeedContentIds = nextUpSeeds
                        .filter { isSeriesTypeCW(it.contentType) && it.season != null && it.episode != null }
                        .map { it.contentId }
                        .toSet()
                    // Include seeds that were in the recent window but didn't fit
                    // into CW_MAX_NEXT_UP_LOOKUPS — they were never processed by
                    // buildLightweightNextUpItems and need async resolution.
                    val processedContentIds = synchronized(cwLastProcessedNextUpContentIds) {
                        cwLastProcessedNextUpContentIds.toSet()
                    }
                    cwProcessedOlderSeedContentIds.keys.retainAll(allSeedContentIds)
                    val uncachedOlderSeedIds = allSeedContentIds - processedContentIds
                    if (uncachedOlderSeedIds.isNotEmpty()) {
                        val seedsFromNextUp = nextUpSeeds
                            .filter { it.contentId in uncachedOlderSeedIds }
                            .filter { isSeriesTypeCW(it.contentType) && it.season != null && it.episode != null && it.season != 0 }
                            .filter { shouldUseAsCompletedSeed(it) }
                        val seedsFromWatchedItems = uncachedOlderSeedIds
                            .filter { contentId -> seedsFromNextUp.none { it.contentId == contentId } }
                            .mapNotNull { contentId ->
                                val latestEpisode = allWatchedItems
                                    .filter { it.contentId == contentId && it.season != null && it.episode != null }
                                    .maxWithOrNull(compareBy({ it.season }, { it.episode }))
                                    ?: return@mapNotNull null
                                WatchProgress(
                                    contentId = contentId,
                                    contentType = "series",
                                    name = latestEpisode.title,
                                    poster = null, backdrop = null, logo = null,
                                    videoId = contentId,
                                    season = latestEpisode.season,
                                    episode = latestEpisode.episode,
                                    episodeTitle = null,
                                    position = 1L, duration = 1L,
                                    lastWatched = latestEpisode.watchedAt,
                                    progressPercent = 100f
                                )
                            }
                        val uncachedSeeds = (seedsFromNextUp + seedsFromWatchedItems)
                            .groupBy { it.contentId }
                            .mapNotNull { (_, items) -> choosePreferredNextUpSeed(items, nextUpFromFurthestEpisode) }
                        if (uncachedSeeds.isNotEmpty()) {
                            launch(Dispatchers.IO) {
                                // Older release discovery is useful, but is not needed to render
                                // the current row. Let the visible visit settle before starting.
                                delay(30_000L)
                                // Process sequentially with yielding to avoid CPU/GC spikes.
                                // Emit partial updates every few resolved items so user sees
                                // new CW entries appearing progressively.
                                val discoveredNextUpItems = mutableListOf<ContinueWatchingItem.NextUp>()
                                val resolvedSeedKeys = mutableMapOf<String, String>()
                                var resolvedSinceLastEmit = 0
                                for (seed in uncachedSeeds) {
                                    val seedKey = buildNextUpSeedCacheKey(seed, showUnairedNextUp)
                                    val processedKey = "$seedKey|$daysCap|${inWindow(seed.contentId, seed.lastWatched)}"
                                    if (seed.contentId !in pendingEpisodes &&
                                        (cwProcessedOlderSeedContentIds[seed.contentId] == processedKey ||
                                            fullyWatchedSeriesIds.isSeedValidationFresh(seed.contentId, seedKey))) continue
                                    var identityPending = false
                                    val item = buildNextUpItem(
                                        pipelineLease = pipelineLease,
                                        progress = seed,
                                        showUnairedNextUp = showUnairedNextUp,
                                        recheckEpisode = seed.contentId in pendingEpisodes,
                                        onPendingIdentity = { identityPending = true }
                                    ).also { resolved ->
                                        logSimklAsyncNextUpResolution(
                                            seed = seed,
                                            resolved = resolved,
                                            watchedItems = allWatchedItems
                                        )
                                    }
                                    if (item != null) {
                                        resolvedSeedKeys[seed.contentId] = processedKey
                                        conclusivelyProcessedOlderContentIds += seed.contentId
                                        if (
                                            inWindow(item.info.contentId, item.info.lastWatched, item.info.isReleaseAlert)
                                        ) {
                                            resolvedOlderNextUpContentIds += seed.contentId
                                        }
                                        // Same mid-season case as the lightweight path.
                                        if (seed.contentId in fullyWatchedSeriesIds.fullyWatchedSeriesIds.value &&
                                            fullyWatchedNextUpAction(item.info.hasAired) ==
                                            FullyWatchedNextUpAction.KEEP_AND_CLEAR_BADGE
                                        ) {
                                            clearStaleFullyWatchedForAiredNextUp(
                                                contentId = seed.contentId,
                                                nextSeason = item.info.season,
                                                nextEpisode = item.info.episode
                                            )
                                        }
                                        discoveredNextUpItems.add(item)
                                        resolvedSinceLastEmit++
                                        if (resolvedSinceLastEmit >= 3) {
                                            resolvedSinceLastEmit = 0
                                            // Partial emit: inject discovered items into UI.
                                            // Items within the daysCap window are injected normally.
                                            // Items outside the window are only injected if they're release alerts.
                                            val partialToInject = if (cutoffMs != null) {
                                                discoveredNextUpItems.filter { item ->
                                                    inWindow(item.info.contentId, item.info.lastWatched, item.info.isReleaseAlert)
                                                }
                                            } else {
                                                discoveredNextUpItems.toList()
                                            }
                                            if (partialToInject.isNotEmpty()) {
                                                applyConclusiveOlderNextUpResults(
                    pipelineLease = pipelineLease,
                                                    resolvedItems = partialToInject,
                                                    conclusivelyProcessedContentIds =
                                                        conclusivelyProcessedOlderContentIds.toSet(),
                                                    dismissedNextUpKeys = dismissedNextUp,
                                                    sortMode = continueWatchingSortMode,
                                                    pipelineProfileId = pipelineProfileId,
                                                    persistSnapshot = false
                                                )
                                            }
                                        }
                                    } else {
                                        if (identityPending) {
                                            cwProcessedOlderSeedContentIds.remove(seed.contentId)
                                            continue
                                        }
                                        // No next-up — mark as validated with smart deadline
                                        // ONLY if meta was actually resolved (confirming no next episode).
                                        // If meta was unavailable (network error), skip marking to avoid
                                        // incorrectly removing the series from Continue Watching.
                                        val metaWasResolved = synchronized(cwMetaCache) {
                                            cwMetaCache["${seed.contentType}:${seed.contentId}"]
                                                ?: cwMetaCache["series:${seed.contentId}"]
                                                ?: cwMetaCache["tv:${seed.contentId}"]
                                        } != null
                                        if (metaWasResolved) {
                                            conclusivelyProcessedOlderContentIds += seed.contentId
                                            val resolvedItemsToRetain = if (cutoffMs != null) {
                                                discoveredNextUpItems.filter { resolvedItem ->
                                                    inWindow(resolvedItem.info.contentId, resolvedItem.info.lastWatched, resolvedItem.info.isReleaseAlert)
                                                }
                                            } else {
                                                discoveredNextUpItems.toList()
                                            }
                                            applyConclusiveOlderNextUpResults(
                    pipelineLease = pipelineLease,
                                                resolvedItems = resolvedItemsToRetain,
                                                conclusivelyProcessedContentIds =
                                                    conclusivelyProcessedOlderContentIds.toSet(),
                                                dismissedNextUpKeys = dismissedNextUp,
                                                sortMode = continueWatchingSortMode,
                                                pipelineProfileId = pipelineProfileId,
                                                persistSnapshot = false
                                            )
                                            val nextContentMs = cwBadgeNextSeasonMs[seed.contentId]
                                            val deadline = noNextUpRecheckAt(nextContentMs, System.currentTimeMillis())
                                            fullyWatchedSeriesIds.updateWithValidation(
                                                fullyWatchedSeriesIds.fullyWatchedSeriesIds.value,
                                                setOf(seed.contentId), mapOf(seed.contentId to deadline),
                                                nextUpSeeds = mapOf(seed.contentId to seedKey)
                                            )
                                        }
                                    }
                                    kotlinx.coroutines.yield()
                                }

                                // Re-run badge evaluation with episode caches populated
                                // by buildNextUpItem — picks up fully-watched series
                                // discovered during async inject and persists their
                                // deadlines so they're skipped on next launch.
                                val asyncWatchedEpisodes = watchProgressRepository.getWatchedShowEpisodes()
                                publishBadgeUpdate(asyncWatchedEpisodes)

                                if (conclusivelyProcessedOlderContentIds.isNotEmpty()) {
                                    val itemsToInject = if (cutoffMs != null) {
                                        discoveredNextUpItems.filter { item ->
                                            inWindow(item.info.contentId, item.info.lastWatched, item.info.isReleaseAlert)
                                        }
                                    } else {
                                        discoveredNextUpItems.toList()
                                    }
                                    applyConclusiveOlderNextUpResults(
                    pipelineLease = pipelineLease,
                                        resolvedItems = itemsToInject,
                                        conclusivelyProcessedContentIds =
                                            conclusivelyProcessedOlderContentIds.toSet(),
                                        dismissedNextUpKeys = dismissedNextUp,
                                        sortMode = continueWatchingSortMode,
                                        pipelineProfileId = pipelineProfileId,
                                        persistSnapshot = true
                                    )
                                    // Playback can cancel a partial batch. Only skip seeds after settlement.
                                    cwProcessedOlderSeedContentIds.putAll(resolvedSeedKeys)
                                }
                            }
                        }
                    }
                }

                debug.markPhase("merge-lightweight")
                // Include previously discovered older next-up items so they survive collectLatest restarts.
                val persistedOlderItems = synchronized(discoveredOlderNextUpItems) {
                    discoveredOlderNextUpItems.toList()
                }
                // Preserve cached next-up items from disk until async inject re-verifies them.
                // Drop items whose series no longer has any watched-episode seeds (only if seeds have loaded).
                val cachedOlderNextUp = cachedNextUp
                    .filter { !snapshot.hasLoadedRemoteProgress || it.contentId in activeSeedContentIds }
                    .map { cached ->
                        val (freshHasAired, freshIsReleaseAlert, freshIsNewSeasonRelease) = recalculateCachedReleaseBadge(cached)
                        ContinueWatchingItem.NextUp(
                            info = NextUpInfo(
                                contentId = cached.contentId,
                                contentType = cached.contentType,
                                name = cached.name,
                                poster = cached.poster,
                                backdrop = cached.backdrop,
                                logo = cached.logo,
                                videoId = cached.videoId,
                                season = cached.season,
                                episode = cached.episode,
                                episodeTitle = cached.episodeTitle,
                                episodeDescription = cached.episodeDescription,
                                thumbnail = cached.thumbnail,
                                released = cached.released,
                                hasAired = freshHasAired,
                                airDateLabel = cached.airDateLabel,
                                lastWatched = cached.lastWatched,
                                imdbRating = cached.imdbRating,
                                genres = cached.genres,
                                releaseInfo = cached.releaseInfo,
                                sortTimestamp = if (freshIsReleaseAlert && cached.releaseTimestamp != null) cached.releaseTimestamp else cached.lastWatched,
                                releaseTimestamp = cached.releaseTimestamp,
                                isReleaseAlert = freshIsReleaseAlert,
                                isNewSeasonRelease = freshIsNewSeasonRelease,
                                offeredEpisodeWatchedAt = cached.offeredEpisodeWatchedAt,
                                seedSeason = cached.seedSeason,
                                seedEpisode = cached.seedEpisode, tvdbEpisodeId = cached.tvdbEpisodeId, tvdbContext = cached.tvdbContext,
                                contentLanguage = cached.contentLanguage
                            ), chooseEpisode = cached.chooseEpisode
                        )
                    }
                val recentIds = nextUpItems.map { it.info.contentId }.toSet()
                val inProgressIds = inProgressOnly.map { it.progress.contentId }.toSet()
                // Exclude cached older items for series that the fresh pipeline evaluated
                // but didn't produce a next-up for (e.g. fully watched series).
                val rejectedByFreshPipeline = synchronized(cwLastProcessedNextUpContentIds) {
                    cwLastProcessedNextUpContentIds.toSet()
                } - recentIds
                val olderToInclude = (persistedOlderItems + cachedOlderNextUp)
                    .distinctBy { it.info.contentId }
                    .filter {
                        val isCachedFromDisk = cachedOlderNextUp.any { c -> c.info.contentId == it.info.contentId }
                        val pass =
                            (!snapshot.hasLoadedRemoteProgress || it.info.contentId in activeSeedContentIds || isCachedFromDisk) &&
                            it.info.contentId !in recentIds &&
                            it.info.contentId !in inProgressIds &&
                            (
                                it.info.contentId !in conclusivelyProcessedOlderContentIds ||
                                    it.info.contentId in resolvedOlderNextUpContentIds
                            ) &&
                            // Reject items the fresh pipeline evaluated but produced no
                            // next-up for (e.g. fully watched series).  Cached-from-disk
                            // items survive only until the fresh pipeline processes their
                            // seed — once rejected there, they are removed immediately.
                            it.info.contentId !in rejectedByFreshPipeline &&
                            // Respect "show unaired" setting for all items including cached.
                            (it.info.hasAired || showUnairedNextUp) &&
                            nextUpDismissKey(it.info.contentId, it.info.seedSeason, it.info.seedEpisode) !in dismissedNextUp &&
                            !watchProgressRepository.isDroppedShow(it.info.contentId)
                        pass
                    }
                val allNextUpItems = nextUpItems + olderToInclude
                val freshContentIds = allNextUpItems.map { it.info.contentId }.toSet()
                val retainedFromCache = cachedNextUpItems.filter {
                    it.info.contentId !in freshContentIds &&
                        (
                            it.info.contentId !in conclusivelyProcessedOlderContentIds ||
                                it.info.contentId in resolvedOlderNextUpContentIds
                        ) &&
                        it.info.contentId !in rejectedByFreshPipeline &&
                        nextUpDismissKey(it.info.contentId, it.info.seedSeason, it.info.seedEpisode) !in dismissedNextUp
                }
                val finalNextUpItems = (allNextUpItems + retainedFromCache).mapNotNull { item ->
                    val info = item.info
                    val activity = latestActivity[info.contentId] ?: info.latestSeriesActivity
                    if (!inWindow(info.contentId, maxOf(info.lastWatched, activity ?: 0L), info.isReleaseAlert)) null
                    else if (activity != info.latestSeriesActivity) item.copy(info = info.copy(latestSeriesActivity = activity))
                    else item
                }
                val normalItems = applyContinueWatchingEnrichmentOverlay(
                    mergeContinueWatchingItems(
                        inProgressItems = inProgressOnly,
                        nextUpItems = finalNextUpItems.map { nextUp ->
                            val cached = cachedEnrichmentFromNextUp[nextUp.info.contentId]
                            if (cached != null && cached.season == nextUp.info.season && cached.episode == nextUp.info.episode) {
                                nextUp.copy(info = nextUp.info.copy(
                                    thumbnail = nextUp.info.thumbnail ?: cached.thumbnail,
                                    backdrop = cached.backdrop ?: nextUp.info.backdrop,
                                    poster = cached.poster ?: nextUp.info.poster,
                                    logo = cached.logo ?: nextUp.info.logo,
                                    name = cached.name.takeIf { it.isNotBlank() } ?: nextUp.info.name,
                                    episodeDescription = nextUp.info.episodeDescription ?: cached.episodeDescription,
                                    imdbRating = nextUp.info.imdbRating ?: cached.imdbRating,
                                    genres = nextUp.info.genres.ifEmpty { cached.genres },
                                    releaseInfo = nextUp.info.releaseInfo ?: cached.releaseInfo,
                                    contentLanguage = nextUp.info.contentLanguage ?: cached.contentLanguage
                                ))
                            } else nextUp
                        },
                        mode = continueWatchingSortMode
                    )
                )
                val (normalMain, normalUpcoming) = splitUpcomingItems(normalItems, continueWatchingSortMode)

                publishCwEnrichment(pipelineLease, normalMain + normalUpcoming)
                SimklContinueWatchingDisplayLogger.log(
                    buildSimklCwDisplayDiagnosticReport(
                        displayedItems = _uiState.value.continueWatchingItems + _uiState.value.upcomingItems,
                        liveProgress = items,
                        nextUpSeeds = nextUpSeeds,
                        watchedItems = allWatchedItems,
                        freshNextUpItems = nextUpItems,
                        olderResolvedNextUpItems = persistedOlderItems,
                        cachedNextUpItems = cachedNextUpItems,
                        preferFurthestEpisode = nextUpFromFurthestEpisode,
                        hasLoadedRemoteProgress = snapshot.hasLoadedRemoteProgress
                    )
                )
                debug.recordLightweightRendered(
                    count = normalItems.size,
                    elapsedMs = SystemClock.elapsedRealtime() - cycleStartMs
                )
                // Enrichment completion is not UI publication. Only the projection collector
                // resolves CW, after it has written the committed cards into Home state.

                // Rich metadata only runs after the final lightweight CW list is visible.
                // If TMDB enrichment is enabled for CW, skip grace period to avoid
                // visible flash of addon data being replaced by TMDB data.
                debug.markPhase("enrichment-grace")
                val tmdbEnrichCw = currentTmdbSettings.enabled && currentTmdbSettings.enrichContinueWatching
                val enrichmentDelayMs = if (tmdbEnrichCw) 0L else remainingContinueWatchingEnrichmentGraceMs()
                debug.recordEnrichmentDelay(enrichmentDelayMs)
                if (enrichmentDelayMs > 0L) {
                    delay(enrichmentDelayMs)
                }

                debug.markPhase("enrich-visible-items")
                val enrichStartMs = SystemClock.elapsedRealtime()
                val changed = enrichVisibleContinueWatchingItems(
                    finalItems = normalItems,
                    debug = debug,
                    pipelineProfileId = pipelineProfileId,
                    pipelineLease = pipelineLease
                )
                debug.recordEnrichmentComplete(
                    elapsedMs = SystemClock.elapsedRealtime() - enrichStartMs,
                    changed = changed
                )
                debug.markPhase("completed")
                debug.logSummary()
            } catch (cancelled: CancellationException) {
                debug.logSummary(cancelled = true)
                throw cancelled
            }
            }
        }
    }
}

internal fun deduplicateInProgress(items: List<WatchProgress>): List<WatchProgress> {
    val visible = ArrayList<WatchProgress>()
    val latest = LinkedHashMap<String, WatchProgress>()
    for (item in items) {
        if (!isSeriesTypeCW(item.contentType)) {
            visible.add(item)
            continue
        }
        val previous = latest[item.contentId]
        if (previous == null || item.lastWatched > previous.lastWatched) {
            // Stable timestamp ties use the input order of the winning episodes.
            if (previous != null) latest.remove(item.contentId)
            latest[item.contentId] = item
        }
    }
    visible.addAll(latest.values)
    visible.sortByDescending { it.lastWatched }
    return visible
}

internal fun HomeViewModel.shouldUseAsCompletedSeed(progress: WatchProgress): Boolean {
    if (isMalformedNextUpSeedContentId(progress.contentId)) return false
    return watchProgressRepository.shouldUseAsNextUpSeed(progress, System.currentTimeMillis())
}


private fun logNextUpDecision(message: String) {
    if (com.nuvio.tv.BuildConfig.IS_DEBUG_BUILD) Log.d("ContinueWatchingNextUp", message)
}

private fun shouldTraceNextUpSeries(progress: WatchProgress): Boolean = false

private fun WatchProgress.toNextUpTraceString(): String {
    return buildString {
        append(name)
        append("(")
        append(contentId)
        append(") s=")
        append(season)
        append(" e=")
        append(episode)
        append(" src=")
        append(source)
        append(" last=")
        append(lastWatched)
        append(" pct=")
        append(progressPercent)
        append(" videoId=")
        append(videoId)
    }
}

private fun nextUpSeedSourceRank(progress: WatchProgress): Int {
    return when (progress.source) {
        WatchProgress.SOURCE_TRAKT_PLAYBACK -> 0
        WatchProgress.SOURCE_TRAKT_SHOW_PROGRESS -> 0
        WatchProgress.SOURCE_TRAKT_HISTORY -> 1
        WatchProgress.SOURCE_LOCAL -> 2
        else -> 4
    }
}

private fun isMalformedNextUpSeedContentId(contentId: String?): Boolean {
    val trimmed = contentId?.trim().orEmpty()
    if (trimmed.isEmpty()) return true
    return when (trimmed.lowercase(Locale.US)) {
        "tmdb", "imdb", "trakt", "tmdb:", "imdb:", "trakt:" -> true
        else -> false
    }
}

private fun choosePreferredNextUpSeed(items: List<WatchProgress>, nextUpFromFurthestEpisode: Boolean = true): WatchProgress? {
    if (items.isEmpty()) return null
    val newest = items.maxBy(WatchProgress::lastWatched)
    items.firstOrNull { it.isReplayAnchor && it.lastWatched >= newest.lastWatched }?.let { return it }
    val bestRank = items.minOf(::nextUpSeedSourceRank)
    return items
        .asSequence()
        .filter { nextUpSeedSourceRank(it) == bestRank }
        .maxWithOrNull(
            if (nextUpFromFurthestEpisode) {
                compareBy<WatchProgress>(
                    { it.season ?: -1 },
                    { it.episode ?: -1 },
                    { it.lastWatched }
                )
            } else {
                compareBy<WatchProgress>(
                    { it.lastWatched },
                    { it.season ?: -1 },
                    { it.episode ?: -1 }
                )
            }
        )
}

private suspend fun HomeViewModel.resolveCurrentEpisodeDescription(
    progress: WatchProgress,
    meta: CwMetaSummary,
    video: CwVideoSummary?,
    debug: CwDebugSession? = null
): String? {
    if (isSeriesTypeCW(progress.contentType)) {
        if (video != null) {
            val season = video.season
            val episode = video.episode
            val episodeOverview = video.overview?.takeIf { it.isNotBlank() }
            if (episodeOverview != null) return episodeOverview
            if (season != null && episode != null && currentTmdbSettings.enabled) {
                val tmdbId = resolveTmdbIdForNextUp(progress, meta, debug)
                if (tmdbId != null) {
                    val tmdbStartedAtMs = SystemClock.elapsedRealtime()
                    val tmdbOverview = runCatching {
                        tmdbMetadataService.fetchEpisodeEnrichment(
                            tmdbId = tmdbId,
                            seasonNumbers = listOf(season),
                            language = currentTmdbSettings.language
                        )[season to episode]?.overview
                    }.getOrNull()
                    debug?.recordTmdbCall(
                        kind = "current-episode-description",
                        elapsedMs = SystemClock.elapsedRealtime() - tmdbStartedAtMs,
                        success = !tmdbOverview.isNullOrBlank()
                    )
                    if (!tmdbOverview.isNullOrBlank()) return tmdbOverview
                }
            }
        }
    }
    return meta.description?.takeIf { it.isNotBlank() }
}

private fun resolveVideoForProgress(progress: WatchProgress, meta: CwMetaSummary): CwVideoSummary? {
    if (!isSeriesTypeCW(progress.contentType)) return null
    if (meta.tvdbOrder) {
        val resolved = com.nuvio.tv.data.tvdb.resolveTvdbProgressVideo(meta.videos.map { it.asTvdbVideo() }, progress) ?: return null
        return meta.videos.singleOrNull { it.episodeIdentity?.tvdbEpisodeId == resolved.episodeIdentity?.tvdbEpisodeId }
    }
    val videos = meta.videos.filter { it.season != null && it.episode != null && it.season != 0 }
    if (videos.isEmpty()) return null

    progress.videoId.takeIf { it.isNotBlank() }?.let { videoId ->
        videos.firstOrNull { it.id == videoId }?.let { return it }
    }

    val season = progress.season
    val episode = progress.episode
    if (season != null && episode != null) {
        videos.firstOrNull { it.season == season && it.episode == episode }?.let { return it }

        // Fallback: if not found by season+episode (anime with absolute numbering
        // on Trakt vs multi-season on addon), try global index matching.
        val addonSeasons = videos.mapTo(mutableSetOf()) { it.season }
        if (!meta.tvdbOrder && season == 1 && addonSeasons.size > 1 && episode > 0) {
            val sorted = videos.sortedWith(
                compareBy<CwVideoSummary>({ it.episodeIdentity?.displayed?.season ?: it.season ?: Int.MAX_VALUE }, { it.episodeIdentity?.displayed?.episode ?: it.episode ?: Int.MAX_VALUE })
            )
            val globalIndex = episode - 1
            if (globalIndex in sorted.indices) {
                return sorted[globalIndex]
            }
        }
    }

    return null
}

private suspend fun HomeViewModel.buildLightweightNextUpItems(
    pipelineLease: com.nuvio.tv.data.cw.CwLease,
    nextUpSeeds: List<WatchProgress>,
    pendingEpisodes: Set<String>,
    inProgressItems: List<ContinueWatchingItem.InProgress>,
    dismissedNextUp: Set<String>,
    showUnairedNextUp: Boolean,
    nextUpFromFurthestEpisode: Boolean = true,
    debug: CwDebugSession? = null,
    onPartialUpdate: suspend (List<ContinueWatchingItem.NextUp>) -> Unit = {}
): List<ContinueWatchingItem.NextUp> = coroutineScope {
    val pipelineProfileId = profileManager.activeProfileId.value
    // Move seed filtering/grouping/sorting off the main thread.
    val (latestCompletedBySeries, inProgressIds) = withContext(Dispatchers.Default) {
        val ipIds = inProgressItems.mapTo(mutableSetOf()) { it.progress.contentId }

        val seeds = nextUpSeeds
            .filter { progress ->
                isSeriesTypeCW(progress.contentType) &&
                    progress.season != null &&
                    progress.episode != null &&
                    progress.season != 0 &&
                    shouldUseAsCompletedSeed(progress)
            }
            .groupBy { it.contentId }
            .mapNotNull { (_, items) ->
                if (items.any(::shouldTraceNextUpSeries)) {
                    val candidates = items
                        .sortedWith(
                            compareBy<WatchProgress> { nextUpSeedSourceRank(it) }
                                .thenByDescending { it.season ?: -1 }
                                .thenByDescending { it.episode ?: -1 }
                                .thenByDescending { it.lastWatched }
                        )
                        .joinToString(" || ") { it.toNextUpTraceString() }
                    logNextUpDecision("seed-group contentId=${items.first().contentId} candidates=$candidates")
                }
                val chosen = choosePreferredNextUpSeed(items, nextUpFromFurthestEpisode)
                if (chosen != null && shouldTraceNextUpSeries(chosen)) {
                    logNextUpDecision(
                        "seed-picked ${chosen.toNextUpTraceString()} rank=${nextUpSeedSourceRank(chosen)}"
                    )
                }
                chosen
            }
            .filter { it.contentId !in ipIds }
            .filter { progress ->
                nextUpDismissKey(progress.contentId, progress.season, progress.episode) !in dismissedNextUp
            }
            .sortedByDescending { it.lastWatched }
            // Skip seeds validated as "no next-up" ONLY if the seed hasn't changed.
            // The cache key includes season+episode, so a changed seed (user watched
            // a new episode) produces a cache miss and is always processed.
            .filter { progress ->
                if (progress.contentId in pendingEpisodes) return@filter true
                val cacheKey = buildNextUpSeedCacheKey(progress, showUnairedNextUp)
                val inCache = synchronized(cwNextUpResolutionCache) {
                    cwNextUpResolutionCache.containsKey(cacheKey)
                }
                if (!inCache) return@filter !fullyWatchedSeriesIds.isSeedValidationFresh(
                    progress.contentId, cacheKey) // persisted negative result survives process restart
                val cachedValue = synchronized(cwNextUpResolutionCache) {
                    cwNextUpResolutionCache[cacheKey]
                }
                if (cachedValue != null) return@filter true // positive hit — has next-up
                // Negative hit (no next-up) — skip if TTL is fresh
                !fullyWatchedSeriesIds.isSeriesValidationFresh(progress.contentId)
            }
            .take(CW_MAX_NEXT_UP_LOOKUPS)

        seeds to ipIds
    }

    logNextUpDecision(
        "seed candidates=${latestCompletedBySeries.joinToString { "${it.name}(${it.contentId}) s=${it.season} e=${it.episode}" }} " +
            "suppressedInProgress=${inProgressIds.joinToString()}"
    )

    if (latestCompletedBySeries.isEmpty()) {
        return@coroutineScope emptyList()
    }

    val lookupSemaphore = Semaphore(CW_MAX_NEXT_UP_CONCURRENCY)
    val mergeMutex = Mutex()
    val nextUpByContent = linkedMapOf<String, ContinueWatchingItem.NextUp>()
    val processedContentIds = Collections.synchronizedSet(mutableSetOf<String>())
    val resolvedSinceLastPublish = java.util.concurrent.atomic.AtomicInteger(0)
    // Batch partial updates: publish every N resolved items instead of after each one.
    val partialPublishBatchSize = (latestCompletedBySeries.size / 3).coerceIn(2, 8)

    val jobs = latestCompletedBySeries.map { progress ->
        launch(Dispatchers.IO) {
            lookupSemaphore.withPermit {
                processedContentIds.add(progress.contentId)
                // Remap seed from Trakt numbering to addon numbering (for anime).
                // Done here (after filters) so only ~5-10 seeds are remapped, not all 189.
                val remappedProgress = watchProgressRepository.prepareNextUpSeed(progress)
                var identityPending = false
                val nextUp = buildNextUpItem(
                    pipelineLease = pipelineLease,
                    progress = remappedProgress,
                    showUnairedNextUp = showUnairedNextUp,
                    debug = debug,
                    recheckEpisode = progress.contentId in pendingEpisodes,
                    onPendingIdentity = { identityPending = true }
                ) ?: run {
                    // If meta was not available (network error, addon timeout),
                    // remove from processedContentIds so this series is NOT
                    // treated as "rejected". The cached CW snapshot will keep
                    // it visible until the next successful meta resolution.
                    val metaResolved = synchronized(cwMetaCache) {
                        cwMetaCache["${progress.contentType}:${progress.contentId}"]
                            ?: cwMetaCache["series:${progress.contentId}"]
                            ?: cwMetaCache["tv:${progress.contentId}"]
                    } != null
                    if (!metaResolved || identityPending) {
                        processedContentIds.remove(progress.contentId)
                    }
                    logNextUpDecision("drop contentId=${progress.contentId} name=${progress.name} reason=buildNextUpItem-null metaResolved=$metaResolved")
                    return@withPermit
                }
                val fullyWatched = fullyWatchedSeriesIds.fullyWatchedSeriesIds.value
                if (progress.contentId in fullyWatched) {
                    // See [fullyWatchedNextUpAction] — never drop when a next episode exists.
                    when (fullyWatchedNextUpAction(nextUp.info.hasAired)) {
                        FullyWatchedNextUpAction.KEEP_AND_CLEAR_BADGE -> {
                            clearStaleFullyWatchedForAiredNextUp(
                                contentId = progress.contentId,
                                nextSeason = nextUp.info.season,
                                nextEpisode = nextUp.info.episode
                            )
                            logNextUpDecision(
                                "keep contentId=${progress.contentId} name=${progress.name} " +
                                    "reason=aired-next-up-cleared-fully-watched-badge " +
                                    "next=${nextUp.info.season}x${nextUp.info.episode}"
                            )
                        }
                        FullyWatchedNextUpAction.KEEP_WITH_BADGE -> {
                            // Unaired countdown / new-season window: badge stays, item stays.
                        }
                    }
                }
                // Every verified episode settles independently, including normal-order shows.
                // A slow catalogue elsewhere must never hold this card hostage.
                if (profileManager.activeProfileId.value == pipelineProfileId) {
                    applyConclusiveOlderNextUpResults(
                    pipelineLease = pipelineLease,
                        resolvedItems = listOf(nextUp),
                        conclusivelyProcessedContentIds = setOf(progress.contentId),
                        dismissedNextUpKeys = dismissedNextUp,
                        sortMode = layoutPreferenceDataStore.continueWatchingSortMode.first(),
                        pipelineProfileId = pipelineProfileId,
                        persistSnapshot = true
                    )
                }
                val shouldPublish: Boolean
                val partialItems = mergeMutex.withLock {
                    nextUpByContent[progress.contentId] = nextUp
                    val count = resolvedSinceLastPublish.incrementAndGet()
                    shouldPublish = count >= partialPublishBatchSize
                    if (shouldPublish) resolvedSinceLastPublish.set(0)
                    if (shouldPublish) nextUpByContent.values.toList() else emptyList()
                }
                if (shouldPublish) {
                    onPartialUpdate(partialItems)
                }
            }
        }
    }
    jobs.joinAll()

    // Store which contentIds were evaluated so olderToInclude can skip fully-watched series.
    synchronized(cwLastProcessedNextUpContentIds) {
        cwLastProcessedNextUpContentIds.clear()
        cwLastProcessedNextUpContentIds.addAll(processedContentIds)
    }

    nextUpByContent.values.toList()
}

internal suspend fun HomeViewModel.settleCwItems(lease: com.nuvio.tv.data.cw.CwLease,
    items: List<ContinueWatchingItem>, profileId: Int) =
    enrichVisibleContinueWatchingItems(lease, items, pipelineProfileId = profileId)

private suspend fun HomeViewModel.enrichVisibleContinueWatchingItems(
    pipelineLease: com.nuvio.tv.data.cw.CwLease,
    finalItems: List<ContinueWatchingItem>,
    debug: CwDebugSession? = null,
    pipelineProfileId: Int
): Boolean = coroutineScope {
    if (finalItems.isEmpty()) return@coroutineScope false

    val metaCache = cwMetaCache
    val enrichmentSemaphore = Semaphore(CW_MAX_ENRICHMENT_CONCURRENCY)
    val refreshedNextUp = ConcurrentHashMap.newKeySet<String>()
    val enrichedItems = finalItems
        .mapIndexed { index, item ->
            async(Dispatchers.IO) {
                enrichmentSemaphore.withPermit {
                    val enriched = when (item) {
                        is ContinueWatchingItem.InProgress -> {
                            val overlay = cwEnrichedInProgressOverlay[item.progress.contentId]
                            if (overlay != null &&
                                overlay.progress.videoId == item.progress.videoId &&
                                overlay.progress.season == item.progress.season &&
                                overlay.progress.episode == item.progress.episode && !overlay.chooseEpisode &&
                                overlay.progress.tvdbContext == item.progress.tvdbContext &&
                                (tvdbOrderStore?.cachedSelection(pipelineProfileId, item.progress.contentId) == null ||
                                    overlay.progress.tvdbContext != null)
                            ) {
                                overlay.copy(
                                    progress = overlay.progress.copy(
                                        position = item.progress.position,
                                        duration = item.progress.duration,
                                        lastWatched = item.progress.lastWatched,
                                        progressPercent = item.progress.progressPercent
                                    )
                                )
                            } else {
                                enrichInProgressItem(item, metaCache, debug)
                            }
                        }
                        is ContinueWatchingItem.NextUp -> {
                            val overlay = cwEnrichedNextUpOverlay[item.info.contentId]
                            if (overlay != null &&
                                item.info.canReuseEnrichment(overlay, item.info.contentId in cwDiskSeededNextUpOverlayIds) &&
                                (tvdbOrderStore?.cachedSelection(pipelineProfileId, item.info.contentId) == null || overlay.tvdbContext != null)
                            ) {
                                // Recalculate hasAired/isReleaseAlert from current time
                                val freshHasAired = hasEpisodeAired(overlay.released, fallback = overlay.hasAired)
                                if (freshHasAired != overlay.hasAired) {
                                    val releaseTimestamp = parseEpisodeReleaseInstant(overlay.released)?.toEpochMilli()
                                    val nowMs = System.currentTimeMillis()
                                    val sixtyDaysMs = 60L * 24 * 60 * 60 * 1000
                                    val isReleaseAlert = freshHasAired &&
                                        releaseTimestamp != null &&
                                        releaseTimestamp > overlay.lastWatched &&
                                        (nowMs - releaseTimestamp) < sixtyDaysMs
                                    val isNewSeasonRelease = isReleaseAlert &&
                                        overlay.seedSeason != null &&
                                        overlay.season != overlay.seedSeason
                                    val updatedOverlay = overlay.copy(
                                        hasAired = freshHasAired,
                                        airDateLabel = if (freshHasAired) null else overlay.airDateLabel,
                                        sortTimestamp = if (isReleaseAlert && releaseTimestamp != null) releaseTimestamp else overlay.lastWatched,
                                        releaseTimestamp = releaseTimestamp,
                                        isReleaseAlert = isReleaseAlert,
                                        isNewSeasonRelease = isNewSeasonRelease
                                    )
                                    cwEnrichedNextUpOverlay[item.info.contentId] = updatedOverlay
                                    item.copy(info = updatedOverlay)
                                } else {
                                    item.copy(info = overlay)
                                }
                            } else {
                                enrichNextUpItem(item, metaCache, debug).also { enriched ->
                                    if (enriched !== item) refreshedNextUp.add(item.info.contentId)
                                }
                            }
                        }
                    }
                    publishCwEnrichment(pipelineLease, listOf(enriched), settled = true)
                    index to enriched
                }
            }
        }
        .awaitAll()
        .sortedBy { it.first }
        .map { it.second }

    // Re-sort if any sortTimestamp changed during enrichment (e.g. release alert
    // detected after TMDB provided a more accurate release date).
    val sortChanged = enrichedItems.zip(finalItems).any { (enriched, original) ->
        val enrichedTs = when (enriched) {
            is ContinueWatchingItem.InProgress -> enriched.progress.lastWatched
            is ContinueWatchingItem.NextUp -> enriched.info.sortTimestamp
        }
        val originalTs = when (original) {
            is ContinueWatchingItem.InProgress -> original.progress.lastWatched
            is ContinueWatchingItem.NextUp -> original.info.sortTimestamp
        }
        enrichedTs != originalTs
    }
    val sortedEnrichedItems = if (sortChanged) {
        sortContinueWatchingItems(enrichedItems, continueWatchingSortMode)
    } else {
        enrichedItems
    }

    val currentLease = continueWatchingRepository.projection.value?.lease
    if (currentLease == null || currentLease.profileId != pipelineProfileId ||
        currentLease.epoch != pipelineLease.epoch || currentLease.source != pipelineLease.source) return@coroutineScope false

    // Save enriched next-up info to in-memory overlay so the next CW cycle's
    // cached/partial/normal emissions use enriched data from the start,
    // preventing title/thumbnail flickering between addon and TMDB values.
    sortedEnrichedItems.forEach { item ->
        when (item) {
            is ContinueWatchingItem.NextUp -> {
                cwEnrichedNextUpOverlay[item.info.contentId] = item.info
                if (item.info.contentId in refreshedNextUp) cwDiskSeededNextUpOverlayIds.remove(item.info.contentId)
            }
            is ContinueWatchingItem.InProgress -> {
                cwEnrichedInProgressOverlay[item.progress.contentId] = item
            }
        }
    }

    sortedEnrichedItems != finalItems
}

private val upcomingReleaseComparator = compareBy<ContinueWatchingItem, LocalDate?>(nullsLast()) { item ->
    parseEpisodeReleaseDate((item as? ContinueWatchingItem.NextUp)?.info?.released)
}.thenBy(nullsLast()) { item ->
    parseTimedEpisodeReleaseInstant((item as? ContinueWatchingItem.NextUp)?.info?.released)
}

private fun parseTimedEpisodeReleaseInstant(raw: String?): Instant? {
    val value = raw?.trim() ?: return null
    if (runCatching { DateTimeFormatter.ISO_DATE_TIME.parse(value) }.isFailure) {
        return runCatching { Instant.parse(value) }.getOrNull()
    }
    return parseEpisodeReleaseInstant(value)
}

internal fun sortContinueWatchingItems(
    items: List<ContinueWatchingItem>,
    mode: ContinueWatchingSortMode
): List<ContinueWatchingItem> {
    return when (mode) {
        ContinueWatchingSortMode.DEFAULT, ContinueWatchingSortMode.SPLIT_UPCOMING -> items.sortedByDescending { item ->
            when (item) {
                is ContinueWatchingItem.InProgress -> item.progress.lastWatched
                is ContinueWatchingItem.NextUp -> item.info.sortTimestamp
            }
        }

        ContinueWatchingSortMode.STREAMING_STYLE -> {
            val (released, unreleased) = items.partition { item ->
                when (item) {
                    is ContinueWatchingItem.InProgress -> true // in-progress is always released
                    is ContinueWatchingItem.NextUp -> item.info.hasAired
                }
            }

            val sortedReleased = released.sortedByDescending { item ->
                when (item) {
                    is ContinueWatchingItem.InProgress -> item.progress.lastWatched
                    is ContinueWatchingItem.NextUp -> if (item.info.isReleaseAlert) item.info.sortTimestamp else item.info.lastWatched
                }
            }

            val sortedUnreleased = unreleased.sortedWith(upcomingReleaseComparator)

            sortedReleased + sortedUnreleased
        }
    }
}

internal fun mergeContinueWatchingItems(
    inProgressItems: List<ContinueWatchingItem.InProgress>,
    nextUpItems: List<ContinueWatchingItem.NextUp>,
    mode: ContinueWatchingSortMode = ContinueWatchingSortMode.DEFAULT
): List<ContinueWatchingItem> {
    val allInProgressIds = inProgressItems
        .asSequence()
        .map { it.progress }
        .filter { isSeriesTypeCW(it.contentType) }
        .map { it.contentId }
        .filter { it.isNotBlank() }
        .toSet()

    val filteredNextUpItems = nextUpItems.filter { item ->
        item.info.contentId !in allInProgressIds
    }

    val combined = inProgressItems + filteredNextUpItems

    val seen = mutableSetOf<String>()
    val deduplicated = combined.filter { item ->
        val contentId = when (item) {
            is ContinueWatchingItem.InProgress -> item.progress.contentId
            is ContinueWatchingItem.NextUp -> item.info.contentId
        }
        contentId.isBlank() || seen.add(contentId)
    }

    return sortContinueWatchingItems(deduplicated, mode)
}

/**
 * Splits items into (mainRow, upcomingRow) for [ContinueWatchingSortMode.SPLIT_UPCOMING].
 * Upcoming items are unaired NextUp episodes; everything else stays in the main row.
 * For other modes, all items go into mainRow and upcomingRow is empty.
 */
internal fun splitUpcomingItems(
    items: List<ContinueWatchingItem>,
    mode: ContinueWatchingSortMode
): Pair<List<ContinueWatchingItem>, List<ContinueWatchingItem>> {
    if (mode != ContinueWatchingSortMode.SPLIT_UPCOMING) {
        return items to emptyList()
    }
    val (upcoming, main) = items.partition { item ->
        item is ContinueWatchingItem.NextUp && !item.info.hasAired
    }
    val sortedUpcoming = upcoming.sortedWith(upcomingReleaseComparator)
    return main to sortedUpcoming
}

private suspend fun HomeViewModel.buildNextUpItem(
    pipelineLease: com.nuvio.tv.data.cw.CwLease,
    progress: WatchProgress,
    showUnairedNextUp: Boolean,
    debug: CwDebugSession? = null,
    recheckEpisode: Boolean = false,
    onPendingIdentity: () -> Unit = {}
): ContinueWatchingItem.NextUp? {
    val seed = selectedOrderSeed(progress) {
        continueWatchingRepository.episodeLookupUnavailable(pipelineLease, progress.contentId)
    } ?: run {
        traceCwCard(progress.contentId) { "pipeline identity-pending" }
        continueWatchingRepository.episodeLookupUnavailable(pipelineLease, progress.contentId)
        onPendingIdentity()
        return null
    }
    val progress = seed.progress
    debug?.recordNextUpAttempt(progress)
    if (shouldTraceNextUpSeries(progress)) {
        logNextUpDecision(
            "build-start ${progress.toNextUpTraceString()} showUnaired=$showUnairedNextUp"
        )
    }
    val nextUp = findNextUpEpisodeFromMetaSeed(
        pipelineLease = pipelineLease,
        recheckEpisode = recheckEpisode,
        progress = progress,
        selectedHistory = seed.history,
        showUnairedNextUp = showUnairedNextUp,
        debug = debug
    ) ?: run {
        // Populate badge episode cache from meta that was already resolved by
        // findNextUpEpisodeFromMetaSeed — avoids duplicate meta fetch in badge pipeline.
        val cachedMeta = synchronized(cwMetaCache) {
            cwMetaCache["${progress.contentType}:${progress.contentId}"]
                ?: cwMetaCache["series:${progress.contentId}"]
                ?: cwMetaCache["tv:${progress.contentId}"]
        }
        if (cachedMeta != null) {
            val episodes = cachedMeta.watchableEpisodes()
                .mapNotNull { v -> v.season?.let { s -> v.episode?.let { e -> s to e } } }
                .toSet()
            val cacheKey = "series:${progress.contentId}"
            synchronized(cwBadgeEpisodeCache) {
                if (!cwBadgeEpisodeCache.containsKey(cacheKey)) {
                    cwBadgeEpisodeCache[cacheKey] = episodes
                }
            }
            cachedMeta.earliestRevalidationMs()?.let { ms ->
                cwBadgeNextSeasonMs[progress.contentId] = ms
            }
        }
        // Only mark as fully watched if meta was actually resolved (i.e. we
        // confirmed there is no next episode). When meta is unavailable
        // (network error, addon timeout) we must NOT treat the series as
        // fully watched — that would incorrectly remove it from Continue
        // Watching. The cached CW snapshot will keep it visible until the
        // next successful meta resolution.
        if (cachedMeta != null) {
            val nextContentMs = cwBadgeNextSeasonMs[progress.contentId]
            val deadline = noNextUpRecheckAt(nextContentMs, System.currentTimeMillis())
            fullyWatchedSeriesIds.updateWithValidation(
                fullyWatchedSeriesIds.fullyWatchedSeriesIds.value,
                setOf(progress.contentId),
                mapOf(progress.contentId to deadline),
                nextUpSeeds = mapOf(progress.contentId to buildNextUpSeedCacheKey(progress, showUnairedNextUp))
            )
        }
        if (cachedMeta == null) continueWatchingRepository.episodeLookupUnavailable(pipelineLease, progress.contentId)
        return null
    }
    val seedMeta = resolveMetaForProgress(progress, cwMetaCache, debug)

    val name = progress.name.trim().takeIf { it.isNotEmpty() }
        ?: seedMeta?.name
        ?: progress.contentId
    val releaseState = resolveNextUpReleaseState(
        seedProgress = progress,
        nextSeason = nextUp.season,
        nextReleased = nextUp.released,
        hasAired = nextUp.hasAired
    )
    val nextUpVideo = nextUp.video
    val info = NextUpInfo(
        contentId = progress.contentId,
        contentType = progress.contentType,
        name = name,
        poster = progress.poster.normalizeImageUrl() ?: seedMeta?.poster.normalizeImageUrl(),
        backdrop = progress.backdrop.normalizeImageUrl() ?: seedMeta?.backdropUrl.normalizeImageUrl(),
        logo = progress.logo.normalizeImageUrl() ?: seedMeta?.logo.normalizeImageUrl(),
        videoId = nextUp.videoId,
        offeredEpisodeWatchedAt = nextUp.offeredEpisodeWatchedAt,
        tvdbEpisodeId = nextUpVideo.episodeIdentity?.trackingEpisodeId,
        tvdbContext = nextUpVideo.asTvdbVideo()?.tvdbPlaybackContext(),
        season = nextUp.season,
        episode = nextUp.episode,
        episodeTitle = nextUp.episodeTitle ?: nextUpVideo.title,
        episodeDescription = nextUpVideo.overview,
        thumbnail = nextUpVideo.thumbnail.normalizeImageUrl(),
        released = nextUp.released,
        hasAired = nextUp.hasAired,
        airDateLabel = nextUp.airDateLabel,
        lastWatched = nextUp.lastWatched,
        imdbRating = null,
        genres = emptyList(),
        releaseInfo = null,
        sortTimestamp = releaseState.sortTimestamp,
        releaseTimestamp = releaseState.releaseTimestamp,
        isReleaseAlert = releaseState.isReleaseAlert,
        isNewSeasonRelease = releaseState.isNewSeasonRelease,
        seedSeason = progress.season,
        seedEpisode = progress.episode,
        contentLanguage = normalizeLanguageCode(seedMeta?.language) ?: countryToLanguageCode(seedMeta?.country)
    )
    logNextUpDecision(
        "built contentId=${progress.contentId} name=${progress.name} next=${nextUp.season}x${nextUp.episode} " +
            "videoId=${nextUp.videoId} lastWatched=${nextUp.lastWatched}"
    )
    return ContinueWatchingItem.NextUp(info)
}

internal data class NextUpSeed(val progress: WatchProgress, val history: Map<Pair<Int, Int>, WatchProgress>? = null)

internal suspend fun HomeViewModel.selectedOrderSeed(seed: WatchProgress, onMissingHistory: suspend () -> Unit = {}): NextUpSeed? {
    if (tvdbOrderStore?.selected(profileManager.activeProfileId.value, listOf(seed.contentId)) == null) return NextUpSeed(seed)
    val meta = resolveMetaForProgress(seed, cwMetaCache) ?: return null
    if (!meta.tvdbOrder) return null
    val videos = meta.videos.map { it.asTvdbVideo() }
    seed.rewatchRun?.let { run ->
        val video = run.selectedTvdbAnchor(videos) ?: return null
        return NextUpSeed(seed.copy(videoId = video.id, season = video.season, episode = video.episode,
            tvdbEpisodeId = video.episodeIdentity?.trackingEpisodeId,
            tvdbEpisodeIds = video.episodeIdentity?.trackingEpisodeIds, tvdbContext = video.tvdbPlaybackContext()))
    }
    val furthest = !seed.isReplayAnchor && layoutPreferenceDataStore.nextUpFromFurthestEpisode.first()
    // A native seed can arrive before its selected-order history. Once the seed has
    // an identity, the surviving canonical history can also prove that watch was undone.
    // MDBList already supplies a snapshot of completed tracker history. As on TV,
    // use its latest verified episode even if a separate seed has a later timestamp.
    val trackerHistory = seed.trackingProviderId == "mdblist" && seed.source == WatchProgress.SOURCE_REMOTE_HISTORY
    val requireCurrentWatch = seed.confirmedProviderReplay || (!furthest && seed.tvdbContext == null)
    val (history, resolved) = withTimeoutOrNull(CW_SELECTED_ORDER_TIMEOUT_MS) {
        watchProgressRepository.getAllEpisodeProgress(seed.contentId).map { snapshot ->
            snapshot to snapshot.values.filter { it.isCompleted() }.mapNotNull { entry ->
                com.nuvio.tv.data.tvdb.resolveTvdbProgressVideo(videos, entry)
                    ?.takeIf { (it.displaySeason ?: 0) > 0 }?.let { it to entry }
            }
        }.firstOrNull { (_, candidates) ->
            val ready = candidates.isNotEmpty() && (!requireCurrentWatch || candidates.any { (_, watch) ->
                watch.lastWatched >= seed.lastWatched || trackerHistory && !seed.confirmedProviderReplay &&
                    (seed.tvdbContentIds.isEmpty() || watch.tvdbContentIds.any(seed.tvdbContentIds::contains))
            })
            if (!ready) onMissingHistory()
            ready
        }
    } ?: return null
    val sequence = compareBy<Pair<Video, WatchProgress>>(
        { it.first.displaySeason }, { it.first.displayEpisode })
    val selected = resolved.maxWithOrNull(if (furthest) sequence.thenBy { it.second.lastWatched }
        else compareBy<Pair<Video, WatchProgress>> { it.second.lastWatched }.then(sequence)) ?: return null
    logNextUpDecision("tvdb-seed contentId=${seed.contentId} furthest=$furthest candidates=${resolved.size} " +
        "selected=${selected.first.displaySeason}x${selected.first.displayEpisode} identity=${selected.first.episodeIdentity?.tvdbEpisodeId}")
    return NextUpSeed(selected.second.copy(name = seed.name, videoId = selected.first.id, season = selected.first.season,
        episode = selected.first.episode, tvdbEpisodeId = selected.first.episodeIdentity?.trackingEpisodeId,
        tvdbEpisodeIds = selected.first.episodeIdentity?.trackingEpisodeIds, tvdbContext = selected.first.tvdbPlaybackContext()), history)
}

private suspend fun HomeViewModel.enrichInProgressItem(
    item: ContinueWatchingItem.InProgress,
    metaCache: MutableMap<String, CwMetaSummary?>,
    debug: CwDebugSession? = null
): ContinueWatchingItem.InProgress = coroutineScope {
    val shouldEnrichTmdb = currentTmdbSettings.enabled && currentTmdbSettings.enrichContinueWatching

    // Start TMDB ID resolve early (cache hit = instant, cache miss = network)
    val tmdbIdDeferred = if (shouldEnrichTmdb) {
        async(Dispatchers.IO) {
            val cacheKey = "${item.progress.contentType}:${item.progress.contentId}"
            synchronized(cwTmdbIdCache) { cwTmdbIdCache[cacheKey] }
                ?: runCatching { tmdbService.ensureTmdbId(item.progress.contentId, item.progress.contentType) }.getOrNull()
        }
    } else null

    val meta = resolveMetaForProgress(item.progress, metaCache, debug)
    if (meta == null) {
        return@coroutineScope item
    }
    val selectedItem = if (meta.tvdbOrder) (projectTvdbContinueWatching(item, meta.videos.map { it.asTvdbVideo() })
        as? ContinueWatchingItem.InProgress) ?: item.copy(chooseEpisode = true) else item
    val video = resolveVideoForProgress(selectedItem.progress, meta)
    val genres = meta.genres.take(3)
    val releaseInfo = meta.releaseInfo?.takeIf { it.isNotBlank() }
    val rawTmdbData = if (shouldEnrichTmdb) {
        // Use early-resolved TMDB ID if available, otherwise fall back to full resolve
        val earlyTmdbId = tmdbIdDeferred?.await()
        if (earlyTmdbId != null) {
            // Cache the early result
            val cacheKey = "${item.progress.contentType}:${item.progress.contentId}"
            synchronized(cwTmdbIdCache) { cwTmdbIdCache[cacheKey] = earlyTmdbId }
        }
        resolveContinueWatchingTmdbData(
            progress = item.progress,
            meta = meta,
            season = item.progress.season ?: 1,
            episode = item.progress.episode ?: 1,
            debug = debug
        )
    } else null
    val tmdbData = rawTmdbData?.let { if (meta.tvdbOrder) it.copy(thumbnail = null, episodeTitle = null, airDate = null, overview = null) else it }
    val imdbRating = tmdbData?.rating?.toFloat() ?: meta.imdbRating

    // Fetch episode rating: external wins over addon (same as detail screen).
    val episodeRating = if (!meta.tvdbOrder && isSeriesTypeCW(item.progress.contentType) &&
        item.progress.season != null && item.progress.episode != null
    ) {
        val addonRating = resolveVideoForProgress(item.progress, meta)?.rating?.toFloat()
        val externalRating = run {
            val imdbId = extractImdbIdFromContentId(item.progress.contentId)
            val tmdbIdStr = runCatching { tmdbService.ensureTmdbId(item.progress.contentId, item.progress.contentType) }.getOrNull()
            val tmdbIdInt = tmdbIdStr?.toIntOrNull()
            if (imdbId != null || tmdbIdInt != null) {
                runCatching {
                    imdbEpisodeRatingsRepository.getEpisodeRatings(imdbId, tmdbIdInt, meta.videos.map { AddonEpisodeAirDate(it.season, it.episode, it.released) })
                }.getOrNull()?.get(item.progress.season!! to item.progress.episode!!)?.toFloat()
            } else null
        }
        externalRating ?: addonRating
    } else null

    val settings = currentTmdbSettings
    selectedItem.copy(
        progress = selectedItem.progress.copy(
            videoId = if (item.progress.source != WatchProgress.SOURCE_LOCAL && video != null) {
                video.id.takeIf { it.isNotBlank() } ?: item.progress.videoId
            } else {
                selectedItem.progress.videoId
            },
            name = if (settings.useBasicInfo) tmdbData?.name ?: meta.name else meta.name,
            poster = item.progress.poster ?: meta.poster.normalizeImageUrl() ?: if (settings.useArtwork) tmdbData?.poster.normalizeImageUrl() else null,
            backdrop = if (settings.useArtwork) tmdbData?.backdrop.normalizeImageUrl() ?: meta.backdropUrl.normalizeImageUrl() ?: item.progress.backdrop else meta.backdropUrl.normalizeImageUrl() ?: item.progress.backdrop,
            logo = if (settings.useArtwork) tmdbData?.logo.normalizeImageUrl() ?: meta.logo.normalizeImageUrl() ?: item.progress.logo else meta.logo.normalizeImageUrl() ?: item.progress.logo,
            episodeTitle = if (settings.useEpisodes) tmdbData?.episodeTitle
                ?: video?.title?.takeIf { it.isNotBlank() }
                ?: item.progress.episodeTitle
            else video?.title?.takeIf { it.isNotBlank() } ?: item.progress.episodeTitle
        ),
        episodeDescription = if (settings.useEpisodes) tmdbData?.overview
            ?: video?.overview?.takeIf { it.isNotBlank() }
            ?: meta.description?.takeIf { it.isNotBlank() }
            ?: item.episodeDescription
        else video?.overview?.takeIf { it.isNotBlank() }
            ?: meta.description?.takeIf { it.isNotBlank() }
            ?: item.episodeDescription,
        episodeThumbnail = if (settings.useEpisodes) tmdbData?.thumbnail ?: video?.thumbnail.normalizeImageUrl() ?: item.episodeThumbnail else video?.thumbnail.normalizeImageUrl() ?: item.episodeThumbnail,
        episodeImdbRating = if (isSeriesTypeCW(item.progress.contentType)) episodeRating else if (settings.useBasicInfo) imdbRating else meta.imdbRating,
        genres = genres,
        releaseInfo = releaseInfo,
        contentLanguage = tmdbData?.contentLanguage
            ?: normalizeLanguageCode(meta.language)
            ?: countryToLanguageCode(meta.country)
            ?: item.contentLanguage
    )
}

private suspend fun HomeViewModel.enrichNextUpItem(
    item: ContinueWatchingItem.NextUp,
    metaCache: MutableMap<String, CwMetaSummary?>,
    debug: CwDebugSession? = null
): ContinueWatchingItem.NextUp = coroutineScope {
    val progressSeed = item.info.toProgressSeed()
    val shouldEnrichTmdb = currentTmdbSettings.enabled && currentTmdbSettings.enrichContinueWatching

    // Start TMDB ID resolve early (cache hit = instant, cache miss = network)
    val tmdbIdDeferred = if (shouldEnrichTmdb) {
        async(Dispatchers.IO) {
            val cacheKey = "${progressSeed.contentType}:${progressSeed.contentId}"
            synchronized(cwTmdbIdCache) { cwTmdbIdCache[cacheKey] }
                ?: runCatching { tmdbService.ensureTmdbId(progressSeed.contentId, progressSeed.contentType) }.getOrNull()
        }
    } else null

    val meta = resolveMetaForProgress(progressSeed, metaCache, debug) ?: return@coroutineScope item
    // Enrich the offer selected from committed history. A metadata refresh must never pick another episode.
    val video = meta.videos.singleOrNull { it.id == item.info.videoId && it.season == item.info.season &&
        it.episode == item.info.episode && (item.info.tvdbContext == null ||
        it.episodeIdentity?.tvdbEpisodeId == item.info.tvdbContext.episodeId) }

    val rawTmdbData = if (shouldEnrichTmdb) {
        val earlyTmdbId = tmdbIdDeferred?.await()
        if (earlyTmdbId != null) {
            val cacheKey = "${progressSeed.contentType}:${progressSeed.contentId}"
            synchronized(cwTmdbIdCache) { cwTmdbIdCache[cacheKey] = earlyTmdbId }
        }
        resolveContinueWatchingTmdbData(
            progress = progressSeed,
            meta = meta,
            season = video?.season ?: item.info.season,
            episode = video?.episode ?: item.info.episode,
            debug = debug
        )
    } else {
        null
    }
    val tmdbData = rawTmdbData?.let { if (meta.tvdbOrder) it.copy(thumbnail = null, episodeTitle = null, airDate = null, overview = null) else it }
    val released = selectEpisodeReleaseValue(
        addonReleased = video?.released ?: item.info.released,
        tmdbAirDate = tmdbData?.airDate,
        useTmdbReleaseDates = false
    )
    val releaseDate = parseEpisodeReleaseDate(released)
    val todayLocal = LocalDate.now(ZoneId.systemDefault())
    val hasAired = hasEpisodeAired(released, fallback = item.info.hasAired)
    val releaseState = resolveNextUpReleaseState(
        seedProgress = progressSeed,
        nextSeason = video?.season ?: item.info.season,
        nextReleased = released,
        hasAired = hasAired
    )

    // Fetch episode rating: external wins over addon (same as detail screen).
    val episodeRating = if (meta.tvdbOrder) video?.rating?.toFloat() else run {
        val s = video?.season ?: item.info.season
        val e = video?.episode ?: item.info.episode
        val addonRating = video?.rating?.toFloat()
        val externalRating = run {
            val imdbId = extractImdbIdFromContentId(item.info.contentId)
            val tmdbIdStr = runCatching { tmdbService.ensureTmdbId(item.info.contentId, item.info.contentType) }.getOrNull()
            val tmdbIdInt = tmdbIdStr?.toIntOrNull()
            if (imdbId != null || tmdbIdInt != null) {
                runCatching {
                    imdbEpisodeRatingsRepository.getEpisodeRatings(imdbId, tmdbIdInt, meta.videos.map { AddonEpisodeAirDate(it.season, it.episode, it.released) })
                }.getOrNull()?.get(s to e)?.toFloat()
            } else null
        }
        externalRating ?: addonRating
    }

    val settings = currentTmdbSettings
    val enrichedInfo = item.info.copy(
        name = if (settings.useBasicInfo) tmdbData?.name ?: meta.name else meta.name,
        poster = item.info.poster ?: meta.poster.normalizeImageUrl() ?: if (settings.useArtwork) tmdbData?.poster else null,
        backdrop = if (settings.useArtwork) tmdbData?.backdrop ?: meta.backdropUrl.normalizeImageUrl() ?: item.info.backdrop else meta.backdropUrl.normalizeImageUrl() ?: item.info.backdrop,
        logo = if (settings.useArtwork) tmdbData?.logo ?: meta.logo.normalizeImageUrl() ?: item.info.logo else meta.logo.normalizeImageUrl() ?: item.info.logo,
        season = video?.season ?: item.info.season,
        episode = video?.episode ?: item.info.episode,
        videoId = video?.id?.takeIf { it.isNotBlank() } ?: item.info.videoId,
        tvdbEpisodeId = video?.episodeIdentity?.trackingEpisodeId ?: item.info.tvdbEpisodeId,
        tvdbContext = video?.asTvdbVideo()?.tvdbPlaybackContext() ?: item.info.tvdbContext,
        episodeTitle = if (settings.useEpisodes) tmdbData?.episodeTitle
            ?: video?.title?.takeIf { it.isNotBlank() }
            ?: item.info.episodeTitle
        else video?.title?.takeIf { it.isNotBlank() } ?: item.info.episodeTitle,
        episodeDescription = if (settings.useEpisodes) tmdbData?.overview
            ?: video?.overview?.takeIf { it.isNotBlank() }
            ?: item.info.episodeDescription
        else video?.overview?.takeIf { it.isNotBlank() } ?: item.info.episodeDescription,
        thumbnail = if (settings.useEpisodes) tmdbData?.thumbnail ?: video?.thumbnail.normalizeImageUrl() ?: item.info.thumbnail else video?.thumbnail.normalizeImageUrl() ?: item.info.thumbnail,
        released = released,
        hasAired = hasAired,
        airDateLabel = if (hasAired || releaseDate == null) null else formatEpisodeAirDateLabel(releaseDate),
        genres = meta.genres.take(3).ifEmpty { item.info.genres },
        releaseInfo = meta.releaseInfo?.takeIf { it.isNotBlank() } ?: item.info.releaseInfo,
        sortTimestamp = releaseState.sortTimestamp,
        releaseTimestamp = releaseState.releaseTimestamp,
        isReleaseAlert = releaseState.isReleaseAlert,
        isNewSeasonRelease = releaseState.isNewSeasonRelease,
        contentLanguage = tmdbData?.contentLanguage
            ?: normalizeLanguageCode(meta.language)
            ?: countryToLanguageCode(meta.country)
            ?: item.info.contentLanguage,
        imdbRating = episodeRating
    )
    if (shouldTraceNextUpSeries(progressSeed)) {
        logNextUpDecision(
            "enrich-result contentId=${item.info.contentId} seed=${item.info.seedSeason}x${item.info.seedEpisode} " +
                "initial=${item.info.season}x${item.info.episode} final=${enrichedInfo.season}x${enrichedInfo.episode} " +
                "released=${enrichedInfo.released} hasAired=${enrichedInfo.hasAired} title=${enrichedInfo.episodeTitle}"
        )
    }
    item.copy(info = enrichedInfo)
}

private suspend fun HomeViewModel.findNextUpEpisodeFromMetaSeed(
    pipelineLease: com.nuvio.tv.data.cw.CwLease,
    progress: WatchProgress,
    selectedHistory: Map<Pair<Int, Int>, WatchProgress>?,
    showUnairedNextUp: Boolean,
    recheckEpisode: Boolean,
    debug: CwDebugSession? = null
): NextUpResolution? {
    val startedAtMs = SystemClock.elapsedRealtime()
    val cacheKey = buildNextUpSeedCacheKey(progress, showUnairedNextUp)
    synchronized(cwNextUpResolutionCache) {
        if (!recheckEpisode && cwNextUpResolutionCache.containsKey(cacheKey)) {
            val cached = cwNextUpResolutionCache[cacheKey]
            if (cached != null) {
                debug?.recordNextUpCacheHit(
                    progress = progress,
                    resolved = true,
                    showUnairedNextUp = showUnairedNextUp
                )
                // Recompute hasAired from the release date so a resolution cached
                // while the episode was still unaired does not stay stuck as
                // "unaired" after the episode drops (same-session / same-day).
                val freshHasAired = hasEpisodeAired(cached.released, fallback = cached.hasAired)
                if (freshHasAired == cached.hasAired) return cached
                val refreshed = cached.copy(
                    hasAired = freshHasAired,
                    airDateLabel = if (freshHasAired) {
                        null
                    } else {
                        cached.airDateLabel
                            ?: cached.released?.let(::parseEpisodeReleaseDate)?.let(::formatEpisodeAirDateLabel)
                    }
                )
                cwNextUpResolutionCache[cacheKey] = refreshed
                return refreshed
            }
            // Negative cache entry — check TTL
            val negativeCachedAt = cwNextUpNegativeCacheTimestamps[cacheKey]
            if (negativeCachedAt != null &&
                SystemClock.elapsedRealtime() - negativeCachedAt < CW_META_NEGATIVE_CACHE_TTL_MS
            ) {
                traceCwCard(progress.contentId) { "pipeline negative-next-up-cache" }
                debug?.recordNextUpCacheHit(
                    progress = progress,
                    resolved = false,
                    showUnairedNextUp = showUnairedNextUp
                )
                return null
            }
            // TTL expired — retry
            cwNextUpResolutionCache.remove(cacheKey)
            cwNextUpNegativeCacheTimestamps.remove(cacheKey)
        }
    }
    val contentId = progress.contentId
    val season = progress.season
    val episode = progress.episode
    if (season == null || episode == null || season == 0) {
        debug?.recordNextUpResult(
            progress = progress,
            reason = "missing-seed-season-episode",
            elapsedMs = SystemClock.elapsedRealtime() - startedAtMs,
            resolved = false
        )
        logNextUpDecision(
            "drop contentId=$contentId name=${progress.name} reason=missing-seed-season-episode " +
                "seed=${progress.season}x${progress.episode}"
        )
        synchronized(cwNextUpResolutionCache) {
            cwNextUpResolutionCache[cacheKey] = null
            cwNextUpNegativeCacheTimestamps[cacheKey] = SystemClock.elapsedRealtime()
        }
        return null
    }

    val meta = resolveMetaForProgress(progress, cwMetaCache, debug) ?: run {
        traceCwCard(contentId) { "pipeline no-meta-for-seed" }
        debug?.recordNextUpResult(
            progress = progress,
            reason = "no-meta-for-seed",
            elapsedMs = SystemClock.elapsedRealtime() - startedAtMs,
            resolved = false
        )
        logNextUpDecision("drop contentId=$contentId name=${progress.name} reason=no-meta-for-seed")
        synchronized(cwNextUpResolutionCache) {
            cwNextUpResolutionCache[cacheKey] = null
            cwNextUpNegativeCacheTimestamps[cacheKey] = SystemClock.elapsedRealtime()
        }
        return null
    }
    // The shared Details resolver must see the same history that established the selected-order seed.
    val committed = selectedHistory ?: watchProgressRepository.getAllEpisodeProgress(contentId).first()
    val watchedTimes = if (meta.tvdbOrder) emptyMap() else watchProgressRepository.watchedEpisodeTimes(contentId).first()
    val key = season to episode
    val replay = progress.isReplayAnchor
    val sameSlot = committed[key]
    val history = if (replay) mapOf(key to progress)
        else if (sameSlot == null || sameSlot.lastWatched < progress.lastWatched ||
            (sameSlot.lastWatched == progress.lastWatched && !sameSlot.isCompleted())) committed + (key to progress)
        else committed
    val choice = com.nuvio.tv.ui.screens.detail.SeriesNextToWatch(appContext).resolve(
        contentId, progress.contentType, meta.name, meta.videos.map { it.asTvdbVideo() }, meta.tvdbOrder,
        null, history, if (meta.tvdbOrder || replay) emptySet() else watchedTimes.keys,
        !replay && layoutPreferenceDataStore.nextUpFromFurthestEpisode.first()) { if (replay) emptyMap() else watchedTimes }
    val shared = meta.videos.firstOrNull { it.id == choice.nextVideoId && it.season == choice.nextSeason &&
        it.episode == choice.nextEpisode && it.available != false }
    // Keep Home's existing unaired release alerts and legacy single-season addon numbering.
    val finale = choice.completedFinalEpisode
    val nextVideo = if (finale == null) {
        shared ?: resolveNextUpVideoFromMeta(progress, meta, showUnairedNextUp)
    } else {
        // A later announced episode may still qualify for an upcoming release card.
        resolveNextUpVideoFromMeta(finale, meta, showUnairedNextUp)
    }
    if (nextVideo == null) {
        if (finale != null) continueWatchingRepository.settleCaughtUp(pipelineLease, contentId)
        debug?.recordNextUpResult(
            progress = progress,
            reason = "no-next-video-after-seed",
            elapsedMs = SystemClock.elapsedRealtime() - startedAtMs,
            resolved = false
        )
        synchronized(cwNextUpResolutionCache) {
            cwNextUpResolutionCache[cacheKey] = null
            cwNextUpNegativeCacheTimestamps[cacheKey] = SystemClock.elapsedRealtime()
        }
        return null
    }
    if (shouldTraceNextUpSeries(progress)) {
        logNextUpDecision(
            "next-video contentId=$contentId name=${progress.name} seed=${season}x${episode} src=${progress.source} " +
                "showUnaired=$showUnairedNextUp next=${nextVideo.season}x${nextVideo.episode} released=${nextVideo.released} title=${nextVideo.title}"
        )
    }

    val nextSeason = nextVideo.season ?: return null
    val nextEpisode = nextVideo.episode ?: return null
    val rawReleased = nextVideo.released?.trim()?.takeIf { it.isNotBlank() }
    val computedHasAired = hasEpisodeAired(rawReleased, fallback = true)
    val resolution = NextUpResolution(
        season = nextSeason,
        episode = nextEpisode,
        videoId = nextVideo.id.takeIf { it.isNotBlank() }
            ?: buildLightweightEpisodeVideoId(
                contentId,
                nextSeason,
                nextEpisode
            ),
        episodeTitle = nextVideo.title?.takeIf { it.isNotBlank() },
        released = rawReleased,
        hasAired = computedHasAired,
        airDateLabel = rawReleased?.let(::parseEpisodeReleaseDate)?.let { releaseDate ->
            if (computedHasAired) null
            else formatEpisodeAirDateLabel(releaseDate)
        },
        lastWatched = progress.lastWatched,
        video = nextVideo,
        offeredEpisodeWatchedAt = if (shared == null) null else {
            val target = nextSeason to nextEpisode
            history[target]?.takeIf { it.isCompleted() }?.lastWatched
                ?: watchedTimes[target]?.takeUnless { meta.tvdbOrder }
        }
    )
    debug?.recordNextUpResult(
        progress = progress,
        reason = "resolved",
        elapsedMs = SystemClock.elapsedRealtime() - startedAtMs,
        resolved = true
    )
    synchronized(cwNextUpResolutionCache) {
        cwNextUpResolutionCache[cacheKey] = resolution
    }
    return resolution
}

private fun resolveNextUpVideoFromMeta(
    progress: WatchProgress,
    meta: CwMetaSummary
): CwVideoSummary? = resolveNextUpVideoFromMeta(progress, meta, showUnairedNextUp = true)

internal const val CW_NEXT_UP_NEW_SEASON_UNAIRED_WINDOW_DAYS = 7

// An episode with no date is no more watchable than one dated ahead, so a missing date counts as unaired and stays under the same setting instead of passing as aired.
internal fun isNextUpEpisodeUnaired(releaseDate: LocalDate?, today: LocalDate): Boolean =
    releaseDate == null || releaseDate.isAfter(today)

internal fun resolveNextUpVideoFromMeta(
    progress: WatchProgress,
    meta: CwMetaSummary,
    showUnairedNextUp: Boolean
): CwVideoSummary? {
    val episodes = meta.videos
        .filter { video ->
            val season = video.season
            val episode = video.episode
            season != null && episode != null && (video.episodeIdentity?.displayed?.season ?: season) != 0
        }
        .sortedWith(compareBy<CwVideoSummary>({ it.episodeIdentity?.displayed?.season ?: it.season ?: Int.MAX_VALUE }, { it.episodeIdentity?.displayed?.episode ?: it.episode ?: Int.MAX_VALUE }))

    if (episodes.isEmpty()) return null

    val seedSeason = progress.season
    val seedEpisode = progress.episode
    if (seedSeason == null || seedEpisode == null) return null

    var watchedIndex = if (meta.tvdbOrder) {
        val resolved = resolveVideoForProgress(progress, meta) ?: return null
        episodes.indexOfFirst { it.episodeIdentity?.tvdbEpisodeId == resolved.episodeIdentity?.tvdbEpisodeId }
    } else episodes.indexOfFirst { it.season == seedSeason && it.episode == seedEpisode }

    // Fallback: if the seed wasn't found by season+episode
    if (watchedIndex < 0 && !meta.tvdbOrder) {
        val videoId = progress.videoId.takeIf { it.isNotBlank() }
        if (videoId != null) {
            watchedIndex = episodes.indexOfFirst { it.id == videoId }
        }
        if (watchedIndex < 0) {
            // Index-based fallback: treat the seed as the Nth episode overall
            val addonSeasons = episodes.mapTo(mutableSetOf()) { it.season }
            if (!meta.tvdbOrder && seedSeason == 1 && addonSeasons.size > 1 && seedEpisode > 0) {
                val globalIndex = seedEpisode - 1 // 0-based
                if (globalIndex in episodes.indices) {
                    watchedIndex = globalIndex
                    logNextUpDecision(
                        "remap-index contentId=${progress.contentId} seed=${seedSeason}x${seedEpisode} " +
                            "-> ${episodes[globalIndex].season}x${episodes[globalIndex].episode} (index=$globalIndex)"
                    )
                }
            }
        }
    }

    if (watchedIndex < 0) {
        logNextUpDecision(
            "drop contentId=${progress.contentId} name=${progress.name} reason=seed-not-found-in-meta seed=${seedSeason}x${seedEpisode}"
        )
        return null
    }

    val todayLocal = LocalDate.now(ZoneId.systemDefault())
    val watchedEpisodeSeason = episodes[watchedIndex].season
    val nextVideo = episodes.drop(watchedIndex + 1).firstOrNull { video ->
        if (video.season in progress.excludedNextUpSeasons) return@firstOrNull false
        val releaseDate = parseEpisodeReleaseDate(video.released)
        val isSeasonRollover = video.season != watchedEpisodeSeason
        if (isSeasonRollover) {
            if (releaseDate == null) {
                logNextUpDecision(
                    "skip contentId=${progress.contentId} name=${progress.name} reason=unaired-next-season-missing-date " +
                        "seed=${seedSeason}x${seedEpisode} next=${video.season}x${video.episode}"
                )
                return@firstOrNull false
            }
            if (!releaseDate.isAfter(todayLocal)) {
                return@firstOrNull true
            }
            // Match mobile: show unaired next-season episodes within 7-day window
            if (showUnairedNextUp) {
                val daysUntil = java.time.temporal.ChronoUnit.DAYS.between(todayLocal, releaseDate)
                if (daysUntil <= CW_NEXT_UP_NEW_SEASON_UNAIRED_WINDOW_DAYS) {
                    return@firstOrNull true
                }
            }
            return@firstOrNull false
        }

        if (!isNextUpEpisodeUnaired(releaseDate, todayLocal)) {
            return@firstOrNull true
        }
        if (releaseDate == null && video.available == false) {
            return@firstOrNull false
        }
        showUnairedNextUp
    }

    if (nextVideo == null) {
        logNextUpDecision(
            "drop contentId=${progress.contentId} name=${progress.name} reason=no-next-video-after-seed seed=${seedSeason}x${seedEpisode} showUnaired=$showUnairedNextUp"
        )
        return null
    }

    return nextVideo
}

internal const val CW_META_NEGATIVE_CACHE_TTL_MS = 5 * 60_000L

internal fun HomeViewModel.hasUsableCwCatalogue(meta: CwMetaSummary, profile: Int, id: String): Boolean =
    !meta.tvdbPending && (meta.tvdbOrder || tvdbOrderStore?.cachedSelection(profile, id) == null)

internal suspend fun HomeViewModel.resolveCwMeta(progress: WatchProgress) =
    resolveMetaForProgress(progress, cwMetaCache)

private suspend fun HomeViewModel.resolveMetaForProgress(
    progress: WatchProgress,
    metaCache: MutableMap<String, CwMetaSummary?>,
    debug: CwDebugSession? = null
): CwMetaSummary? {
    val cacheKey = "${progress.contentType}:${progress.contentId}"
    val profile = profileManager.activeProfileId.value
    metaCache[cacheKey]?.takeIf { hasUsableCwCatalogue(it, profile, progress.contentId) }?.let { return it }
    metaRepository.getCachedMeta(progress.contentType, progress.contentId)?.toCwSummary()?.takeIf {
        it.videos.isNotEmpty() && hasUsableCwCatalogue(it, profile, progress.contentId)
    }?.let { metaCache[cacheKey] = it; return it }
    return cwMetadataLoads.await(viewModelScope, profile, progress.contentType, progress.contentId) {
        if (profileManager.activeProfileId.value != profile) return@await null
        loadCwMetadata(progress, metaCache, debug, profile, cacheKey)
    }
}

private suspend fun HomeViewModel.loadCwMetadata(
    progress: WatchProgress, metaCache: MutableMap<String, CwMetaSummary?>,
    debug: CwDebugSession?, profile: Int, cacheKey: String
): CwMetaSummary? {
    val startedAtMs = SystemClock.elapsedRealtime()
    synchronized(metaCache) {
        if (metaCache.containsKey(cacheKey)) {
            val cached = metaCache[cacheKey]
            if (cached != null && hasUsableCwCatalogue(cached, profile, progress.contentId)) {
                debug?.recordMetaCacheHit(progress)
                return cached
            }
            val negativeCachedAt = cwMetaNegativeCacheTimestamps[cacheKey]
            if (negativeCachedAt != null &&
                cwMetadataLoads.elapsedRealtime() - negativeCachedAt < CW_META_NEGATIVE_CACHE_TTL_MS
            ) {
                debug?.recordMetaCacheHit(progress)
                return cached
            }
            metaCache.remove(cacheKey)
            cwMetaNegativeCacheTimestamps.remove(cacheKey)
        }
    }

    val idCandidates = buildList {
        add(progress.contentId)
        if (progress.contentId.startsWith("tmdb:")) add(progress.contentId.substringAfter(':'))
    }.distinct()

    val typeCandidates = listOf(progress.contentType, "series", "tv").distinct()
    val useAllAddons = externalMetaPrefetchEnabled
    val selectedOrder = isSeriesTypeCW(progress.contentType) && tvdbOrderStore?.selected(profile, listOf(progress.contentId)) != null
    val timeoutMs = if (selectedOrder) CW_SELECTED_ORDER_TIMEOUT_MS else 6_000L
    val resolved = run {
        var summary: CwMetaSummary? = null
        var attempts = 0
        for (type in typeCandidates) {
            for (candidateId in idCandidates) {
                attempts += 1
                val attemptStartedAtMs = SystemClock.elapsedRealtime()
                val result = withTimeoutOrNull(timeoutMs) {
                    if (useAllAddons) {
                        metaRepository.getMetaFromAllAddons(
                            type = type,
                            id = candidateId
                        ).first { it !is NetworkResult.Loading }
                    } else {
                        metaRepository.getMetaFromPrimaryAddon(
                            type = type,
                            id = candidateId
                        ).first { it !is NetworkResult.Loading }
                    }
                }
                val attemptElapsedMs = SystemClock.elapsedRealtime() - attemptStartedAtMs
                if (result == null) {
                    debug?.recordMetaTimeout()
                    debug?.recordMetaAttempt(
                        progress = progress,
                        type = type,
                        candidateId = candidateId,
                        elapsedMs = attemptElapsedMs,
                        outcome = "timeout"
                    )
                    continue
                }
                when (result) {
                    is NetworkResult.Success<*> -> {
                        debug?.recordMetaAttempt(
                            progress = progress,
                            type = type,
                            candidateId = candidateId,
                            elapsedMs = attemptElapsedMs,
                            outcome = "success"
                        )
                    }
                    is NetworkResult.Error -> {
                        debug?.recordMetaError()
                        debug?.recordMetaAttempt(
                            progress = progress,
                            type = type,
                            candidateId = candidateId,
                            elapsedMs = attemptElapsedMs,
                            outcome = "error:${result.code ?: "unknown"}"
                        )
                    }
                    NetworkResult.Loading -> Unit
                }
                summary = ((result as? NetworkResult.Success<*>)?.data as? Meta)?.toCwSummary()
                if (summary != null) break
            }
            if (summary != null) break
        }
        // Fallback: if primary addon failed, try all addons before giving up.
        if (summary == null && !useAllAddons) {
            for (type in typeCandidates) {
                for (candidateId in idCandidates) {
                    attempts += 1
                    val fallbackResult = withTimeoutOrNull(timeoutMs) {
                        metaRepository.getMetaFromAllAddons(
                            type = type,
                            id = candidateId
                        ).first { it !is NetworkResult.Loading }
                    }
                    summary = ((fallbackResult as? NetworkResult.Success<*>)?.data as? Meta)?.toCwSummary()
                    if (summary != null) break
                }
                if (summary != null) break
            }
        }
        debug?.recordMetaResolveFinished(
            progress = progress,
            elapsedMs = SystemClock.elapsedRealtime() - startedAtMs,
            success = summary != null,
            attempts = attempts
        )
        summary?.let { if (selectedOrder && !it.tvdbOrder) it.copy(tvdbPending = true) else it }
    }

    val caller = kotlinx.coroutines.currentCoroutineContext()
    synchronized(metaCache) {
        caller.ensureActive()
        if (profileManager.activeProfileId.value != profile) return null
        metaCache[cacheKey] = resolved
        if (resolved == null || resolved.tvdbPending) {
            cwMetaNegativeCacheTimestamps[cacheKey] = cwMetadataLoads.elapsedRealtime()
        } else {
            cwMetaNegativeCacheTimestamps.remove(cacheKey)
        }
    }
    shuffleHomeRefresh.update { it.copy(metadata = it.metadata + 1) }
    return resolved
}

private fun buildLightweightEpisodeVideoId(
    contentId: String,
    season: Int,
    episode: Int
): String = "$contentId:$season:$episode"

internal fun buildNextUpSeedCacheKey(
    progress: WatchProgress,
    showUnairedNextUp: Boolean
): String {
    return buildString {
        append(progress.contentId.trim())
        append("|")
        append(progress.season ?: -1)
        append("|")
        append(progress.episode ?: -1)
        append("|unaired=")
        append(showUnairedNextUp)
        progress.rewatchRun?.let { append("|rewatch=").append(it.markedAtEpochMs) }
        if (progress.confirmedProviderReplay) append("|provider-replay")
        progress.tvdbContext?.let { append("|tvdb=").append(it.storageKey(progress.contentId)) }
        if (progress.excludedNextUpSeasons.isNotEmpty()) {
            append("|excluded=")
            append(progress.excludedNextUpSeasons.sorted().joinToString(","))
        }
    }
}



private fun WatchProgress.hasRenderableMetadata(): Boolean {
    return name.isNotBlank() || poster != null || backdrop != null || logo != null || episodeTitle != null
}

internal fun NextUpInfo.toProgressSeed(): WatchProgress {
    return WatchProgress(
        contentId = contentId,
        contentType = contentType,
        name = name,
        poster = poster,
        backdrop = backdrop,
        logo = logo,
        videoId = videoId,
        season = seedSeason ?: season,
        episode = seedEpisode ?: episode,
        episodeTitle = episodeTitle,
        position = 1L,
        duration = 1L,
        lastWatched = lastWatched
    )
}

private fun isSeriesTypeCW(type: String?): Boolean {
    return type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
}

private fun extractImdbIdFromContentId(contentId: String): String? {
    val regex = Regex("tt\\d+")
    return regex.find(contentId)?.value
}

/** A release date can bring the next check forward. Undated catalog additions get a daily check. */
internal fun noNextUpRecheckAt(nextReleaseMs: Long?, nowMs: Long): Long {
    val tomorrow = nowMs + java.util.concurrent.TimeUnit.DAYS.toMillis(1)
    return nextReleaseMs?.coerceIn(nowMs, tomorrow) ?: tomorrow
}

internal fun NextUpInfo.sameOverlayEpisode(other: NextUpInfo): Boolean =
    contentId == other.contentId && season == other.season && episode == other.episode &&
        videoId == other.videoId && tvdbEpisodeId == other.tvdbEpisodeId && tvdbContext == other.tvdbContext

internal fun NextUpInfo.canReuseEnrichment(overlay: NextUpInfo, seededFromDisk: Boolean): Boolean =
    !seededFromDisk && sameOverlayEpisode(overlay)

internal fun NextUpInfo.withSeriesFieldsFrom(source: NextUpInfo): NextUpInfo = copy(
    name = source.name.takeIf { it.isNotBlank() } ?: name,
    poster = source.poster ?: poster,
    backdrop = source.backdrop ?: backdrop,
    logo = source.logo ?: logo,
    genres = source.genres.ifEmpty { genres },
    releaseInfo = source.releaseInfo ?: releaseInfo,
    contentLanguage = source.contentLanguage ?: contentLanguage,
    mdbListRatings = source.mdbListRatings ?: mdbListRatings
)

/** [withSeriesFieldsFrom] for a card that was in progress, e.g. an episode marked watched mid-way. */
internal fun NextUpInfo.withSeriesFieldsFrom(source: ContinueWatchingItem.InProgress): NextUpInfo = copy(
    name = source.progress.name.takeIf { it.isNotBlank() } ?: name,
    poster = source.progress.poster ?: poster,
    backdrop = source.progress.backdrop ?: backdrop,
    logo = source.progress.logo ?: logo,
    genres = source.genres.ifEmpty { genres },
    releaseInfo = source.releaseInfo ?: releaseInfo,
    contentLanguage = source.contentLanguage ?: contentLanguage,
    mdbListRatings = source.mdbListRatings ?: mdbListRatings
)

/** Applies enriched overlay from the previous enrichment cycle to avoid
 *  flickering between addon meta and TMDB-enriched values during fresh builds. */
internal suspend fun HomeViewModel.applyContinueWatchingEnrichmentOverlay(
    items: List<ContinueWatchingItem>
): List<ContinueWatchingItem> {
    if (cwEnrichedNextUpOverlay.isEmpty() && cwEnrichedInProgressOverlay.isEmpty()) return items
    return withContext(Dispatchers.Default) {
        var sortChanged = false
        val mapped = items.map { item ->
            when (item) {
                is ContinueWatchingItem.NextUp -> {
                    val overlay = cwEnrichedNextUpOverlay[item.info.contentId]
                    if (overlay == null) {
                        val previous = cwEnrichedInProgressOverlay[item.info.contentId] ?: return@map item
                        return@map item.copy(info = item.info.withSeriesFieldsFrom(previous))
                    }
                    if (!item.info.sameOverlayEpisode(overlay)) {
                        cwEnrichedNextUpOverlay.remove(item.info.contentId)
                        return@map item.copy(info = item.info.withSeriesFieldsFrom(overlay))
                    }
                    // Recalculate hasAired from current time so stale overlays
                    // don't keep episodes stuck in "upcoming".
                    val freshHasAired = hasEpisodeAired(overlay.released, fallback = overlay.hasAired)
                    val effectiveOverlay = if (freshHasAired != overlay.hasAired) {
                        val releaseTimestamp = parseEpisodeReleaseInstant(overlay.released)?.toEpochMilli()
                        val nowMs = System.currentTimeMillis()
                        val sixtyDaysMs = 60L * 24 * 60 * 60 * 1000
                        val isReleaseAlert = freshHasAired &&
                            releaseTimestamp != null &&
                            releaseTimestamp > overlay.lastWatched &&
                            (nowMs - releaseTimestamp) < sixtyDaysMs
                        val isNewSeasonRelease = isReleaseAlert &&
                            overlay.seedSeason != null &&
                            overlay.season != overlay.seedSeason
                        val updated = overlay.copy(
                            hasAired = freshHasAired,
                            airDateLabel = if (freshHasAired) null else overlay.airDateLabel,
                            sortTimestamp = if (isReleaseAlert && releaseTimestamp != null) releaseTimestamp else overlay.lastWatched,
                            releaseTimestamp = releaseTimestamp,
                            isReleaseAlert = isReleaseAlert,
                            isNewSeasonRelease = isNewSeasonRelease
                        )
                        cwEnrichedNextUpOverlay[item.info.contentId] = updated
                        updated
                    } else {
                        overlay
                    }
                    if (effectiveOverlay.sortTimestamp != item.info.sortTimestamp) sortChanged = true
                    item.copy(info = item.info.copy(
                        name = effectiveOverlay.name.takeIf { it.isNotBlank() } ?: item.info.name,
                        episodeTitle = effectiveOverlay.episodeTitle ?: item.info.episodeTitle,
                        episodeDescription = effectiveOverlay.episodeDescription ?: item.info.episodeDescription,
                        thumbnail = effectiveOverlay.thumbnail ?: item.info.thumbnail,
                        poster = effectiveOverlay.poster ?: item.info.poster,
                        backdrop = effectiveOverlay.backdrop ?: item.info.backdrop,
                        logo = effectiveOverlay.logo ?: item.info.logo,
                        imdbRating = effectiveOverlay.imdbRating ?: item.info.imdbRating,
                        genres = effectiveOverlay.genres.ifEmpty { item.info.genres },
                        releaseInfo = effectiveOverlay.releaseInfo ?: item.info.releaseInfo,
                        sortTimestamp = effectiveOverlay.sortTimestamp,
                        isReleaseAlert = effectiveOverlay.isReleaseAlert,
                        isNewSeasonRelease = effectiveOverlay.isNewSeasonRelease,
                        hasAired = effectiveOverlay.hasAired,
                        airDateLabel = effectiveOverlay.airDateLabel ?: item.info.airDateLabel,
                        releaseTimestamp = effectiveOverlay.releaseTimestamp ?: item.info.releaseTimestamp,
                        contentLanguage = effectiveOverlay.contentLanguage ?: item.info.contentLanguage,
                        mdbListRatings = effectiveOverlay.mdbListRatings ?: item.info.mdbListRatings
                    ))
                }
                is ContinueWatchingItem.InProgress -> {
                    val overlay = cwEnrichedInProgressOverlay[item.progress.contentId] ?: return@map item
                    if (overlay.progress.season != item.progress.season || overlay.progress.episode != item.progress.episode ||
                        overlay.progress.tvdbContext != item.progress.tvdbContext) return@map item
                    item.copy(
                        progress = item.progress.copy(
                            name = overlay.progress.name.takeIf { it.isNotBlank() } ?: item.progress.name,
                            poster = overlay.progress.poster ?: item.progress.poster,
                            backdrop = overlay.progress.backdrop ?: item.progress.backdrop,
                            logo = overlay.progress.logo ?: item.progress.logo,
                            episodeTitle = overlay.progress.episodeTitle ?: item.progress.episodeTitle
                        ),
                        episodeThumbnail = overlay.episodeThumbnail ?: item.episodeThumbnail,
                        episodeDescription = overlay.episodeDescription ?: item.episodeDescription,
                        episodeImdbRating = overlay.episodeImdbRating ?: item.episodeImdbRating,
                        genres = overlay.genres.ifEmpty { item.genres },
                        releaseInfo = overlay.releaseInfo ?: item.releaseInfo,
                        contentLanguage = overlay.contentLanguage ?: item.contentLanguage,
                        mdbListRatings = overlay.mdbListRatings ?: item.mdbListRatings
                    )
                }
            }
        }
        if (sortChanged) sortContinueWatchingItems(mapped, continueWatchingSortMode) else mapped
    }
}

/**
 * Clears a stale "fully watched" checkmark after Continue Watching resolves an
 * aired next episode the user has not watched yet (typical mid-season drop day).
 *
 * Also injects that episode into the badge episode cache so a later
 * [publishBadgeUpdate] pass does not re-add the badge from a stale aired list.
 */
private fun HomeViewModel.clearStaleFullyWatchedForAiredNextUp(
    contentId: String,
    nextSeason: Int?,
    nextEpisode: Int?
) {
    val toRemove = buildSet {
        add(contentId)
        if (contentId.startsWith("tt")) {
            tmdbService.cachedTmdbId(contentId)?.let { tmdbId ->
                add("tmdb:$tmdbId")
            }
        }
    }
    val current = fullyWatchedSeriesIds.fullyWatchedSeriesIds.value
    if (toRemove.any { it in current }) {
        fullyWatchedSeriesIds.updateWithValidation(
            ids = current - toRemove,
            validatedIds = toRemove,
            revalidateAt = toRemove.associateWith { Long.MAX_VALUE }
        )
    }
    synchronized(cwBadgeEpisodeCache) {
        listOf("series:$contentId", "tv:$contentId").forEach { key ->
            val existing = cwBadgeEpisodeCache[key] ?: return@forEach
            mergeAiredNextEpisodeIntoBadgeCache(existing, nextSeason, nextEpisode)?.let {
                cwBadgeEpisodeCache[key] = it
            }
        }
        // If only the tv: key was populated, mirror onto series: for publishBadgeUpdate.
        val seriesKey = "series:$contentId"
        if (!cwBadgeEpisodeCache.containsKey(seriesKey)) {
            val fromTv = cwBadgeEpisodeCache["tv:$contentId"]
            mergeAiredNextEpisodeIntoBadgeCache(fromTv, nextSeason, nextEpisode)?.let {
                cwBadgeEpisodeCache[seriesKey] = it
            }
        }
    }
}

private fun HomeViewModel.publishBadgeUpdate(
    allWatchedEpisodes: Map<String, Set<Pair<Int, Int>>>
) {
    val validatedNotFullyWatched = mutableSetOf<String>()
    val updatedFullyWatched = allWatchedEpisodes.keys
        .filter { contentId ->
            val cacheKey = "series:$contentId"
            val airedEpisodes = synchronized(cwBadgeEpisodeCache) {
                cwBadgeEpisodeCache[cacheKey] ?: cwBadgeEpisodeCache["tv:$contentId"]
            } ?: return@filter false
            if (airedEpisodes.isEmpty()) return@filter false
            val watched = allWatchedEpisodes[contentId] ?: return@filter false
            val allWatched = isFullyWatchedAgainstAiredList(airedEpisodes, watched)
            val fullyWatchedByCount = !allWatched &&
                watched.size >= airedEpisodes.size
            if (!allWatched && !fullyWatchedByCount && watched.isNotEmpty()) {
                validatedNotFullyWatched.add(contentId)
            }
            allWatched || fullyWatchedByCount
        }
        .toSet()
    // Expand IDs: for each fully-watched IMDB ID, also include the
    // "tmdb:<id>" variant so catalogs that use TMDB IDs get the badge too.
    // Additionally expand with anime-tracker siblings (mal:, kitsu:, anidb:, anilist:)
    // so catalogs using those IDs also show the badge.
    val siblingMap = cwLastShowIdSiblings
    val expandedFullyWatched = buildSet {
        addAll(updatedFullyWatched)
        for (contentId in updatedFullyWatched) {
            if (contentId.startsWith("tt")) {
                tmdbService.cachedTmdbId(contentId)?.let { tmdbId ->
                    add("tmdb:$tmdbId")
                }
            }
            siblingMap[contentId]?.forEach { siblingId ->
                if (siblingId != contentId && !siblingId.startsWith("__")) {
                    add(siblingId)
                }
            }
        }
    }
    val expandedNotFullyWatched = buildSet {
        addAll(validatedNotFullyWatched)
        for (contentId in validatedNotFullyWatched) {
            if (contentId.startsWith("tt")) {
                tmdbService.cachedTmdbId(contentId)?.let { tmdbId ->
                    add("tmdb:$tmdbId")
                }
            }
            siblingMap[contentId]?.forEach { siblingId ->
                if (siblingId != contentId && !siblingId.startsWith("__")) {
                    add(siblingId)
                }
            }
        }
    }
    val current = fullyWatchedSeriesIds.fullyWatchedSeriesIds.value
    val merged = (current - expandedNotFullyWatched) + expandedFullyWatched
    // Publishing badges from cached catalogues is not a fresh metadata validation.
    // Preserve the actual fetch deadline instead of extending it on every progress update.
    if (merged != current) fullyWatchedSeriesIds.update(merged)

}

/**
 * Determines whether an episode has actually aired by comparing the full release
 * instant when available. Date-only metadata becomes available on its local calendar day.
 */
private fun hasEpisodeAired(raw: String?, fallback: Boolean = true): Boolean {
    return isEpisodeReleaseAired(raw) ?: fallback
}

private suspend fun HomeViewModel.resolveContinueWatchingTmdbData(
    progress: WatchProgress,
    meta: CwMetaSummary,
    season: Int,
    episode: Int,
    debug: CwDebugSession? = null
): NextUpTmdbData? {
    if (!currentTmdbSettings.enabled) return null
    val tmdbId = resolveTmdbIdForNextUp(progress, meta, debug) ?: return null
    val language = currentTmdbSettings.language

    if (!isSeriesTypeCW(progress.contentType)) {
        val startedAtMs = SystemClock.elapsedRealtime()
        val mdbEnabled = mdbListRepository.isAvailable(currentMdbListSettings)
        val (movieMeta, mdbImdbRating) = coroutineScope {
            val movieDeferred = async {
                runCatching {
                    tmdbMetadataService.fetchEnrichment(
                        tmdbId = tmdbId,
                        contentType = ContentType.MOVIE,
                        language = language
                    )
                }.getOrNull()
            }
            val mdbDeferred = if (mdbEnabled) async {
                runCatching { mdbListRepository.getImdbRatingForItem(progress.contentId, progress.contentType) }.getOrNull()
            } else null
            movieDeferred.await() to mdbDeferred?.await()
        }
        debug?.recordTmdbCall(
            kind = "in-progress-movie-enrichment",
            elapsedMs = SystemClock.elapsedRealtime() - startedAtMs,
            success = movieMeta != null
        )
        return movieMeta?.let {
            NextUpTmdbData(
                thumbnail = null,
                backdrop = it.backdrop.normalizeImageUrl(),
                poster = it.poster.normalizeImageUrl(),
                logo = it.logo.normalizeImageUrl(),
                name = it.localizedTitle?.trim()?.takeIf { t -> t.isNotEmpty() },
                episodeTitle = null,
                airDate = null,
                overview = it.description?.trim()?.takeIf { t -> t.isNotEmpty() },
                showDescription = null,
                rating = mdbImdbRating ?: it.rating,
                contentLanguage = it.language
            )
        }
    }

    val episodeStartedAtMs = SystemClock.elapsedRealtime()

    val (episodeMeta, showMeta) = coroutineScope {
        val episodeDeferred = async {
            runCatching {
                tmdbMetadataService.fetchEpisodeEnrichment(
                    tmdbId = tmdbId,
                    seasonNumbers = listOf(season),
                    language = language
                )[season to episode]
            }.getOrNull()
        }
        val showDeferred = async {
            runCatching {
                tmdbMetadataService.fetchEnrichment(
                    tmdbId = tmdbId,
                    contentType = ContentType.SERIES,
                    language = language
                )
            }.getOrNull()
        }
        episodeDeferred.await() to showDeferred.await()
    }

    debug?.recordTmdbCall(
        kind = "next-up-episode-enrichment",
        elapsedMs = SystemClock.elapsedRealtime() - episodeStartedAtMs,
        success = episodeMeta != null
    )
    debug?.recordTmdbCall(
        kind = "next-up-show-enrichment",
        elapsedMs = SystemClock.elapsedRealtime() - episodeStartedAtMs,
        success = showMeta != null
    )
    val fallback = NextUpTmdbData(
        thumbnail = episodeMeta?.thumbnail.normalizeImageUrl(),
        backdrop = showMeta?.backdrop.normalizeImageUrl(),
        poster = showMeta?.poster.normalizeImageUrl(),
        logo = showMeta?.logo.normalizeImageUrl(),
        name = showMeta?.localizedTitle?.trim()?.takeIf { it.isNotEmpty() },
        episodeTitle = episodeMeta?.title?.trim()?.takeIf { it.isNotEmpty() },
        airDate = episodeMeta?.airDate?.trim()?.takeIf { it.isNotEmpty() },
        overview = episodeMeta?.overview?.trim()?.takeIf { it.isNotEmpty() },
        showDescription = showMeta?.description?.trim()?.takeIf { it.isNotEmpty() },
        rating = showMeta?.rating,
        contentLanguage = showMeta?.language
    )

    return if (
        fallback.thumbnail == null &&
        fallback.backdrop == null &&
        fallback.poster == null &&
        fallback.airDate == null &&
        fallback.overview == null
    ) {
        null
    } else {
        fallback
    }
}

private suspend fun HomeViewModel.resolveTmdbIdForNextUp(
    progress: WatchProgress,
    meta: CwMetaSummary,
    debug: CwDebugSession? = null
): String? {
    val startedAtMs = SystemClock.elapsedRealtime()
    val cacheKey = "${progress.contentType}:${progress.contentId}"
    synchronized(cwTmdbIdCache) {
        if (cwTmdbIdCache.containsKey(cacheKey)) {
            val cached = cwTmdbIdCache[cacheKey]
            debug?.recordTmdbIdCacheHit(progress, resolved = cached != null)
            return cached
        }
    }
    val candidates = buildList {
        add(progress.contentId)
        add(meta.id)
        add(progress.videoId)
        if (progress.contentId.startsWith("trakt:")) add(progress.contentId.substringAfter(':'))
        if (meta.id.startsWith("trakt:")) add(meta.id.substringAfter(':'))
    }
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()

    for (candidate in candidates) {
        tmdbService.ensureTmdbId(candidate, progress.contentType)?.let {
            synchronized(cwTmdbIdCache) {
                cwTmdbIdCache[cacheKey] = it
            }
            debug?.recordTmdbIdLookup(
                progress = progress,
                candidateCount = candidates.size,
                resolved = true,
                elapsedMs = SystemClock.elapsedRealtime() - startedAtMs
            )
            return it
        }
    }
    synchronized(cwTmdbIdCache) {
        cwTmdbIdCache[cacheKey] = null
    }
    debug?.recordTmdbIdLookup(
        progress = progress,
        candidateCount = candidates.size,
        resolved = false,
        elapsedMs = SystemClock.elapsedRealtime() - startedAtMs
    )
    return null
}

private fun shouldFetchNextUpTmdbFallback(
    item: ContinueWatchingItem.NextUp,
    meta: CwMetaSummary,
    video: CwVideoSummary?
): Boolean {
    val hasName = !(item.info.name.isBlank() && meta.name.isNullOrBlank())
    val hasPoster = item.info.poster != null || meta.poster.normalizeImageUrl() != null
    val hasBackdrop = item.info.backdrop != null || meta.backdropUrl.normalizeImageUrl() != null
    val hasLogo = item.info.logo != null || meta.logo.normalizeImageUrl() != null
    val hasEpisodeTitle = item.info.episodeTitle != null || video?.title?.takeIf { it.isNotBlank() } != null
    val hasEpisodeDescription = item.info.episodeDescription != null || video?.overview?.takeIf { it.isNotBlank() } != null
    val hasThumbnail = item.info.thumbnail != null || video?.thumbnail.normalizeImageUrl() != null
    val hasReleaseDate = item.info.released != null || video?.released?.trim()?.takeIf { it.isNotEmpty() } != null
    return !(hasName && hasPoster && hasBackdrop && hasLogo && hasEpisodeTitle && hasEpisodeDescription && hasThumbnail && hasReleaseDate)
}

private fun formatEpisodeAirDateLabel(releaseDate: LocalDate): String {
    val todayLocal = LocalDate.now(ZoneId.systemDefault())
    val locale = Locale.getDefault()
    val skeleton = if (releaseDate.year == todayLocal.year) "dMMM" else "dMMMy"
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton)
    return DateTimeFormatter.ofPattern(pattern, locale).format(releaseDate)
}

private fun resolveNextUpReleaseState(
    seedProgress: WatchProgress,
    nextSeason: Int,
    nextReleased: String?,
    hasAired: Boolean
): NextUpReleaseState {
    val releaseTimestamp = parseEpisodeReleaseInstant(nextReleased)?.toEpochMilli()
    val nowMs = System.currentTimeMillis()
    val sixtyDaysMs = 60L * 24 * 60 * 60 * 1000
    val isReleaseAlert = hasAired &&
        releaseTimestamp != null &&
        releaseTimestamp > seedProgress.lastWatched &&
        // Suppress release alerts for episodes that aired more than 60 days ago —
        // the user likely abandoned the show.
        (nowMs - releaseTimestamp) < sixtyDaysMs

    return NextUpReleaseState(
        sortTimestamp = if (isReleaseAlert) releaseTimestamp!! else seedProgress.lastWatched,
        releaseTimestamp = releaseTimestamp,
        isReleaseAlert = isReleaseAlert,
        isNewSeasonRelease = isReleaseAlert && seedProgress.season != null && nextSeason != seedProgress.season
    )
}

/**
 * Recalculates release alert badge flags from persisted timestamps in a cached next-up item.
 * This ensures that badges are correct even when the cache was written before the
 * new season actually aired (the cached flags would be stale in that case).
 *
 * Returns a triple of (hasAired, isReleaseAlert, isNewSeasonRelease).
 */
internal fun recalculateCachedReleaseBadge(cached: com.nuvio.tv.data.local.CachedNextUpItem): Triple<Boolean, Boolean, Boolean> {
    val releaseTimestamp = cached.releaseTimestamp
    val nowMs = System.currentTimeMillis()
    // Recalculate hasAired: if we have a release timestamp and it's in the past, it has aired.
    val hasAired = if (releaseTimestamp != null) {
        nowMs >= releaseTimestamp
    } else {
        cached.hasAired
    }
    val sixtyDaysMs = 60L * 24 * 60 * 60 * 1000
    val isReleaseAlert = hasAired &&
        releaseTimestamp != null &&
        releaseTimestamp > cached.lastWatched &&
        (nowMs - releaseTimestamp) < sixtyDaysMs
    val isNewSeasonRelease = isReleaseAlert &&
        cached.seedSeason != null &&
        cached.season != cached.seedSeason
    return Triple(hasAired, isReleaseAlert, isNewSeasonRelease)
}

private fun String?.normalizeImageUrl(): String? = this
    ?.trim()
    ?.takeIf { it.isNotEmpty() }

internal fun nextUpDismissKey(
    contentId: String,
    season: Int?,
    episode: Int?
): String {
    return contentId.trim()
}

internal fun HomeViewModel.removeContinueWatchingPipeline(
    contentId: String, season: Int? = null, episode: Int? = null, isNextUp: Boolean = false
) {
    val profileId = profileManager.activeProfileId.value
    val clicked = if (isNextUp) {
        (uiState.value.continueWatchingItems + uiState.value.upcomingItems)
            .filterIsInstance<ContinueWatchingItem.NextUp>()
            .firstOrNull { it.info.contentId == contentId }?.info
    } else null
    val run = clicked?.let { card ->
        simklSyncRepository.state.value.snapshot.rewatchRuns.firstOrNull { candidate ->
            candidate.matches(contentId) && candidate.markedAtEpochMs == card.lastWatched
        }
    }
    val account = run?.let { simklSyncRepository.currentAuthScope() }
    viewModelScope.launch {
        if (profileManager.activeProfileId.value != profileId) return@launch
        if (run != null && clicked != null && account != null && account.profileId == profileId) {
            val settled = continueWatchingRepository.settledProgress.first()
            if (settled.lease.profileId != profileId) return@launch
            val seed = settled.seeds.firstOrNull { it.contentId == contentId }
            if (seed?.rewatchRun != null && !rewatchCardOwnsRun(clicked, season, episode, seed.rewatchRun, run)) return@launch
            if (seed?.rewatchRun == run) {
                val lockKey = "$profileId:${account.generation}:$contentId"
                if (!cwPendingRewatchCloseContentIds.add(lockKey)) return@launch
                try {
                    val snapshot = simklSyncRepository.state.value.snapshot
                    if (simklSyncRepository.currentAuthScope() != account || run !in snapshot.rewatchRuns) return@launch
                    val sessions = snapshot.rewatchSessions.runningRewatchSessionsOf(run.contentId)
                    if (sessions.isEmpty()) return@launch
                    for (session in sessions) {
                        val id = session.rewatchId ?: return@launch
                        val media = session.rewatchSessionMediaReference() ?: return@launch
                        if (!simklRewatchWriter.closeRewatchSession(media, id, account)) return@launch
                    }
                    if (simklSyncRepository.currentAuthScope() != account) return@launch
                    (run.matchKeys + run.contentId + contentId).distinct().forEach {
                        traktSettingsDataStore.removeDismissedNextUpKeysForContent(it, profileId)
                    }
                    // The account read-back updates the live row. A series-wide removal here would
                    // also hide the original progress or a later rewatch in this mix of providers.
                } finally {
                    cwPendingRewatchCloseContentIds.remove(lockKey)
                }
                return@launch
            }
        }
        if (profileManager.activeProfileId.value != profileId) return@launch
        continueWatchingRepository.remove(setOf(contentId), profileId, nextUpOnly = isNextUp)
        if (isNextUp) traktSettingsDataStore.addDismissedNextUpKey(nextUpDismissKey(contentId, season, episode))
        else watchProgressRepository.removeProgress(contentId = contentId, season = null, episode = null)
    }
}

/** TV passes the seed pair and mobile passes the offered episode. Both must name the visible card. */
internal fun rewatchCardOwnsRun(
    info: NextUpInfo, season: Int?, episode: Int?,
    projectedRun: RewatchRunPosition?, accountRun: RewatchRunPosition
): Boolean =
    projectedRun == accountRun && accountRun.matches(info.contentId) &&
        info.lastWatched == accountRun.markedAtEpochMs && season != null && episode != null &&
        ((season == info.seedSeason && episode == info.seedEpisode) ||
            (season == info.season && episode == info.episode))
