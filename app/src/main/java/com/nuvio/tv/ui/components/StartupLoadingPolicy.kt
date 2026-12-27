package com.nuvio.tv.ui.components

import com.nuvio.tv.ui.navigation.Screen

enum class StartupDestination {
    Loading,
    ProfileSelection,
    Setup,
    Home,
    OtherLandingPage,
    Content
}

fun startupDestinationForRoute(route: String?, launchRoute: String? = null): StartupDestination = when (route) {
    null -> StartupDestination.Loading
    Screen.ExperienceModeSelection.route, Screen.LayoutSelection.route -> StartupDestination.Setup
    Screen.Home.route, Screen.Shows.route, Screen.Movies.route -> StartupDestination.Home
    launchRoute -> StartupDestination.OtherLandingPage
    else -> StartupDestination.Content
}

fun shouldShowStartupSplash(
    enabled: Boolean,
    complete: Boolean,
    destination: StartupDestination,
    animationPlaying: Boolean = false
): Boolean = enabled && (!complete || animationPlaying) &&
    (destination == StartupDestination.Loading || destination == StartupDestination.Home ||
        destination == StartupDestination.OtherLandingPage)

fun shouldShowHomeStartupLoader(
    loading: Boolean,
    sharedSplashEnabled: Boolean,
    startupComplete: Boolean
): Boolean = loading && (!sharedSplashEnabled || startupComplete)
