package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.components.LocalMediaCardSizes
import com.nuvio.tv.ui.screens.tvmix.CatalogMixSource

import com.nuvio.tv.domain.model.EpisodeCoordinates
import com.nuvio.tv.core.tracking.providerId
import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.runtime.SideEffect
import androidx.compose.animation.EnterTransition
import android.util.Log
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import com.nuvio.tv.livetv.home.LiveTvHomeRow
import com.nuvio.tv.livetv.home.LocalLiveTvHomeActions
import com.nuvio.tv.livetv.home.rememberRecentlyWatchedChannels
import com.nuvio.tv.domain.model.HomeRowsPreferences
import com.nuvio.tv.launcher.HomeApps
import com.nuvio.tv.launcher.rememberHomeApps
import com.nuvio.tv.livetv.home.LiveTvHomeHint
import com.nuvio.tv.livetv.home.LocalLiveTvHintHere
import com.nuvio.tv.domain.model.MediaHomeSection
import com.nuvio.tv.domain.model.featured
import com.nuvio.tv.ui.navigation.LocalTopNavigationOverlayHeight
import com.nuvio.tv.ui.navigation.LocalTvLayoutPreferences
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.BackgroundMode
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.ui.components.ErrorState
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.LocalStartupLoadingState
import com.nuvio.tv.ui.components.LocalStartupSplashEnabled
import com.nuvio.tv.ui.components.shouldShowHomeStartupLoader
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.components.PosterCardStyle
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.LocalRootContentInset
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.posteroptions.PosterListPickerDialog
import com.nuvio.tv.ui.components.posteroptions.PosterOptionsDialog
import com.nuvio.tv.core.tracking.supportsMembershipFor
import com.nuvio.tv.data.local.StartupAuthNotice
import com.nuvio.tv.ui.components.posteroptions.TrackingRemovalConfirmationDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

private data class HomePosterOptionsTarget(
    val item: MetaPreview,
    val addonBaseUrl: String,
    val source: CatalogMixSource?
)

private const val HOME_STABLE_GATE_TIMEOUT_MS = 5_000L

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel = hiltViewModel(),
    mediaSection: MediaHomeSection? = null,
    onNavigateToDetail: (String, String, String) -> Unit,
    onPlayRecommendation: ((com.nuvio.tv.launcher.RecommendationTarget) -> Unit)? = null,
    onEpisodeDetails: (String, String, EpisodeCoordinates?) -> Unit = { id, type, _ ->
        onNavigateToDetail(id, type, "")
    },
    onNextUpDetails: (NextUpInfo) -> Unit = { onNavigateToDetail(it.contentId, it.contentType, "") },
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit = { item ->
        onNavigateToDetail(
            when (item) {
                is ContinueWatchingItem.InProgress -> item.progress.contentId
                is ContinueWatchingItem.NextUp -> item.info.contentId
            },
            when (item) {
                is ContinueWatchingItem.InProgress -> item.progress.contentType
                is ContinueWatchingItem.NextUp -> item.info.contentType
            },
            ""
        )
    },
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit = onContinueWatchingClick,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit = onContinueWatchingClick,
    onNavigateToCatalogSeeAll: (String, String, String) -> Unit = { _, _, _ -> },
    onCatalogMix: ((String, List<MetaPreview>) -> Unit)? = null,
    onNavigateToMix: (String, Boolean) -> Unit = { _, _ -> },
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    onOpenFlickPick: (() -> Unit)? = null,
    onPlayFeatured: ((MetaPreview) -> Unit)? = null
) {
    val chooseWatchedDate = com.nuvio.tv.ui.components.rememberWatchedDatePicker()
    val sectionState = remember(viewModel, mediaSection) { mediaSection?.let(viewModel::mediaHomeState) }
    val sectionPresentation = remember(viewModel, sectionState) { sectionState?.let(viewModel::mediaHomePresentation) }
    val baseState by if (sectionState == null) {
        viewModel.uiState.collectAsStateWithLifecycle()
    } else {
        sectionState.collectAsStateWithLifecycle(HomeUiState())
    }
    val basePresentation by if (sectionPresentation == null) {
        viewModel.modernHomePresentation.collectAsStateWithLifecycle()
    } else {
        sectionPresentation.collectAsStateWithLifecycle(ModernHomePresentationState())
    }
    val tvLayout = LocalTvLayoutPreferences.current
    val topNavigation = tvLayout.topNavigation
    val homeRows = tvLayout.homeRows.takeIf { mediaSection == null }
    val selectedHomeRows = homeRows?.takeIf { it.selectedOnly }
    val showLegacyLiveTv = homeRows?.includes(HomeRowsPreferences.LIVE_TV) != false
    val selectedState = remember(baseState, selectedHomeRows) {
        selectedHomeRows?.let(baseState::withHomeRowSelection) ?: baseState
    }
    val modernPresentation = remember(basePresentation, selectedState.homeRows, selectedHomeRows) {
        selectedHomeRows?.let { basePresentation.withHomeRowSelection(selectedState.homeRows, it) } ?: basePresentation
    }
    val preferFeaturedOnEntry = mediaSection?.let { tvLayout.featured(it).enabled } == true
    val canRotateFeatured = remember(mediaSection) { MutableStateFlow(true) }
    val featuredItem = if (mediaSection == null || sectionState == null) {
        null
    } else {
        val featuredViewModel: FeaturedHomeViewModel = hiltViewModel()
        val featuredFlow = remember(featuredViewModel, mediaSection, sectionState) {
            val rows = sectionState.map { it.homeRows }.distinctUntilChanged()
            featuredViewModel.featured(mediaSection, rows, canRotateFeatured)
        }
        val item by featuredFlow.collectAsStateWithLifecycle()
        item
    }
    val mediaSession = com.nuvio.tv.launcher.TvSessions.now.collectAsStateWithLifecycle()
    val musicPlaying by remember(mediaSession) {
        derivedStateOf { mediaSession.value?.playback?.playing == true }
    }
    val playableState = if (featuredItem == null || selectedState.error == null) selectedState else selectedState.copy(error = null)
    val uiState = if (musicPlaying) playableState.copy(focusedPosterBackdropTrailerMuted = true) else playableState

    // Home was the only major screen without a lifecycle observer, so nothing ever told it to
    // look at its catalogs again.
    var checkingEpisode by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) viewModel.setHomeContentActive(true)
            if (event == Lifecycle.Event.ON_STOP) {
                checkingEpisode = null
                viewModel.setHomeContentActive(false)
            }
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshHomeCatalogsIfStale()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        viewModel.setHomeContentActive(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.setHomeContentActive(false)
        }
    }
    val initialCwResolved by viewModel.initialCwResolved.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    val effectiveAutoplayEnabled by viewModel.effectiveAutoplayEnabled.collectAsStateWithLifecycle(
        initialValue = false
    )
    val hasDeferredSectionCatalogs = (mediaSection != null || selectedHomeRows != null) && uiState.catalogPlaceholders.isNotEmpty()
    val hasCatalogContent = hasDeferredSectionCatalogs || uiState.catalogRows.any { it.items.isNotEmpty() }
    val hasCollectionContent = uiState.homeRows.any { it is HomeRow.CollectionRow || (it is HomeRow.Catalog && it.row.apiType == "tvmix") }
    val hasHeroContent = featuredItem != null || uiState.heroItems.isNotEmpty()
    var showHomeContentWithAnimation by rememberSaveable { mutableStateOf(false) }
    var hasShownInitialHomeContent by rememberSaveable { mutableStateOf(false) }
    // Once we've shown stable home content, never go back to loading gate.
    var homeStableGateReleased by rememberSaveable { mutableStateOf(false) }
    // Track that catalog loading has started at least once (isLoading went true→false).
    var catalogLoadingStarted by rememberSaveable { mutableStateOf(false) }
    var posterOptionsTarget by remember { mutableStateOf<HomePosterOptionsTarget?>(null) }

    LaunchedEffect(uiState.homeLayout) {
        if (uiState.homeLayout != HomeLayout.MODERN) {
            HeroBackdropState.update(null)
        }
    }

    SideEffect {
        HeroArtworkState.reachesUnderSidebar =
            uiState.homeLayout == HomeLayout.MODERN && uiState.homeBackgroundMode != BackgroundMode.NORMAL
    }

    // Notify ViewModel of locale changes after activity recreation
    LaunchedEffect(Unit) {
        viewModel.notifyLocaleChanged()
    }

    val movieWatchedStatus = uiState.movieWatchedStatus
    // Use a stable lambda whose identity NEVER changes. The lambda captures
    // movieWatchedStatus via rememberUpdatedState so it always reads the latest
    // value without forcing downstream recomposition from lambda identity change.
    val latestMovieWatchedStatus = androidx.compose.runtime.rememberUpdatedState(movieWatchedStatus)
    val isCatalogItemWatched: (MetaPreview) -> Boolean = remember {
        { item: MetaPreview -> latestMovieWatchedStatus.value[homeItemStatusKey(item.id, item.apiType)] == true }
    }
    val onCatalogItemLongPress: (MetaPreview, String, CatalogMixSource?) -> Unit = remember(onNavigateToMix) {
        { item, addonBaseUrl, source ->
            if (item.apiType == "tvmix") onNavigateToMix(item.id.removePrefix("tvmix:"), true)
            else {
                posterOptionsTarget = HomePosterOptionsTarget(item, addonBaseUrl, source)
                viewModel.refreshPosterLibraryStatus(item)
            }
        }
    }

    val onNavigateToDetailStable: (String, String, String) -> Unit = remember(onNavigateToDetail, onNavigateToMix, viewModel) {
        { id, type, addon -> if (type == "tvmix") onNavigateToMix(id.removePrefix("tvmix:"), false)
            else {
                viewModel.beginTrailerHandoff(id)
                onNavigateToDetail(id, type, addon)
            }
        }
    }
    val clickAction = androidx.compose.runtime.rememberUpdatedState(uiState.continueWatchingClickAction)
    val linkContext = androidx.compose.ui.platform.LocalContext.current
    var resumeChoice by remember { mutableStateOf<ContinueWatchingItem.InProgress?>(null) }
    val openWatchingDetails: (ContinueWatchingItem) -> Unit = remember(viewModel, onNextUpDetails, onNavigateToDetailStable) {
        { item ->
            if (item is ContinueWatchingItem.NextUp) {
                viewModel.beginTrailerHandoff(item.info.contentId)
                onNextUpDetails(item.info)
            } else onNavigateToDetailStable(item.contentId(), item.contentType(), "")
        }
    }
    val onContinueWatchingClickStable = remember(viewModel, onContinueWatchingClick, onEpisodeDetails, openWatchingDetails) {
        { item: ContinueWatchingItem ->
            if (item is ContinueWatchingItem.InProgress && com.nuvio.tv.launcher.ProviderLinks.resume(
                    linkContext,viewModel.profileManager.activeProfileId.value,item.progress) != null) {
                resumeChoice = item
            } else if (clickAction.value.opensDetails(item)) {
                openWatchingDetails(item)
            } else checkingEpisode = { viewModel.checkTvdbPlayback(item, onContinueWatchingClick, onEpisodeDetails) }
        }
    }
    val onContinueWatchingStartFromBeginningStable = remember(viewModel, onContinueWatchingStartFromBeginning, onEpisodeDetails) {
        { item: ContinueWatchingItem -> checkingEpisode = { viewModel.checkTvdbPlayback(item, onContinueWatchingStartFromBeginning, onEpisodeDetails) } }
    }
    val onContinueWatchingPlayManuallyStable = remember(viewModel, onContinueWatchingPlayManually, onEpisodeDetails) {
        { item: ContinueWatchingItem ->
            checkingEpisode = { viewModel.checkTvdbPlayback(item, onContinueWatchingPlayManually, onEpisodeDetails, manualSelection = true) }
        }
    }
    // Tie verification to this screen. A second click replaces the old request,
    // and Back must not leave a job that navigates after the user has moved on.
    checkingEpisode?.let { check ->
        LaunchedEffect(check) {
            try { check() } finally { if (checkingEpisode === check) checkingEpisode = null }
        }
        var showProgress by remember(check) { mutableStateOf(false) }
        LaunchedEffect(check) { delay(250); showProgress = true }
        if (showProgress) {
            com.nuvio.tv.ui.components.NuvioDialog(
                onDismiss = { checkingEpisode = null },
                title = stringResource(R.string.home_checking_episode)
            ) {
                androidx.tv.material3.Button(onClick = { checkingEpisode = null }) {
                    androidx.tv.material3.Text(stringResource(R.string.action_cancel))
                }
            }
        }
    }
    val onNavigateToCatalogSeeAllStable = remember(onNavigateToCatalogSeeAll) { onNavigateToCatalogSeeAll }
    val onNavigateToFolderDetailStable = remember(onNavigateToFolderDetail) { onNavigateToFolderDetail }
    val onRemoveContinueWatchingStable = remember(viewModel) {
        { contentId: String, season: Int?, episode: Int?, isNextUp: Boolean ->
            viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
        }
    }

    val deviceProfile by viewModel.profileManager.activeProfileId.collectAsStateWithLifecycle()
    val appRows = if (homeRows != null) {
        rememberHomeApps(deviceProfile, onNavigateToDetailStable, onPlayRecommendation, homeRows = homeRows)
    } else HomeApps(deviceProfile, emptyList(), emptyList())
    val recentChannels = if (homeRows?.recentlyWatchedChannels == true) rememberRecentlyWatchedChannels() else null
    val deviceApps = remember(appRows, recentChannels) {
        if (recentChannels == null) appRows
        else appRows.copy(rows = appRows.rows + (0 to recentChannels))
    }
    val hasHomeExtras = deviceApps.rows.isNotEmpty() && homeRows != null &&
        (homeRows.selectedOnly || homeRows.recentlyWatchedChannels || homeRows.recommendationVisibility.containsValue(true))
    val hasSelectedUpcoming = (mediaSection != null || selectedHomeRows != null) &&
        uiState.continueWatchingEnabled && uiState.upcomingItems.isNotEmpty()
    val homeError = uiState.error.takeUnless { selectedHomeRows != null || hasHomeExtras }
    val modernPresentationReady =
        uiState.homeLayout != HomeLayout.MODERN || hasHomeExtras ||
            modernPresentation.rows.list.isNotEmpty() || featuredItem != null ||
            (uiState.heroSectionEnabled && hasHeroContent && !hasCatalogContent && !hasCollectionContent)

    LaunchedEffect(
        uiState.isLoading,
        hasCatalogContent,
        hasCollectionContent,
        hasHomeExtras,
        hasSelectedUpcoming,
        hasHeroContent,
        initialCwResolved,
        uiState.continueWatchingItems.isNotEmpty(),
        modernPresentationReady
    ) {
        // Track that addons are known (even if isLoading flipped too fast to catch).
        if (uiState.installedAddonsCount > 0) {
            catalogLoadingStarted = true
        }
        // The durable CW row can render before unrelated catalogue downloads finish.
        if (!homeStableGateReleased &&
            ((hasHomeExtras || hasSelectedUpcoming) && modernPresentationReady ||
                homeContentReady(
                    initialCwResolved, uiState.continueWatchingItems.isNotEmpty(), modernPresentationReady,
                    catalogLoadingStarted, uiState.isLoading, hasCatalogContent, uiState.installedAddonsCount
                ))
        ) {
            Log.d("HomeGate", "RELEASE: catalogs=$hasCatalogContent cwResolved=$initialCwResolved cwItems=${uiState.continueWatchingItems.size} addons=${uiState.installedAddonsCount}")
            homeStableGateReleased = true
        }
    }

    LaunchedEffect(Unit) {
        // Safety timeout — if catalogs and CW haven't loaded within this
        // window, show whatever is available.  Covers edge cases like
        // clean cache (addons loading from remote sync) and users with
        // no addons at all.
        delay(HOME_STABLE_GATE_TIMEOUT_MS)
        if (!homeStableGateReleased) {
            Log.d("HomeGate", "RELEASE timeout: isLoading=${uiState.isLoading} cwResolved=$initialCwResolved catalogs=$hasCatalogContent cwItems=${uiState.continueWatchingItems.size}")
            homeStableGateReleased = true
        }
    }

    val posterCardStyle = remember(
        uiState.posterCardWidthDp,
        uiState.posterCardCornerRadiusDp
    ) {
        val computedHeightDp = (uiState.posterCardWidthDp * 1.5f).roundToInt()
        PosterCardStyle(
            width = uiState.posterCardWidthDp.dp,
            height = computedHeightDp.dp,
            cornerRadius = uiState.posterCardCornerRadiusDp.dp,
            focusedBorderWidth = PosterCardDefaults.Style.focusedBorderWidth,
            focusedScale = PosterCardDefaults.Style.focusedScale
        )
    }

    val noAddonsError = stringResource(R.string.home_empty_no_sources_title)
    val noCatalogAddonsError = stringResource(R.string.home_error_no_catalog_addons)
    val hasAnyContent = hasHomeExtras || hasSelectedUpcoming || hasDeferredSectionCatalogs || uiState.catalogRows.isNotEmpty() ||
        (uiState.continueWatchingEnabled && uiState.continueWatchingItems.isNotEmpty()) ||
        hasHeroContent || hasCollectionContent
    val showStartupLoader = when {
        !uiState.layoutPreferencesReady -> true
        uiState.isLoading && !hasAnyContent -> true
        homeError == noAddonsError && uiState.catalogRows.isEmpty() && !hasCollectionContent -> !homeStableGateReleased
        homeError == noCatalogAddonsError && uiState.catalogRows.isEmpty() && !hasCollectionContent && !hasHeroContent -> !homeStableGateReleased
        homeError != null && uiState.catalogRows.isEmpty() && !hasCollectionContent -> false
        !uiState.isLoading && !hasAnyContent -> !homeStableGateReleased
        else -> !homeStableGateReleased || !modernPresentationReady || !showHomeContentWithAnimation
    }

    // Reports the home screen as fully drawn once it leaves the loading state so startup timing is measurable and post-launch work can be deferred.
    ReportDrawnWhen { !showStartupLoader }

    val startupLoadingState = LocalStartupLoadingState.current
    val showHomeLoader = shouldShowHomeStartupLoader(
        loading = showStartupLoader,
        sharedSplashEnabled = LocalStartupSplashEnabled.current,
        startupComplete = startupLoadingState?.complete != false
    )
    LaunchedEffect(showStartupLoader, startupLoadingState) {
        if (!showStartupLoader) {
            startupLoadingState?.complete = true
        }
    }

    if (mediaSection == null && com.nuvio.tv.BuildConfig.FLAVOR == "full" && deviceProfile == 1 && !showHomeLoader && resumeChoice == null) {
        com.nuvio.tv.launcher.HomeOverrideRecovery()
    }
    val wallpaper = LocalTvLayoutPreferences.current.wallpaper
    val wallpaperAppTileFocus = remember { mutableStateOf<String?>(null) }
        .takeIf { wallpaper.source != com.nuvio.tv.domain.model.WallpaperSource.NONE }
    val liveTvActions = LocalLiveTvHomeActions.current
    CompositionLocalProvider(
        LocalLiveTvHomeActions provides if (showLegacyLiveTv) liveTvActions else liveTvActions.copy(onHome = false),
        com.nuvio.tv.launcher.LocalApps provides deviceApps,
        com.nuvio.tv.ui.wallpaper.LocalHomeAppTileFocus provides wallpaperAppTileFocus,
        com.nuvio.tv.ui.wallpaper.LocalHomeWallpaper provides wallpaper
    ) {
    Column(modifier = Modifier.fillMaxSize()) {
        resumeChoice?.let { choice ->
            com.nuvio.tv.launcher.ResumeProvider(choice.progress,deviceProfile,{ resumeChoice = null }) {
                resumeChoice = null
                onContinueWatchingPlayManuallyStable(choice)
            }
        }
        com.nuvio.tv.launcher.ConfirmExternal()
        if (!topNavigation) com.nuvio.tv.launcher.NowPlayingStrip()
        val sizes = LocalMediaCardSizes.current
        val topTileSize = when (uiState.homeLayout) {
            HomeLayout.MODERN -> uiState.modernWatchingSize(sizes.thumbnailWidthDp.dp)
            HomeLayout.GRID -> gridWatchingSize(posterCardStyle.width, posterCardStyle.height, uiState.continueWatchingCardStyle, sizes.thumbnailScaleFromDefault)
            HomeLayout.CLASSIC -> classicWatchingSize(posterCardStyle.width, posterCardStyle.height,
                uiState.continueWatchingCardStyle, com.nuvio.tv.ui.components.LocalLandscapePosterMode.current, sizes.thumbnailWidthDp.dp)
        }
        com.nuvio.tv.launcher.AppRows(-2, base = topTileSize)
        if (showStartupLoader || !hasAnyContent || (homeError != null && uiState.catalogRows.isEmpty())) {
            deviceApps.rows.firstOrNull { it.second.key == "apps" && it.first != -2 }?.let {
                com.nuvio.tv.launcher.TileRow(it.second, deviceApps, base = topTileSize)
            }
        }
        if (showLegacyLiveTv && !topNavigation && mediaSection == null && !showStartupLoader) LiveTvHomeRow(above = true)
        if (showLegacyLiveTv && !topNavigation && uiState.homeLayout != HomeLayout.MODERN) CompositionLocalProvider(LocalLiveTvHintHere provides true) {
            LiveTvHomeHint(modifier = Modifier.padding(start = 36.dp, top = 8.dp))
        }
        Box(
            modifier = Modifier.fillMaxWidth().weight(1f)
        ) {
            if (!hasAnyContent && wallpaper.source != com.nuvio.tv.domain.model.WallpaperSource.NONE) {
                com.nuvio.tv.ui.wallpaper.WallpaperBackground()
            }
            when {
                !uiState.layoutPreferencesReady -> {
                    Unit
                }

                uiState.isLoading && !hasAnyContent -> {
                    Unit
                }

                homeError == noAddonsError && uiState.catalogRows.isEmpty() -> {
                    if (!homeStableGateReleased) {
                        Unit
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.home_no_addons),
                                style = MaterialTheme.typography.bodyLarge,
                                color = NuvioTheme.colors.TextSecondary
                            )
                        }
                    }
                }

                homeError == noCatalogAddonsError && uiState.catalogRows.isEmpty() && !hasCollectionContent && !hasHeroContent -> {
                    if (!homeStableGateReleased) {
                        Unit
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.home_no_catalog_addons),
                                style = MaterialTheme.typography.bodyLarge,
                                color = NuvioTheme.colors.TextSecondary
                            )
                        }
                    }
                }

                homeError != null && uiState.catalogRows.isEmpty() -> {
                    ErrorState(
                        message = homeError ?: stringResource(R.string.error_generic),
                        onRetry = { viewModel.onEvent(HomeEvent.OnRetry) }
                    )
                }

                !uiState.isLoading && !hasAnyContent -> {
                    // Don't show "no catalogs" until the stable gate has released —
                    // addons may still be loading from remote after a cache clear.
                    if (!homeStableGateReleased) {
                        Unit
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(
                                    if (selectedHomeRows != null) R.string.tv_layout_home_no_selected_rows else R.string.web_no_catalogs
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = NuvioTheme.colors.TextSecondary
                            )
                        }
                    }
                }

                else -> {
                    // On first launch, wait for stable content before revealing home.
                    // Once released, never go back to loading (homeStableGateReleased is rememberSaveable).
                    if (!homeStableGateReleased) {
                        Unit
                    } else if (!modernPresentationReady) {
                        Unit
                    } else {
                        // Flip showHomeContentWithAnimation on the next frame so
                        // AnimatedVisibility can run its enter transition.
                        LaunchedEffect(Unit) {
                            if (!showHomeContentWithAnimation) {
                                kotlinx.coroutines.yield()
                                showHomeContentWithAnimation = true
                            }
                        }
                        LaunchedEffect(showHomeContentWithAnimation) {
                            if (showHomeContentWithAnimation) {
                                hasShownInitialHomeContent = true
                            }
                        }
                        // Keep loading visible during the single-frame gap before animation starts.
                        if (!showHomeContentWithAnimation) {
                            Unit
                        }
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showHomeContentWithAnimation,
                            enter = if (hasShownInitialHomeContent) {
                                EnterTransition.None
                            } else {
                                fadeIn(animationSpec = tween(320)) +
                                    slideInVertically(
                                        initialOffsetY = { it / 24 },
                                        animationSpec = tween(320)
                                    )
                            }
                        ) {
                            when (uiState.homeLayout) {
                                HomeLayout.CLASSIC -> ClassicHomeRoute(
                                    viewModel = viewModel,
                                    uiState = uiState,
                                    posterCardStyle = posterCardStyle,
                                    onNavigateToDetail = onNavigateToDetailStable,
                                    onContinueWatchingClick = onContinueWatchingClickStable,
                                    onContinueWatchingDetails = openWatchingDetails,
                                    onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginningStable,
                                    onContinueWatchingPlayManually = onContinueWatchingPlayManuallyStable,
                                    showContinueWatchingManualPlayOption = effectiveAutoplayEnabled,
                                    onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAllStable,
                                    onNavigateToFolderDetail = onNavigateToFolderDetailStable,
                                    isCatalogItemWatched = isCatalogItemWatched,
                                    onCatalogItemLongPress = onCatalogItemLongPress
                                )

                                HomeLayout.GRID -> GridHomeRoute(
                                    viewModel = viewModel,
                                    uiState = uiState,
                                    posterCardStyle = posterCardStyle,
                                    onNavigateToDetail = onNavigateToDetailStable,
                                    onContinueWatchingClick = onContinueWatchingClickStable,
                                    onContinueWatchingDetails = openWatchingDetails,
                                    onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginningStable,
                                    onContinueWatchingPlayManually = onContinueWatchingPlayManuallyStable,
                                    showContinueWatchingManualPlayOption = effectiveAutoplayEnabled,
                                    onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAllStable,
                                    onNavigateToFolderDetail = onNavigateToFolderDetailStable,
                                    isCatalogItemWatched = isCatalogItemWatched,
                                    onCatalogItemLongPress = onCatalogItemLongPress
                                )

                                HomeLayout.MODERN -> ModernHomeRoute(
                                    viewModel = viewModel,
                                    uiState = uiState,
                                    modernPresentation = modernPresentation,
                                    onNavigateToDetail = onNavigateToDetailStable,
                                    onContinueWatchingClick = onContinueWatchingClickStable,
                                    onContinueWatchingDetails = openWatchingDetails,
                                    onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginningStable,
                                    onContinueWatchingPlayManually = onContinueWatchingPlayManuallyStable,
                                    showContinueWatchingManualPlayOption = effectiveAutoplayEnabled,
                                    onNavigateToFolderDetail = onNavigateToFolderDetailStable,
                                    isCatalogItemWatched = isCatalogItemWatched,
                                    onCatalogItemLongPress = onCatalogItemLongPress,
                                    featuredItem = featuredItem,
                                    preferFeaturedOnEntry = preferFeaturedOnEntry,
                                    onOpenFlickPick = onOpenFlickPick,
                                    onPlayFeatured = onPlayFeatured?.let { play ->
                                        { item ->
                                            val watching = uiState.continueWatchingItems.firstOrNull {
                                                it.contentId() == item.id || it.contentId() == item.imdbId
                                            }
                                            if (watching == null) play(item) else onContinueWatchingClickStable(watching)
                                        }
                                    },
                                    onFeaturedRotationAllowed = { canRotateFeatured.value = it }
                                )
                            }
                        }
                    }
                }
            }

            if (showLegacyLiveTv && !topNavigation && uiState.homeLayout == HomeLayout.MODERN && !showHomeLoader) {
                CompositionLocalProvider(LocalLiveTvHintHere provides true) {
                    val end = if (com.nuvio.tv.launcher.rememberNotificationPillVisible()) 58.dp else 22.dp
                    LiveTvHomeHint(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = end))
                }
            }
            if (showHomeLoader) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    LoadingIndicator()
                }
            }

            if (onOpenFlickPick != null && (!hasAnyContent || !showHomeContentWithAnimation || homeError != null && uiState.catalogRows.isEmpty())) {
                FlickPickShortcut(onOpenFlickPick, Modifier.align(Alignment.TopEnd).padding(end = 22.dp, top = LocalTopNavigationOverlayHeight.current + 10.dp))
            }

            val startupAuthNotice = uiState.startupAuthNotice
            if (startupAuthNotice != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = NuvioTheme.spacing.xl)
                        .background(
                            color = Color(0xFF5A1C1C),
                            shape = RoundedCornerShape(10.dp)
                        )
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = when (startupAuthNotice) {
                            StartupAuthNotice.NUVIO -> stringResource(R.string.auth_notice_nuvio_logged_out)
                            StartupAuthNotice.TRAKT -> stringResource(R.string.auth_notice_trakt_logged_out)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextPrimary
                    )
                }
            }
        }
    }
    }

    val selectedPoster = posterOptionsTarget
    if (selectedPoster != null) {
        val item = selectedPoster.item
        val statusKey = homeItemStatusKey(item.id, item.apiType)
        val isSeries = isSeriesLikeType(item.apiType)
        com.nuvio.tv.ui.components.posteroptions.PosterOptionsDialog(
            source = selectedPoster.source, onCatalogMix = onCatalogMix,
            mixItem = item.copy(sourceAddonBaseUrl = selectedPoster.addonBaseUrl.takeIf { it.isNotBlank() } ?: item.sourceAddonBaseUrl),
            title = item.name,
            isInLibrary = uiState.posterLibraryMembership[statusKey] == true,
            isLibraryPending = statusKey in uiState.posterLibraryPending,
            isWatched = movieWatchedStatus[statusKey] == true,
            isWatchedPending = statusKey in uiState.movieWatchedPending,
            onDismiss = { posterOptionsTarget = null },
            onDetails = {
                onNavigateToDetailStable(item.id, item.apiType, selectedPoster.addonBaseUrl)
                posterOptionsTarget = null
            },
            onToggleLibrary = {
                viewModel.togglePosterLibrary(item, selectedPoster.addonBaseUrl)
                posterOptionsTarget = null
            },
            onManageLists = {
                viewModel.openPosterListPicker(item, selectedPoster.addonBaseUrl)
                posterOptionsTarget = null
            },
            onToggleWatched = {
                fun apply(watchedAt: Long?) {
                    if (!isSeries) viewModel.togglePosterMovieWatched(item, watchedAt)
                    else viewModel.togglePosterSeriesWatched(item, watchedAt)
                    posterOptionsTarget = null
                }
                if (movieWatchedStatus[statusKey] == true) apply(null) else chooseWatchedDate(::apply)
            }
        )
    }

    if (uiState.showPosterListPicker) {
        val contentType = uiState.posterListPickerContentType.orEmpty()
        val destinationTabs = uiState.libraryListTabs.filter { tab ->
            tab.supportsMembershipFor(contentType)
        }
        PosterListPickerDialog(
            title = uiState.posterListPickerTitle ?: stringResource(R.string.detail_lists_fallback),
            tabs = destinationTabs,
            membership = uiState.posterListPickerMembership,
            isPending = uiState.posterListPickerPending,
            error = uiState.posterListPickerError,
            onToggle = { key -> viewModel.togglePosterListPickerMembership(key) },
            onSave = { viewModel.savePosterListPickerMembership() },
            onDismiss = { viewModel.dismissPosterListPicker() },
            preferredSourceId = uiState.librarySourceMode.providerId?.storageId
        )
    }

    if (uiState.posterListPickerRemovalConfirmations.isNotEmpty()) {
        TrackingRemovalConfirmationDialog(
            itemTitle = uiState.posterListPickerTitle.orEmpty(),
            confirmations = uiState.posterListPickerRemovalConfirmations,
            isPending = uiState.posterListPickerPending,
            onConfirm = viewModel::confirmPosterListPickerRemoval,
            onDismiss = viewModel::cancelPosterListPickerRemoval
        )
    }
}

@Composable
private fun rememberMarkContinueWatching(viewModel: HomeViewModel): (ContinueWatchingItem) -> Unit {
    val chooseWatchedDate = com.nuvio.tv.ui.components.rememberWatchedDatePicker()
    return remember(viewModel, chooseWatchedDate) {
        { item -> chooseWatchedDate { viewModel.onEvent(HomeEvent.OnMarkContinueWatchingWatched(item, it)) } }
    }
}

@Composable
private fun ClassicHomeRoute(
    viewModel: HomeViewModel,
    uiState: HomeUiState,
    posterCardStyle: PosterCardStyle,
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingDetails: (ContinueWatchingItem) -> Unit,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit,
    showContinueWatchingManualPlayOption: Boolean,
    onNavigateToCatalogSeeAll: (String, String, String) -> Unit,
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String, CatalogMixSource?) -> Unit
) {
    val focusState by viewModel.focusState.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    ClassicHomeContent(
        uiState = uiState,
        posterCardStyle = posterCardStyle,
        focusState = focusState,
        scrollToTopTrigger = scrollToTopTrigger,
        trailerPreviewUrls = viewModel.trailerPreviewUrls,
        trailerPreviewAudioUrls = viewModel.trailerPreviewAudioUrls,
        onNavigateToDetail = onNavigateToDetail,
        onContinueWatchingClick = onContinueWatchingClick,
        onContinueWatchingDetails = onContinueWatchingDetails,
        onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginning,
        onContinueWatchingPlayManually = onContinueWatchingPlayManually,
        showContinueWatchingManualPlayOption = showContinueWatchingManualPlayOption,
        onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAll,
        onNavigateToFolderDetail = onNavigateToFolderDetail,
        onMarkContinueWatchingWatched = rememberMarkContinueWatching(viewModel),
        onRemoveContinueWatching = { contentId, season, episode, isNextUp ->
            viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
        },
        isCatalogItemWatched = isCatalogItemWatched,
        onCatalogItemLongPress = onCatalogItemLongPress,
        onRequestTrailerPreview = { item ->
            viewModel.requestTrailerPreview(item)
        },
        onItemFocus = { item ->
            viewModel.onItemFocus(item)
        },
        onSaveFocusState = { vi, vo, rk, ikm, m, ma, ri, ii ->
            viewModel.saveFocusState(vi, vo, rk, ikm, m, ma, ri, ii)
            // Authoritative: this is the row that actually held focus when Home went away.
            viewModel.setLiveFocusedRowKey(rk)
        },
        onFocusedRowKeyChanged = remember(viewModel) {
            { key: String? -> viewModel.setLiveFocusedRowKey(key) }
        },
        onRequestLazyCatalogLoad = remember(viewModel) {
            { catalogKey: String -> viewModel.requestLazyCatalogLoad(catalogKey) }
        }
    )
}

@Composable
private fun GridHomeRoute(
    viewModel: HomeViewModel,
    uiState: HomeUiState,
    posterCardStyle: PosterCardStyle,
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingDetails: (ContinueWatchingItem) -> Unit,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit,
    showContinueWatchingManualPlayOption: Boolean,
    onNavigateToCatalogSeeAll: (String, String, String) -> Unit,
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String, CatalogMixSource?) -> Unit
) {
    val gridFocusState by viewModel.gridFocusState.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    GridHomeContent(
        onFocusedRowKeyChanged = remember(viewModel) {
            { key: String? -> viewModel.setLiveFocusedRowKey(key) }
        },
        uiState = uiState,
        posterCardStyle = posterCardStyle,
        gridFocusState = gridFocusState,
        scrollToTopTrigger = scrollToTopTrigger,
        onNavigateToDetail = onNavigateToDetail,
        onContinueWatchingClick = onContinueWatchingClick,
        onContinueWatchingDetails = onContinueWatchingDetails,
        onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginning,
        onContinueWatchingPlayManually = onContinueWatchingPlayManually,
        showContinueWatchingManualPlayOption = showContinueWatchingManualPlayOption,
        onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAll,
        onNavigateToFolderDetail = onNavigateToFolderDetail,
        onMarkContinueWatchingWatched = rememberMarkContinueWatching(viewModel),
        onRemoveContinueWatching = remember(viewModel) {
            { contentId, season, episode, isNextUp ->
                viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
            }
        },
        isCatalogItemWatched = isCatalogItemWatched,
        onCatalogItemLongPress = onCatalogItemLongPress,
        onItemFocus = remember(viewModel) {
            { item ->
                viewModel.onItemFocus(item)
            }
        },
        onSaveGridFocusState = remember(viewModel) {
            { vi, vo, key ->
                viewModel.saveGridFocusState(vi, vo, focusedItemKey = key)
            }
        }
    )
}

@Composable
private fun ModernHomeRoute(
    viewModel: HomeViewModel,
    uiState: HomeUiState,
    modernPresentation: ModernHomePresentationState,
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingDetails: (ContinueWatchingItem) -> Unit,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit,
    showContinueWatchingManualPlayOption: Boolean,
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String, CatalogMixSource?) -> Unit,
    featuredItem: MetaPreview?,
    preferFeaturedOnEntry: Boolean,
    onOpenFlickPick: (() -> Unit)?,
    onPlayFeatured: ((MetaPreview) -> Unit)?,
    onFeaturedRotationAllowed: (Boolean) -> Unit
) {
    val focusState by viewModel.focusState.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    // Passed down as State, not values: enrichment changes on most focus moves, and reading it
    // here recomposed all of the home content for each one.
    val enrichingItemId = viewModel.enrichingItemId.collectAsStateWithLifecycle()
    val enrichedPreviews = viewModel.enrichedPreviews.collectAsStateWithLifecycle()
    val requestTrailerPreview = remember(viewModel) {
        { itemId: String, title: String, releaseInfo: String?, apiType: String ->
            viewModel.requestTrailerPreview(itemId, title, releaseInfo, apiType)
        }
    }
    val loadMoreCatalog = remember(viewModel) {
        { catalogId: String, addonId: String, type: String ->
            viewModel.onEvent(HomeEvent.OnLoadMoreCatalog(catalogId, addonId, type))
        }
    }
    val removeContinueWatching = remember(viewModel) {
        { contentId: String, season: Int?, episode: Int?, isNextUp: Boolean ->
            viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
        }
    }
    val saveModernFocusState = remember(viewModel) {
        { vi: Int, vo: Int, rk: String?, ikm: Map<String, String>, m: Map<String, Int>, ma: Map<String, String>, ri: Int, ii: Int ->
            viewModel.saveFocusState(vi, vo, rk, ikm, m, ma, ri, ii)
            // Authoritative: this is the row that actually held focus when Home went away.
            viewModel.setLiveFocusedRowKey(rk)
        }
    }
    val preloadAdjacentItem = remember(viewModel) {
        { item: MetaPreview ->
            viewModel.preloadAdjacentItem(item)
        }
    }
    ModernHomeContent(
        uiState = uiState,
        modernPresentation = modernPresentation,
        focusState = focusState,
        scrollToTopTrigger = scrollToTopTrigger,
        enrichingItemId = enrichingItemId,
        enrichedPreviews = enrichedPreviews,
        trailerPreviewUrls = viewModel.trailerPreviewUrls,
        trailerPreviewAudioUrls = viewModel.trailerPreviewAudioUrls,
        onNavigateToDetail = onNavigateToDetail,
        onContinueWatchingClick = onContinueWatchingClick,
        onContinueWatchingDetails = onContinueWatchingDetails,
        onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginning,
        onContinueWatchingPlayManually = onContinueWatchingPlayManually,
        showContinueWatchingManualPlayOption = showContinueWatchingManualPlayOption,
        onRequestTrailerPreview = requestTrailerPreview,
        onLoadMoreCatalog = loadMoreCatalog,
        onMarkContinueWatchingWatched = rememberMarkContinueWatching(viewModel),
        onRemoveContinueWatching = removeContinueWatching,
        isCatalogItemWatched = isCatalogItemWatched,
        onCatalogItemLongPress = onCatalogItemLongPress,
        onNavigateToFolderDetail = onNavigateToFolderDetail,
        onItemFocus = remember(viewModel) {
            { item -> viewModel.onItemFocus(item) }
        },
        onPreloadAdjacentItem = preloadAdjacentItem,
        onSaveFocusState = saveModernFocusState,
        featuredItem = featuredItem,
        preferFeaturedOnEntry = preferFeaturedOnEntry,
        onOpenFlickPick = onOpenFlickPick,
        onPlayFeatured = onPlayFeatured,
        onRequestFeaturedTrailer = viewModel::requestTrailerPreview,
        onFeaturedRotationAllowed = onFeaturedRotationAllowed,
        onFocusedRowKeyChanged = remember(viewModel) {
            { key: String? -> viewModel.setLiveFocusedRowKey(key) }
        },
        onRequestLazyCatalogLoad = remember(viewModel) {
            { catalogKey: String -> viewModel.requestLazyCatalogLoad(catalogKey) }
        },
        artworkStartInset = LocalRootContentInset.current
    )
}
