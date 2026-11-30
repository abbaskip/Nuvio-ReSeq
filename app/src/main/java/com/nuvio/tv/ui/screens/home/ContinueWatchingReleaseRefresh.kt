package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.util.parseEpisodeReleaseInstant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The longest single wait for a release. Delays stop while the device sleeps, so waiting in steps
 * and checking the clock again keeps a release from being noticed much later.
 */
internal const val CW_RELEASE_REFRESH_MAX_WAIT_MS = 15 * 60_000L

/** Refreshes slightly after the release, so the episode already counts as aired. */
internal const val CW_RELEASE_REFRESH_MARGIN_MS = 1_000L

/**
 * Times that change what Continue Watching shows without anything else changing: an episode
 * shown as upcoming airing, and a series without a next-up being due to be looked up again.
 */
internal fun continueWatchingReleaseTimes(
    items: List<ContinueWatchingItem>,
    noNextUpRecheckTimes: Collection<Long>
): Sequence<Long> {
    val upcomingReleases = items.asSequence()
        .filterIsInstance<ContinueWatchingItem.NextUp>()
        .filter { !it.info.hasAired }
        .mapNotNull { parseEpisodeReleaseInstant(it.info.released)?.toEpochMilli() }
    return upcomingReleases + noNextUpRecheckTimes.asSequence()
}

internal fun upcomingRefreshes(items: List<ContinueWatchingItem>, rechecks: Collection<Long>, lastRefresh: Long) =
    continueWatchingReleaseTimes(items, rechecks).filter { it > lastRefresh }.distinct().sorted().toList()

/**
 * Runs Continue Watching again when an upcoming episode airs while the app stays open, so it
 * moves out of upcoming without a restart or another change to trigger it.
 */
internal fun HomeViewModel.observeContinueWatchingReleases() {
    viewModelScope.launch {
        homeContentActive.collectLatest { visible ->
            // Home already runs the pipeline when it becomes visible on TV or mobile.
            if (!visible) return@collectLatest
            var refreshedAt = System.currentTimeMillis()
            val rows = _uiState.map { it.continueWatchingItems to it.upcomingItems }
                .distinctUntilChanged()
                .map { (current, upcoming) -> current + upcoming }
            combine(rows, watchedSeriesStateHolder.revalidationDeadlines) { items, deadlines ->
                upcomingRefreshes(items, deadlines.values, refreshedAt)
            }.distinctUntilChanged().collectLatest { times ->
                for (release in times) {
                    if (release <= refreshedAt) continue
                    var wait = release + CW_RELEASE_REFRESH_MARGIN_MS - System.currentTimeMillis()
                    while (wait > 0) {
                        delay(wait.coerceAtMost(CW_RELEASE_REFRESH_MAX_WAIT_MS))
                        wait = release + CW_RELEASE_REFRESH_MARGIN_MS - System.currentTimeMillis()
                    }
                    refreshedAt = System.currentTimeMillis()
                    cwPipelineRefreshTrigger.update { it + 1 }
                }
            }
        }
    }
}
