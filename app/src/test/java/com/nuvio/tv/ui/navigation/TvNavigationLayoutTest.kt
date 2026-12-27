package com.nuvio.tv.ui.navigation

import com.nuvio.tv.DrawerItem
import com.nuvio.tv.domain.model.TvLayoutPreferences
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class TvNavigationLayoutTest {
    private val items = (topNavigationDefaults +
        listOf(Screen.Home.route, Screen.Discover.route, Screen.FlickPick.route, Screen.Settings.route))
        .map { DrawerItem(it, it) }
    private val sidebarDefaults = linkedSetOf(Screen.Library.route, Screen.Downloads.route, Screen.Search.route)

    @Test fun layoutsHaveTheirOwnDefaults() {
        val sidebar = Json.decodeFromString<TvLayoutPreferences>("""{"topNavigation":false}""")
        assertEquals(sidebar, Json.decodeFromString<TvLayoutPreferences>("{}"))
        assertEquals(sidebarDefaults.toList() + Screen.Settings.route,
            sidebar.visibleNavigation(items, sidebarDefaults, hasDownloads = true).map(DrawerItem::route))
        assertEquals(topNavigationDefaults + Screen.Settings.route,
            TvLayoutPreferences.Default.visibleNavigation(items, sidebarDefaults, hasDownloads = true).map(DrawerItem::route))
    }

    @Test fun downloadsRequireSavedMediaEvenWhenExplicitlyEnabled() {
        for (top in listOf(true, false)) {
            val downloads = Screen.Downloads.route
            val prefs = TvLayoutPreferences(top, navigationVisibility = mapOf(downloads to true))
            fun shown(hasDownloads: Boolean) = prefs.visibleNavigation(items, sidebarDefaults, hasDownloads)
                .any { it.route == downloads }
            assertEquals(false, shown(false))
            assertEquals(true, shown(true))
            val hidden = prefs.copy(navigationVisibility = mapOf(downloads to false))
            assertEquals(false, hidden.visibleNavigation(items, sidebarDefaults, true).any { it.route == downloads })
        }
    }

    @Test fun topBarDefaultsToLibraryAndSupportsOptionalHomeAndFlickPick() {
        val defaultLayout = TvLayoutPreferences.Default
        val defaults = defaultLayout.visibleNavigation(items, sidebarDefaults, hasDownloads = false).map(DrawerItem::route)
        assertEquals(listOf(Screen.Search, Screen.LiveTv, Screen.Shows, Screen.Movies, Screen.Sports,
            Screen.Calendar, Screen.Library, Screen.Apps, Screen.Settings).map(Screen::route), defaults)
        assertEquals(Screen.Shows.route, launchNavigationRoute(defaults))

        val enabled = defaultLayout.copy(
            navigationOrder = listOf(Screen.FlickPick.route, Screen.Home.route),
            navigationVisibility = mapOf(Screen.Home.route to true, Screen.FlickPick.route to true)
        )
        val custom = enabled.visibleNavigation(items, sidebarDefaults, hasDownloads = false).map(DrawerItem::route)
        assertEquals(listOf(Screen.FlickPick.route, Screen.Home.route), custom.take(2))
        assertEquals(Screen.Home.route, launchNavigationRoute(custom))
    }

    @Test fun settingsIsReachableWhenEverySectionIsHidden() {
        val prefs = TvLayoutPreferences(true, navigationVisibility = items.associate { it.route to false })
        val visible = prefs.visibleNavigation(items, sidebarDefaults, hasDownloads = false).map(DrawerItem::route)
        assertEquals(listOf(Screen.Settings.route), visible)
        assertEquals(Screen.Settings.route, launchNavigationRoute(visible))
    }

    @Test fun hiddenHomeUsesTheChosenDestinationWhenAvailable() {
        val routes = listOf(Screen.Shows.route, Screen.Settings.route)
        assertEquals(Screen.Movies.route, launchNavigationRoute(routes, Screen.Movies.route))
        assertEquals(Screen.Discover.route, launchNavigationRoute(routes, Screen.Discover.route))
        assertEquals(Screen.Shows.route, launchNavigationRoute(routes, Screen.Discover.route, discoverEnabled = false))
        assertEquals(Screen.Shows.route, launchNavigationRoute(routes, "unrecognized"))
        assertEquals(Screen.Home.route, launchNavigationRoute(routes + Screen.Home.route, Screen.Movies.route))
    }

    @Test fun hiddenHomeLaunchesAVisibleMediaSection() {
        val prefs = TvLayoutPreferences(
            true,
            navigationOrder = listOf(Screen.Movies.route, Screen.Apps.route),
            navigationVisibility = mapOf(Screen.Home.route to false)
        )
        val visible = prefs.visibleNavigation(items, sidebarDefaults, hasDownloads = false).map(DrawerItem::route)
        assertEquals(listOf(Screen.Movies.route, Screen.Apps.route), visible.take(2))
        assertEquals(Screen.Movies.route, launchNavigationRoute(visible))
    }
}
