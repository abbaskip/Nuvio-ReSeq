package com.nuvio.tv.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import com.nuvio.tv.domain.deeplink.AppDeepLink.Section
import com.nuvio.tv.livetv.sports.SportsLaunch
import com.nuvio.tv.livetv.ui.LiveTvFullscreen

internal val Section.screen: Screen
    get() = when (this) {
        Section.LIVE_TV -> Screen.LiveTv
        Section.SPORTS -> Screen.Sports
        Section.CALENDAR -> Screen.Calendar
        Section.SEARCH -> Screen.Search
        Section.MOVIES -> Screen.Movies
        Section.SHOWS -> Screen.Shows
        Section.APPS -> Screen.Apps
    }

private const val SHOW_SECTION = "showSection"

internal fun NavHostController.openSection(section: Section) {
    val route = section.screen.route
    // Pop a child (e.g. details or settings) without restoring a previously saved child stack.
    if (currentDestination?.route != route && !popBackStack(route, inclusive = false)) {
        navigate(route) {
            popUpTo(graph.startDestinationId)
            launchSingleTop = true
        }
    }
    // Full-screen playback is local UI state, not a separate navigation destination.
    if (section == Section.LIVE_TV || section == Section.SPORTS) {
        SportsLaunch.clearReturn()
        LiveTvFullscreen.pending = false
        currentBackStackEntry?.savedStateHandle?.set(SHOW_SECTION, true)
    }
}

@Composable
internal fun NavBackStackEntry.consumeSectionRequest(): Boolean {
    val requested = savedStateHandle.getStateFlow(SHOW_SECTION, false).collectAsState().value
    if (requested) SideEffect { savedStateHandle[SHOW_SECTION] = false }
    return requested
}
