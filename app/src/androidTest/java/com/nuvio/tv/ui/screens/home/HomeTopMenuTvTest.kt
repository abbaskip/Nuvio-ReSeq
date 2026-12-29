package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import com.nuvio.tv.DrawerItem
import com.nuvio.tv.TvHiltTestActivity
import com.nuvio.tv.core.player.BackgroundTrailerController
import com.nuvio.tv.core.player.LocalBackgroundTrailerController
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.navigation.LocalTvLayoutPreferences
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.navigation.TopNavigationScaffold
import com.nuvio.tv.ui.navigation.rootComposable
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeTopMenuTvTest {
    @get:Rule val compose = createAndroidComposeRule<TvHiltTestActivity>()

    @Test fun modernReturnsToScrolledCard() = checkReturn(HomeLayout.MODERN)
    @Test fun classicReturnsToScrolledCard() = checkReturn(HomeLayout.CLASSIC)
    @Test fun gridReturnsToScrolledCard() = checkReturn(HomeLayout.GRID)
    @Test fun returnFromMenuBypassesFeaturedButtons() = checkReturn(HomeLayout.MODERN, featured = true)
    @Test fun loadingHeroDoesNotConsumeBack() = checkReturn(HomeLayout.MODERN, trailer = true)
    @Test fun playingHeroStopsBeforeMenu() = checkReturn(HomeLayout.MODERN, trailer = true, rendered = true)
    @Test fun playingFullscreenStopsBeforeMenu() =
        checkReturn(HomeLayout.MODERN, trailer = true, rendered = true, fullscreen = true)

    private fun checkReturn(
        layout: HomeLayout, trailer: Boolean = false, rendered: Boolean = false, fullscreen: Boolean = false,
        featured: Boolean = false
    ) {
        val controller = BackgroundTrailerController()
        // Advance Classic explicitly so ongoing card animations don't block Espresso's idle checks.
        if (layout == HomeLayout.CLASSIC) compose.mainClock.autoAdvance = false
        fun settle() {
            if (!compose.mainClock.autoAdvance) compose.mainClock.advanceTimeBy(800)
            compose.waitForIdle()
        }
        val poster = "android.resource://${compose.activity.packageName}/${com.nuvio.tv.R.drawable.nuvio_text}"
        val rows = List(8) { row ->
            CatalogRow("test", "Test", "", "$row", "Row $row", ContentType.MOVIE,
                items = List(16) { column ->
                    MetaPreview("$row-$column", ContentType.MOVIE, name = "Movie $row-$column",
                        poster = poster, posterShape = PosterShape.POSTER, background = null, logo = null,
                        description = null, releaseInfo = null, imdbRating = null, genres = emptyList())
                })
        }
        val state = HomeUiState(homeLayout = layout, isLoading = false, heroSectionEnabled = false,
            focusedPosterBackdropTrailerEnabled = trailer, modernLandscapePostersEnabled = trailer,
            modernHeroFullScreenBackdropEnabled = fullscreen, focusedPosterBackdropExpandDelaySeconds = 0,
            focusedPosterBackdropTrailerPlaybackTarget = FocusedPosterTrailerPlaybackTarget.HERO_MEDIA_NO_EXPAND,
            catalogRows = rows, gridItems = rows.flatMap { row ->
                listOf(GridItem.SectionDivider(row.catalogName, row.catalogId, "", "test", "movie")) +
                    row.items.map { GridItem.Content(it, "", row.catalogId, row.catalogName, "test") }
            })
        val home = if (featured) Screen.Shows.route else Screen.Home.route
        compose.setContent {
            NuvioTheme {
                CompositionLocalProvider(
                    LocalTvLayoutPreferences provides TvLayoutPreferences(topNavigation = true),
                    LocalBackgroundTrailerController provides controller
                ) {
                    TopNavigationScaffold(
                        route = home, rootRoutes = setOf(home),
                        modernHome = layout == HomeLayout.MODERN, status = {},
                        items = listOf(DrawerItem(home, "Home"), DrawerItem(Screen.Settings.route, "Settings")),
                        profileName = "Test", profileColor = "#123456", avatarUrl = null,
                        onProfile = {}, onNavigate = { error("Unexpected navigation") }, onExit = { error("Exit") }
                    ) {
                        NavHost(rememberNavController(), startDestination = home) {
                            rootComposable(home) { TestHome(state, featured) }
                        }
                    }
                }
            }
        }

        fun press(key: Key) {
            compose.onNode(isFocused()).performKeyInput { pressKey(key) }
            settle()
        }
        settle()
        val first = compose.onNode(isFocused()).fetchSemanticsNode().id
        repeat(4) { press(Key.DirectionDown) }
        val rowStart = compose.onNode(isFocused()).fetchSemanticsNode().id
        assertNotEquals(first, rowStart)
        repeat(if (layout == HomeLayout.GRID) 2 else 8) { press(Key.DirectionRight) }
        val card = compose.onNode(isFocused()).fetchSemanticsNode()
        assertNotEquals(rowStart, card.id)
        val center = card.boundsInRoot.center
        val saved = compose.onNode(SemanticsMatcher("previous card") { it.id == card.id })
        fun assertSamePosition() {
            val current = saved.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
            assertEquals(center.x, current.x, 1f)
            assertEquals(center.y, current.y, 1f)
        }
        fun back() {
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            settle()
        }

        if (trailer) {
            // Drive the real request's first-frame callback without loading external media.
            compose.mainClock.advanceTimeBy(1500)
            compose.runOnIdle {
                val request = checkNotNull(controller.activeRequest)
                assertEquals(fullscreen, request.bounds == null)
                if (rendered) request.onFirstFrameRendered()
            }
            if (rendered) {
                back()
                saved.assertIsFocused()
                compose.runOnIdle { assertTrue(controller.activeRequest?.isPaused != false) }
            }
        }
        back()
        compose.onNodeWithContentDescription("Home").assertIsFocused()
        assertSamePosition()
        press(Key.DirectionDown)
        assertEquals("Down should return to the previous card", card.id, compose.onNode(isFocused()).fetchSemanticsNode().id)
        assertSamePosition()
    }

    @Composable
    private fun TestHome(state: HomeUiState, featured: Boolean) {
        val context = LocalContext.current
        when (state.homeLayout) {
            HomeLayout.MODERN -> ModernHomeContent(
                featuredItem = state.catalogRows.first().items.last().takeIf { featured },
                uiState = state, focusState = HomeScreenFocusState(),
                modernPresentation = remember {
                    buildModernHomePresentation(
                        ModernHomePresentationInput(emptyList(), state.catalogRows, emptyList(), emptyList(),
                            false, false, false, false, localeTag = "en"),
                        ModernCarouselRowBuildCache(), context
                    )
                },
                enrichingItemId = remember { mutableStateOf(null) },
                enrichedPreviews = remember { mutableStateOf(emptyMap()) },
                trailerPreviewUrls = remember {
                    state.catalogRows.flatMap { it.items }.associate { it.id to "https://example.invalid/${it.id}" }
                },
                onNavigateToDetail = { _, _, _ -> }, onContinueWatchingClick = {},
                onRequestTrailerPreview = { _, _, _, _ -> }, onLoadMoreCatalog = { _, _, _ -> },
                onRemoveContinueWatching = { _, _, _, _ -> }, onSaveFocusState = { _, _, _, _, _, _, _, _ -> }
            )
            HomeLayout.CLASSIC -> ClassicHomeContent(
                uiState = state, focusState = HomeScreenFocusState(), posterCardStyle = PosterCardDefaults.Style,
                trailerPreviewUrls = emptyMap(), trailerPreviewAudioUrls = emptyMap(),
                onNavigateToDetail = { _, _, _ -> }, onContinueWatchingClick = {},
                onNavigateToCatalogSeeAll = { _, _, _ -> }, onRequestTrailerPreview = {},
                onRemoveContinueWatching = { _, _, _, _ -> }, onSaveFocusState = { _, _, _, _, _, _, _, _ -> }
            )
            HomeLayout.GRID -> GridHomeContent(
                uiState = state, gridFocusState = HomeScreenFocusState(),
                onNavigateToDetail = { _, _, _ -> }, onContinueWatchingClick = {},
                onNavigateToCatalogSeeAll = { _, _, _ -> }, onRemoveContinueWatching = { _, _, _, _ -> },
                onSaveGridFocusState = { _, _, _ -> }
            )
        }
    }
}
