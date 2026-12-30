package com.nuvio.tv.ui.screens.tvmix

import androidx.compose.ui.test.*
import androidx.compose.runtime.*
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.TvHiltTestActivity
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.screens.search.AdvancedDiscoverScreen
import com.nuvio.tv.ui.screens.search.AdvancedDiscoverUiState
import com.nuvio.tv.ui.screens.search.SaveResults
import com.nuvio.tv.ui.screens.settings.ContentDiscoverySettingsContent
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatalogDiscoveryTvTest {
    @get:Rule val compose = createAndroidComposeRule<TvHiltTestActivity>()

    private fun press(label: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onNodeWithText(label)
        node.performSemanticsAction(SemanticsActions.RequestFocus)
        node.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
    }

    @Test fun mixedCatalogStartsWithOnlyItsSeries() {
        val series = TvMix("test", "Test").preview().copy(type = ContentType.SERIES, id = "show")
        val movie = series.copy(type = ContentType.MOVIE, id = "movie")
        var launched = emptyList<MetaPreview>()
        compose.setContent {
            NuvioTheme {
                val model = hiltViewModel<TvMixViewModel>()
                var active by remember { mutableStateOf<String?>(null) }
                val mixId = active
                if (mixId == null) CatalogMixAction("Sitcoms", listOf(movie, series, series)) { name, items ->
                    launched = items
                    active = model.prepareCatalogMix(name, items)
                } else TvMixScreen(mixId, false, model, {}, { active = null })
            }
        }
        press("Play as TV Mix")
        press("Start mix")
        compose.runOnIdle { assertEquals(listOf(series), launched) }
        press("Mix mode")
        press("In order")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Cancel").fetchSemanticsNodes().isEmpty() }
        press("Mix mode")
        compose.onNodeWithText("✓  In order").assertIsDisplayed()
        press("Shuffle (unwatched only)")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Cancel").fetchSemanticsNodes().isEmpty() }
        press("Mix mode")
        compose.onNodeWithText("✓  Shuffle (unwatched only)").assertIsDisplayed()
        press("Shuffle (all episodes)")
    }

    @Test fun liveCatalogIsOptInAndAdjustableWithTheRemote() {
        val film = TvMix("demo", "Example").preview().copy(id = "tmdb:1", type = ContentType.MOVIE, rawType = "movie")
        val state = AdvancedDiscoverUiState(applied = DiscoveryQuery(), items = listOf(film),
            spokenRequest = "New mysteries", suggestedName = "Mysteries")
        compose.setContent {
            NuvioTheme { SaveResults(state, {}, {}) }
        }
        press("Save results")
        press("Create catalog")
        compose.onNodeWithText("Save (1)").assertIsDisplayed()
        compose.onNodeWithText("Live catalog · Off").performScrollTo()
        press("Live catalog · Off")
        compose.onNodeWithText("Save live catalog").assertIsDisplayed()
        compose.onNodeWithText("Refresh · Weekly").performScrollTo()
        press("Refresh · Weekly")
        compose.onNodeWithText("Refresh · Every 30 days").assertIsDisplayed()
        press("Refresh · Every 30 days")
        compose.onNodeWithText("Refresh · Daily").assertIsDisplayed()
        press("✓ Live catalog")
        compose.onNodeWithText("Save (1)").assertIsDisplayed()
    }

    @Test fun discoveryPromptOpensAndCancelsWithoutSubmitting() {
        compose.setContent {
            NuvioTheme { AdvancedDiscoverScreen({}, {}, { _, _, _ -> }, { _, _ -> }) }
        }
        compose.onNodeWithText("In your own words").performScrollTo()
        press("In your own words")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Describe your discovery").fetchSemanticsNodes().isNotEmpty() }
        press("Cancel")
        compose.onNodeWithText("Describe your discovery").assertDoesNotExist()
    }

    @Test fun flickPickMoodOpensFromDiscoverWithoutChoosingAList() {
        lateinit var model: com.nuvio.tv.ui.screens.flickpick.FlickPickViewModel
        var detailOpens = 0
        val movie = TvMix("fixture", "Example film").preview().copy(id = "tmdb:772", type = ContentType.MOVIE)
        compose.setContent {
            NuvioTheme {
                model = hiltViewModel()
                com.nuvio.tv.ui.screens.flickpick.FlickPickScreen({ _, _ -> }, {}, {
                    assertEquals(movie.id, it.id)
                    detailOpens++
                }, model)
            }
        }
        press("Pick for my mood")
        compose.onNodeWithText("Pick from the movie catalog").assertIsDisplayed()
        press("Cancel")
        compose.onNodeWithText("Pick for my mood").assertIsDisplayed()
        compose.runOnIdle {
            model.acceptMood(model.state.value.moodGeneration, com.nuvio.tv.ui.screens.flickpick.MoodResults(
                model.profile.value, listOf(com.nuvio.tv.core.gemini.RankedTitle(movie, "A verified match")), false))
        }
        press("Details")
        compose.onNodeWithText("1 match").performScrollTo().assertIsDisplayed()
        press("Details")
        compose.runOnIdle { assertEquals(2, detailOpens) }
        press(compose.activity.getString(com.nuvio.tv.R.string.advanced_discover_reset))
        compose.onNodeWithText("1 match").assertDoesNotExist()
        compose.onNodeWithText("A verified match").assertDoesNotExist()
    }

    @Test fun movieCardShowsTheReasonAboveTheTitleAndSynopsisWithoutArtwork() {
        val movie = TvMix("test", "Home Alone").preview().copy(name = "Home Alone", poster = null,
            background = null, description = "A boy defends his home.", releaseInfo = "1990")
        val reason = "A Christmas comedy released in 1990."
        compose.setContent { NuvioTheme { com.nuvio.tv.ui.screens.search.DiscoveryMatchCard(movie, reason) } }
        val explanation = compose.onNodeWithText(reason).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithText("Home Alone").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(explanation.bottom <= title.top)
        compose.onNodeWithText("A boy defends his home.").assertIsDisplayed()
    }

    @Test fun settingsOpensExistingProfileKeyControls() {
        compose.setContent {
            NuvioTheme {
                ContentDiscoverySettingsContent(
                    onNavigateToAddons = {},
                    onNavigateToPlugins = {},
                    onNavigateToCatalogOrder = {},
                    onNavigateToCollections = {},
                    showPlugins = true,
                    showCatalogOrder = true,
                    showCollections = true,
                    initialFocusRequester = null
                )
            }
        }
        press("AI provider and key")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Grok").fetchSemanticsNodes().isNotEmpty() }
        press("Grok")
        compose.onNodeWithText("Use Grok").assertIsDisplayed()
        press("Done")
        compose.onNodeWithText("Use Grok").assertDoesNotExist()
    }
}
