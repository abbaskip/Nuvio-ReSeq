package com.nuvio.tv.ui.navigation

import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class AppsSearchBackTest {
    @Test fun recommendationBackRestoresTheSameAppsEntryAndDoesNotPopItTwice() {
        val nav = NavHostController(RuntimeEnvironment.getApplication())
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        nav.setViewModelStore(ViewModelStore())
        nav.graph = nav.createGraph(startDestination = Screen.Home.route) {
            composable(Screen.Home.route) {}
            composable(Screen.Apps.route) {}
            composable(Screen.Search.route) {}
            composable("details") {}
        }
        nav.navigate(Screen.Apps.route)
        val apps = nav.currentBackStackEntry
        nav.navigate(Screen.Search.route)
        val search = requireNotNull(nav.currentBackStackEntry)
        assertNull(nav.appsSearchBackAction(search, null))
        val back = requireNotNull(nav.appsSearchBackAction(search, "Film"))
        nav.navigate("details")
        back()
        assertEquals("details", nav.currentDestination?.route)
        nav.popBackStack()
        back()
        back()
        assertSame(apps, nav.currentBackStackEntry)

        nav.popBackStack()
        nav.navigate(Screen.Search.route)
        assertNull(nav.appsSearchBackAction(requireNotNull(nav.currentBackStackEntry), "Film"))
    }
}
