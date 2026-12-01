package com.nuvio.tv.core.tracking

import com.nuvio.tv.domain.model.WatchProgress

internal fun selectPreferredTrackingNextUpSeeds(
    candidates: List<WatchProgress>,
    preferFurthestEpisode: Boolean,
    includeLatestSeriesActivity: Boolean = false
): List<WatchProgress> = candidates
    .groupBy(WatchProgress::contentId)
    .mapNotNull { (_, items) ->
        val selected = selectPreferredTrackingNextUpSeed(items, preferFurthestEpisode) ?: return@mapNotNull null
        if (includeLatestSeriesActivity) {
            val latest = items.maxOf(WatchProgress::lastWatched)
            if (latest > selected.lastWatched) selected.copy(latestSeriesActivity = latest) else selected
        } else selected
    }
    .sortedWith(
        compareByDescending<WatchProgress>(WatchProgress::lastWatched)
            .thenByDescending { it.season ?: -1 }
            .thenByDescending { it.episode ?: -1 }
    )

internal fun selectPreferredTrackingNextUpSeed(
    candidates: List<WatchProgress>,
    preferFurthestEpisode: Boolean
): WatchProgress? {
    if (candidates.isEmpty()) return null
    val latest = candidates.maxBy(WatchProgress::lastWatched)
    candidates.firstOrNull { it.isReplayAnchor && it.lastWatched == latest.lastWatched }?.let { return it }
    val bestRank = candidates.minOf(::trackingNextUpSeedSourceRank)
    val eligible = candidates.filter { trackingNextUpSeedSourceRank(it) == bestRank }
    val selected = eligible
        .maxWithOrNull(
            if (preferFurthestEpisode) {
                compareBy<WatchProgress>(
                    { it.season ?: -1 },
                    { it.episode ?: -1 },
                    WatchProgress::lastWatched
                )
            } else {
                compareBy<WatchProgress>(
                    WatchProgress::lastWatched,
                    { it.season ?: -1 },
                    { it.episode ?: -1 }
                )
            }
        ) ?: return null
    // The furthest completed episode can be an old watch. A more recent completion
    // elsewhere in the series still takes precedence over a stale playback session.
    val latestEligibleActivity = eligible.maxOf { maxOf(it.lastWatched, it.latestSeriesActivity ?: it.lastWatched) }
    return if (latestEligibleActivity > selected.lastWatched) {
        selected.copy(latestSeriesActivity = latestEligibleActivity)
    } else selected
}

private fun trackingNextUpSeedSourceRank(progress: WatchProgress): Int = when (progress.source) {
    WatchProgress.SOURCE_TRAKT_PLAYBACK -> 0
    WatchProgress.SOURCE_TRAKT_SHOW_PROGRESS -> 0
    WatchProgress.SOURCE_TRAKT_HISTORY -> 1
    WatchProgress.SOURCE_LOCAL -> 2
    else -> 4
}
