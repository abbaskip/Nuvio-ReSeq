package com.nuvio.tv.ui.navigation

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.nuvio.tv.domain.deeplink.AppDeepLink.Section
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

class SectionLinksTvTest {
    @get:Rule val compose = createComposeRule()

    @Test fun repeatedGuidePressReachesTheSameEntryAndBackSkipsPriorShortcuts() {
        lateinit var nav: NavHostController
        var guideRequests = 0
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Screen.Home.route) {
                composable(Screen.Home.route) {}
                composable(Screen.LiveTvSettings.route) {}
                Section.entries.forEach { section ->
                    composable(section.screen.route) { entry ->
                        if (section == Section.LIVE_TV && entry.consumeSectionRequest()) {
                            LaunchedEffect(Unit) { guideRequests++ }
                        }
                    }
                }
            }
        }
        for (section in Section.entries.filterNot { it == Section.LIVE_TV }) {
            compose.runOnIdle { nav.openSection(section) }
            compose.runOnIdle { assertEquals(section.screen.route, nav.currentDestination?.route) }
        }
        compose.runOnIdle { nav.openSection(Section.LIVE_TV) }
        val guide = compose.runOnIdle { nav.currentBackStackEntry }
        compose.runOnIdle {
            assertEquals(1, guideRequests)
            nav.openSection(Section.LIVE_TV)
        }
        compose.runOnIdle {
            assertEquals(2, guideRequests)
            assertSame(guide, nav.currentBackStackEntry)
            nav.navigate(Screen.LiveTvSettings.route)
        }
        compose.runOnIdle { nav.openSection(Section.LIVE_TV) }
        compose.runOnIdle {
            assertEquals(3, guideRequests)
            assertSame(guide, nav.currentBackStackEntry)
            nav.popBackStack()
            assertEquals(Screen.Home.route, nav.currentDestination?.route)
        }
    }
}
