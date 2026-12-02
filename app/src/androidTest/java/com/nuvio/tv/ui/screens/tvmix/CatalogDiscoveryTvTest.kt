package com.nuvio.tv.ui.screens.tvmix

import androidx.compose.ui.test.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.TvHiltTestActivity
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.screens.search.AdvancedDiscoverScreen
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
            NuvioTheme { CatalogMixAction("Sitcoms", listOf(movie, series, series)) { _, items -> launched = items } }
        }
        press("Play as TV Mix")
        press("Start mix")
        compose.runOnIdle { assertEquals(listOf(series), launched) }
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

    @Test fun settingsOpensExistingProfileKeyControls() {
        compose.setContent { NuvioTheme { ContentDiscoverySettingsContent({}, {}, true, null) } }
        press("Gemini API key")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Remove key").fetchSemanticsNodes().isNotEmpty() }
        press("Done")
        compose.onNodeWithText("Remove key").assertDoesNotExist()
    }
}
