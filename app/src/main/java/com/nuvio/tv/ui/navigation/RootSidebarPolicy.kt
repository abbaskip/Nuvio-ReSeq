package com.nuvio.tv.ui.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import com.nuvio.tv.livetv.record.LiveTvRecording
import com.nuvio.tv.livetv.record.RecordingStatus

/** Only Play in Nuvio pushes Search as a child of Apps. Opening the Search tab is still root navigation. */
internal fun NavHostController.appsSearchBackAction(
    entry: NavBackStackEntry,
    recommendationQuery: String?
): (() -> Unit)? {
    if (recommendationQuery == null || previousBackStackEntry?.destination?.route != Screen.Apps.route) return null
    return { if (currentBackStackEntry == entry) popBackStack() }
}

internal fun showRecordingsInSidebar(enabled: Boolean, recordings: List<LiveTvRecording>): Boolean =
    enabled && recordings.any { it.durationSec > 0 && it.status != RecordingStatus.FAILED }

/** A shared playback flag must never remove navigation from unrelated root screens. */
internal fun rootSidebarRoutes(discoverInSidebar: Boolean, livePlaybackFullscreen: Boolean): Set<String> = buildSet {
    add(Screen.Home.route)
    add(Screen.Shows.route)
    add(Screen.Movies.route)
    add(Screen.Apps.route)
    add(Screen.Search.route)
    add(Screen.Library.route)
    add(Screen.Downloads.route)
    add(Screen.FlickPick.route)
    add(Screen.Recordings.route)
    add(Screen.Calendar.route)
    add(Screen.Settings.route)
    if (discoverInSidebar) add(Screen.Discover.route)
    if (!livePlaybackFullscreen) {
        add(Screen.LiveTv.route)
        add(Screen.Sports.route)
    }
}
