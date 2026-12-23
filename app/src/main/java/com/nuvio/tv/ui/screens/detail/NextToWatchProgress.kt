package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.WatchProgress

internal fun resolveNextToWatchLatestProgress(
    latestProgress: WatchProgress?,
    progressEntries: Collection<WatchProgress>,
    preferSelectedPause: Boolean = false,
    isResumable: (WatchProgress) -> Boolean
): WatchProgress? {
    val resumeOverride = progressEntries
        .filter(isResumable)
        .maxWithOrNull(
            compareBy<WatchProgress> { it.lastWatched }
                .thenBy { it.season ?: 0 }
                .thenBy { it.episode ?: 0 }
        )
    val latestCompletion = progressEntries.filter { it.isCompleted() }.maxByOrNull { it.lastWatched }
    val anchor = if (resumeOverride != null && (latestProgress == null || (!preferSelectedPause && isResumable(latestProgress))) && latestCompletion != null &&
        (latestProgress == null || latestCompletion.lastWatched > latestProgress.lastWatched)
    ) latestCompletion else latestProgress
    return if (resumeOverride != null &&
        resumeOverride.lastWatched >= maxOf(anchor?.lastWatched ?: Long.MIN_VALUE, latestCompletion?.lastWatched ?: Long.MIN_VALUE)
    ) resumeOverride else anchor
}
