package com.nuvio.tv.ui.navigation

import com.nuvio.tv.DrawerItem
import com.nuvio.tv.domain.model.TvLayoutPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class TvNavigationLayoutTest {
    private val items = (topNavigationDefaults + Screen.Library.route + Screen.Settings.route)
        .map { DrawerItem(it, it) }
    private val sidebarDefaults = linkedSetOf(Screen.Home.route, Screen.Library.route, Screen.Search.route)

    @Test fun layoutsHaveTheirOwnDefaults() {
        assertEquals(sidebarDefaults.toList() + Screen.Settings.route,
            TvLayoutPreferences().visibleNavigation(items, sidebarDefaults).map(DrawerItem::route))
        assertEquals(topNavigationDefaults + Screen.Settings.route,
            TvLayoutPreferences(topNavigation = true).visibleNavigation(items, sidebarDefaults).map(DrawerItem::route))
    }

    @Test fun settingsIsReachableWhenEverySectionIsHidden() {
        val prefs = TvLayoutPreferences(true, navigationVisibility = items.associate { it.route to false })
        val visible = prefs.visibleNavigation(items, sidebarDefaults).map(DrawerItem::route)
        assertEquals(listOf(Screen.Settings.route), visible)
        assertEquals(Screen.Settings.route, launchNavigationRoute(visible))
    }

    @Test fun hiddenHomeLaunchesAVisibleMediaSection() {
        val prefs = TvLayoutPreferences(
            true,
            navigationOrder = listOf(Screen.Movies.route, Screen.Apps.route),
            navigationVisibility = mapOf(Screen.Home.route to false)
        )
        val visible = prefs.visibleNavigation(items, sidebarDefaults).map(DrawerItem::route)
        assertEquals(listOf(Screen.Movies.route, Screen.Apps.route), visible.take(2))
        assertEquals(Screen.Movies.route, launchNavigationRoute(visible))
    }
}
