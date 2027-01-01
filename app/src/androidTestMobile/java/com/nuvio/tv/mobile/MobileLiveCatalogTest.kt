package com.nuvio.tv.mobile

import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.screens.search.AdvancedDiscoverUiState
import com.nuvio.tv.ui.screens.search.SaveResults
import com.nuvio.tv.ui.theme.LocalTouchSettings
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Rule
import org.junit.Test

class MobileLiveCatalogTest {
    @get:Rule val compose = createAndroidComposeRule<MobileActivity>()

    @Test fun touchCanChooseLiveRefreshOnlyForAiResults() {
        val show = TvMix("demo", "Example").preview().copy(id = "tmdb:1", type = ContentType.SERIES, rawType = "series")
        fun open(prompt: String?) {
            val state = AdvancedDiscoverUiState(applied = DiscoveryQuery(television = true),
                spokenRequest = prompt, items = listOf(show))
            compose.activityRule.scenario.onActivity { activity ->
                activity.setContent {
                    NuvioTheme {
                        CompositionLocalProvider(LocalTouchSettings provides true) { SaveResults(state, {}, {}) }
                    }
                }
            }
            compose.onNodeWithText("Save results").performTouchInput { click() }
            compose.onNodeWithText("Create catalog").performTouchInput { click() }
        }
        open(null)
        compose.onNodeWithText("Live catalog · Off").assertDoesNotExist()
        compose.onNodeWithText("Save (1)").assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("Done").performClick()
        open("New comedies")
        compose.onNodeWithText("Live catalog · Off").performScrollTo().performTouchInput { click() }
        compose.onNodeWithText("Refresh · Weekly").performScrollTo().performTouchInput { click() }
        compose.onNodeWithText("Refresh · Every 30 days").assertIsDisplayed()
        compose.onNodeWithText("Save live catalog").assertIsDisplayed()
    }
}
