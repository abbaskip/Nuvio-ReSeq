package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.DrawerItem
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.ui.navigation.LocalMoviesShortcutFocus
import com.nuvio.tv.ui.navigation.LocalTvLayoutPreferences
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.navigation.TopNavigationScaffold
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModernHomeGeometryTvTest {
    @get:Rule val compose = createComposeRule()

    @Test fun detailArtworkExtendsBehindTheHorizontalMenu() {
        compose.setContent {
            NuvioTheme {
                TopNavigationScaffold(
                    route = Screen.Detail.route, rootRoutes = setOf(Screen.Movies.route), modernHome = true,
                    items = listOf(DrawerItem(Screen.Movies.route, "Movies"), DrawerItem(Screen.Settings.route, "Settings")),
                    profileName = "TV", profileColor = "#4266A0", avatarUrl = null,
                    onProfile = {}, onNavigate = {}, onExit = {}, status = {}
                ) {
                    Box(Modifier.fillMaxSize().testTag("artwork"))
                }
            }
        }
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val artwork = compose.onNodeWithTag("artwork")
        assertEquals(screen, artwork.getUnclippedBoundsInRoot())
        compose.onNodeWithText("Movies").performSemanticsAction(SemanticsActions.RequestFocus)
        assertEquals(screen, artwork.getUnclippedBoundsInRoot())
    }

    @Test fun featuredActionsAndFadedMenuKeepTheLogoAndLastPosterOnScreen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val image = "android.resource://${context.packageName}/${R.drawable.nuvio_text}"
        val featured = MetaPreview(
            id = "featured", type = ContentType.MOVIE, name = "Featured title", poster = image,
            posterShape = PosterShape.POSTER, background = null, logo = image,
            description = "Line one\nLine two\nLine three\nLine four", releaseInfo = "2026",
            imdbRating = 8f, genres = listOf("Adventure"), status = "Released"
        )
        val movie = featured.copy(id = "movie", name = "Poster")
        val catalog = CatalogRow("addon", "Addon", "", "movies", "Movies", ContentType.MOVIE, items = listOf(movie))
        val item = buildCatalogItem(movie, catalog, useLandscapePosters = false, occurrence = 0)
        val rows = listOf(HeroCarouselRow("movies", "Movies", 0, listOf(item).asStable()))
        val presentation = ModernHomePresentationState(rows.asStable(), buildCarouselRowLookups(rows))
        val horizontal = mutableStateOf(true)
        compose.setContent {
            NuvioTheme {
                val shortcutFocus = remember { FocusRequester() }
                CompositionLocalProvider(
                    LocalTvLayoutPreferences provides TvLayoutPreferences(topNavigation = horizontal.value),
                    LocalMoviesShortcutFocus provides shortcutFocus.takeIf { horizontal.value },
                    LocalContentFocusRequester provides remember { FocusRequester() }
                ) {
                    ModernHomeContent(
                        uiState = HomeUiState(isLoading = false, posterCardHeightDp = 200, posterLabelsEnabled = false),
                        modernPresentation = presentation, focusState = HomeScreenFocusState(),
                        enrichingItemId = remember { mutableStateOf(null) },
                        enrichedPreviews = remember { mutableStateOf(emptyMap()) },
                        featuredItem = featured, preferFeaturedOnEntry = true, onPlayFeatured = {},
                        onOpenFlickPick = {},
                        onNavigateToDetail = { _, _, _ -> }, onContinueWatchingClick = {},
                        onRequestTrailerPreview = { _, _, _, _ -> }, onLoadMoreCatalog = { _, _, _ -> },
                        onRemoveContinueWatching = { _, _, _, _ -> }, onSaveFocusState = { _, _, _, _, _, _, _, _ -> }
                    )
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(featured.name, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val logo = compose.onNodeWithContentDescription(featured.name, useUnmergedTree = true)
        val poster = compose.onNodeWithContentDescription(movie.name, useUnmergedTree = true)
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val title = logo.getUnclippedBoundsInRoot()
        val card = poster.getUnclippedBoundsInRoot()
        val bottomGap = (screen.bottom - card.bottom).value
        assertTrue("Logo at $title", title.top.value >= 40f)
        assertTrue("Poster at $card in $screen", bottomGap in 10f..30f)
        compose.runOnIdle { horizontal.value = false }
        assertEquals(title, logo.getUnclippedBoundsInRoot())
        assertEquals(card, poster.getUnclippedBoundsInRoot())
        compose.runOnIdle { horizontal.value = true }
        val details = compose.onNodeWithText(context.getString(R.string.tv_featured_details))
        details.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        details.performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText(context.getString(R.string.tv_flick_pick_shortcut)).assertIsFocused()
        details.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        details.performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(isFocused()).assertIsDisplayed()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription(movie.name, useUnmergedTree = true)
                .fetchSemanticsNodes().size == 2
        }
        val bounds = compose.onAllNodesWithContentDescription(movie.name, useUnmergedTree = true)
            .fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }
        assertTrue(bounds.first().boundsInRoot.top >= with(compose.density) { title.top.toPx() } - 1f)
    }
}
