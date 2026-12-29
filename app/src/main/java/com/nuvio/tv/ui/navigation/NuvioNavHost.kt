package com.nuvio.tv.ui.navigation

import com.nuvio.tv.launcher.RecommendationTarget
import com.nuvio.tv.ui.screens.tvmix.streamRoute
import com.nuvio.tv.ui.screens.tvmix.TV_MIX_ROUTE

import com.nuvio.tv.ui.theme.NuvioMotion
import com.nuvio.tv.ui.components.PlaybackAvailabilityProvider
import com.nuvio.tv.ui.components.LocalPlaybackAvailability
import com.nuvio.tv.ui.components.canStream
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.R
import com.nuvio.tv.LocalRootContentInset
import com.nuvio.tv.LocalSidebarRoutes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import com.nuvio.tv.core.player.LocalBackgroundTrailerController
import com.nuvio.tv.ui.screens.home.HOME_HERO_TRAILER_OWNER
import com.nuvio.tv.ui.components.BackgroundTrailerLayer
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder

import androidx.compose.animation.core.tween
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.core.party.PartyMedia
import com.nuvio.tv.domain.model.ExperienceMode
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.data.mediaserver.ServerCatalog
import com.nuvio.tv.ui.screens.CatalogSeeAllScreen
import com.nuvio.tv.ui.screens.ExperienceModeSelectionScreen
import com.nuvio.tv.ui.screens.LayoutSelectionScreen
import com.nuvio.tv.ui.screens.detail.MetaDetailsScreen
import com.nuvio.tv.ui.screens.home.HomeScreen
import com.nuvio.tv.ui.screens.addon.AddonManagerScreen
import com.nuvio.tv.ui.screens.addon.CatalogOrderScreen
import com.nuvio.tv.ui.screens.library.LibraryScreen
import com.nuvio.tv.ui.screens.player.PlayerExitReason
import com.nuvio.tv.ui.screens.player.PlayerScreen
import com.nuvio.tv.ui.screens.player.PostPlayRecommendation
import com.nuvio.tv.ui.screens.player.playerBackOpensCurrentEpisodeStreams
import com.nuvio.tv.ui.screens.player.playerEpisodeChangedInPlace
import com.nuvio.tv.ui.screens.player.playerErrorBackOpensCurrentEpisodeStreams
import com.nuvio.tv.ui.screens.party.PartyScreen
import com.nuvio.tv.ui.screens.plugin.PluginScreen
import com.nuvio.tv.ui.screens.search.DiscoverScreen
import com.nuvio.tv.ui.screens.search.SearchScreen
import com.nuvio.tv.ui.screens.settings.AboutScreen
import com.nuvio.tv.ui.screens.settings.LayoutSettingsScreen
import com.nuvio.tv.ui.screens.settings.LicensesAttributionsScreen
import com.nuvio.tv.ui.screens.settings.PlaybackSettingsScreen
import com.nuvio.tv.ui.screens.settings.SettingsScreen
import com.nuvio.tv.ui.screens.settings.TvLayoutCustomization
import com.nuvio.tv.ui.screens.settings.TV_LAYOUT_CUSTOMIZATION
import com.nuvio.tv.ui.screens.settings.tvLayoutCustomizationRoute
import com.nuvio.tv.ui.screens.settings.SupportersContributorsScreen
import com.nuvio.tv.ui.screens.settings.ThemeSettingsScreen
import com.nuvio.tv.ui.screens.settings.TrackingSettingsScreen
import com.nuvio.tv.ui.screens.settings.TmdbSettingsScreen
import com.nuvio.tv.ui.screens.stream.StreamScreen
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import com.nuvio.tv.ui.screens.account.AuthQrSignInScreen
import com.nuvio.tv.ui.screens.cast.CastDetailScreen
import com.nuvio.tv.ui.screens.profile.ProfileSelectionMode
import com.nuvio.tv.ui.screens.profile.ProfileSelectionScreen
import com.nuvio.tv.ui.screens.tmdb.TmdbEntityBrowseScreen
import com.nuvio.tv.ui.screens.home.HeroBackdropState
import com.nuvio.tv.livetv.calendar.CalendarDetailPreview
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos

@Composable
fun NuvioNavHost(
    navController: NavHostController,
    startDestination: String = Screen.Home.route,
    hideBuiltInHeaders: Boolean = false
) {
    // The session owner below only supplies a store, not a Hilt factory. Resolve the
    // shared mix coordinator from the activity before installing that owner.
    val mixViewModel: com.nuvio.tv.ui.screens.tvmix.TvMixViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val queueVm: com.nuvio.tv.ui.components.PlaybackQueueViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val ratingsOwner = checkNotNull(LocalViewModelStoreOwner.current)
    val activity = LocalActivity.current
    DisposableEffect(mixViewModel) {
        onDispose {
            if (activity?.isChangingConfigurations != true) mixViewModel.end()
        }
    }
    PlaybackAvailabilityProvider {
        com.nuvio.tv.ui.components.ConnectReceiverLifecycle(navController)
        com.nuvio.tv.ui.components.QueueNavigator(navController, vm = queueVm, generator = mixViewModel)
        // The NavController keeps its back stack ViewModels in the store of the owner it is
        // composed under, so use the session store when MainActivity provides one.
        val navViewModelStoreOwner = LocalNavViewModelStoreOwner.current
            ?: checkNotNull(LocalViewModelStoreOwner.current)
        val videoTargets = androidx.compose.runtime.remember(navController) {
            com.nuvio.tv.livetv.ui.LiveVideoTargets()
        }
        CompositionLocalProvider(
            LocalViewModelStoreOwner provides navViewModelStoreOwner,
            com.nuvio.tv.livetv.ui.LocalLiveVideoTargets provides videoTargets
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                LocalBackgroundTrailerController.current?.let { controller ->
                    BackgroundTrailerLayer(controller = controller)
                }
                PlaybackNavHost(navController, startDestination, hideBuiltInHeaders, mixViewModel, queueVm, ratingsOwner)
            }
        }
    }
}

// Root destinations carry the legacy sidebar inset themselves so the NavHost container
// keeps a constant width while navigating between root and non-root routes.
internal fun NavGraphBuilder.rootComposable(
    route: String,
    content: @Composable (NavBackStackEntry) -> Unit
) {
    composable(route) { backStackEntry ->
        val onTopRootBack = LocalTopRootBack.current
        androidx.activity.compose.BackHandler(enabled = onTopRootBack != null) { onTopRootBack?.invoke() }
        // Fullscreen can change while this destination stays on the back stack.
        val inset = if (route in LocalSidebarRoutes.current) LocalRootContentInset.current else 0.dp
        Box(modifier = Modifier.padding(start = inset)) {
            content(backStackEntry)
        }
    }
}

@Composable
private fun PlaybackNavHost(
    navController: NavHostController,
    startDestination: String,
    hideBuiltInHeaders: Boolean,
    mixViewModel: com.nuvio.tv.ui.screens.tvmix.TvMixViewModel,
    queueVm: com.nuvio.tv.ui.components.PlaybackQueueViewModel,
    ratingsOwner: androidx.lifecycle.ViewModelStoreOwner
) {
    val recoveryContext = LocalContext.current
    val returnToGuide = androidx.compose.runtime.remember {
        com.nuvio.tv.livetv.multiview.MultiviewRecovery.takeGuideReturn(recoveryContext)
    }
    androidx.compose.runtime.LaunchedEffect(returnToGuide) {
        if (returnToGuide) {
            android.util.Log.i("Multiview", "Recovering interrupted Multiview to the Live TV guide")
            navController.navigate(Screen.LiveTv.route) {
                popUpTo(navController.graph.startDestinationId)
                launchSingleTop = true
            }
        }
    }
    val mixPlaying by mixViewModel.session.playing.collectAsStateWithLifecycle()
    fun returnToMix() {
        if (!navController.popBackStack(TV_MIX_ROUTE, inclusive = false)) {
            val id = mixViewModel.state.value.mixId
            if (id != null) navController.navigate("tv-mix/$id?manage=false") {
                popUpTo(Screen.Home.route)
                launchSingleTop = true
            }
        }
    }
    val externalMixReturn by mixViewModel.session.externalReturn.collectAsStateWithLifecycle()
    val mixSourceFailure by mixViewModel.session.sourceFailures.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(mixSourceFailure) {
        mixSourceFailure?.let { failed ->
            mixViewModel.session.sourceFailures.compareAndSet(failed, null)
            if (mixViewModel.sourceUnavailable(failed)) returnToMix()
        }
    }
    androidx.compose.runtime.LaunchedEffect(externalMixReturn) {
        externalMixReturn?.let { returned ->
            mixViewModel.session.externalReturn.value = null
            if (mixViewModel.session.playing.value == returned.playing) {
                if (returned.completed) mixViewModel.completed(returned.autoplay) else mixViewModel.session.end()
                returnToMix()
            }
        }
    }
    var ratingRequest by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<com.nuvio.tv.core.tracking.WatchedRatingRequest?>(null) }
    val currentEntry by navController.currentBackStackEntryAsState()
    val route = currentEntry?.destination?.route
    androidx.compose.runtime.LaunchedEffect(route) {
        if (route?.startsWith("livetv/") == true || route?.startsWith("party") == true) ratingRequest = null
        if (route != null && !route.startsWith("tv-mix/") && !route.startsWith("stream/") && !route.startsWith("player/")) mixViewModel.end()
    }
    val pendingRating = ratingRequest
    com.nuvio.tv.ui.screens.detail.WatchedRatingPromptHost(pendingRating, ratingsOwner,
        canShow = route != null && !route.startsWith("player/") && !route.startsWith("livetv/") && !route.startsWith("party")) {
        if (ratingRequest == pendingRating) ratingRequest = null
    }
    com.nuvio.tv.livetv.sports.SportsHost(navController)
    com.nuvio.tv.livetv.reminders.LiveTvReminderHost(navController)
    val playbackAvailability = LocalPlaybackAvailability.current
    fun findGuideTitle(listing: com.nuvio.tv.livetv.ui.GuideLookup) {
        navController.navigate(Screen.Search.route)
        navController.currentBackStackEntry?.savedStateHandle?.set("guideLookup", listing.toBundle())
    }

    fun openCatalogMix(name: String, shows: List<MetaPreview>) {
        val id = mixViewModel.prepareCatalogMix(name, shows) ?: return
        navController.navigate("tv-mix/$id?manage=false")
    }

    fun playFlickPick(source: Screen, title: MetaPreview, profile: Int) {
        if (navController.currentDestination?.route != source.route) return
        if (title.type == ContentType.SERIES) {
            navController.navigate(Screen.Detail.createRoute(itemId = title.id, itemType = title.apiType,
                heroBackdropUrl = title.backdropUrl, playOnLoad = true))
            navController.currentBackStackEntry?.savedStateHandle?.set("flickPickProfileId", profile)
            return
        }
        val imdb = title.imdbId?.takeIf { title.id.startsWith("tmdb:") }
        val videoId = when {
            imdb == null -> title.id.removePrefix("imdb:")
            playbackAvailability.canStream("movie", imdb) -> imdb
            playbackAvailability.canStream("movie", title.id) -> title.id
            else -> imdb
        }
        navController.navigate(Screen.Stream.createRoute(videoId = videoId, contentType = "movie", title = title.name,
            contentId = videoId, contentName = title.name, poster = title.poster, backdrop = title.background,
            logo = title.logo, year = title.releaseInfo, genres = title.genres.joinToString(", "),
            profileId = profile, autoSelectStream = true)) { launchSingleTop = true }
    }
    val context = LocalContext.current
    val backgroundTrailerController = LocalBackgroundTrailerController.current
    fun isLeavingFramedHeroTrailer(): Boolean {
        val controller = backgroundTrailerController ?: return false
        return controller.activeRequest?.bounds != null &&
            controller.isRenderingFor(HOME_HERO_TRAILER_OWNER) &&
            !controller.isPinned(HOME_HERO_TRAILER_OWNER)
    }

    fun coversPreviousScreen(route: String): Boolean {
        return (route.startsWith("detail/") || route.startsWith("folder_detail/")) &&
            backgroundTrailerController?.activeRequest == null
    }

    fun isStreamToPlayer(from: String, to: String): Boolean {
        return from.startsWith("stream/") && to.startsWith("player/")
    }

    fun isPlayerToStream(from: String, to: String): Boolean {
        return from.startsWith("player/") && to.startsWith("stream/")
    }

    fun openMultiview(channelKey: String?) {
        com.nuvio.tv.livetv.multiview.MultiviewRouteAccess.request(channelKey)
        navController.navigate(Screen.Multiview.route) { launchSingleTop = true }
    }

    fun openPartyMedia(media: PartyMedia) {
        if (navController.currentDestination?.route?.startsWith("player/") == true) navController.popBackStack()
        navController.navigate(
            Screen.Stream.createRoute(
                videoId = media.videoId ?: media.metaId,
                contentType = media.type,
                title = media.title,
                poster = media.poster,
                backdrop = media.background,
                logo = media.logo,
                season = media.season,
                episode = media.episode,
                episodeName = media.episodeTitle,
                contentId = media.metaId,
                contentName = media.title,
                manualSelection = true
            )
        )
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = {
            val from = initialState.destination.route.orEmpty()
            val to = targetState.destination.route.orEmpty()
            val isAutoPlayNav = targetState.arguments
                ?.getString("autoPlayNav")
                ?.toBooleanStrictOrNull() == true
            if (isStreamToPlayer(from, to) && isAutoPlayNav) {
                EnterTransition.None
            } else {
                fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.medium))
            }
        },
        exitTransition = {
            val from = initialState.destination.route.orEmpty()
            val to = targetState.destination.route.orEmpty()
            val isAutoPlayNav = targetState.arguments
                ?.getString("autoPlayNav")
                ?.toBooleanStrictOrNull() == true
            if (isStreamToPlayer(from, to) && isAutoPlayNav) {
                ExitTransition.None
            } else if (isLeavingFramedHeroTrailer() || coversPreviousScreen(to)) {
                fadeOut(animationSpec = tween(NuvioMotion.tokens.durations.medium), targetAlpha = 1f)
            } else {
                fadeOut(animationSpec = tween(NuvioMotion.tokens.durations.medium))
            }
        },
        popEnterTransition = {
            val from = initialState.destination.route.orEmpty()
            val to = targetState.destination.route.orEmpty()
            val isAutoPlayNav = initialState.arguments
                ?.getString("autoPlayNav")
                ?.toBooleanStrictOrNull() == true
            if (isPlayerToStream(from, to) && isAutoPlayNav) {
                EnterTransition.None
            } else if (coversPreviousScreen(from)) {
                fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.medium), initialAlpha = 1f)
            } else {
                fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.medium))
            }
        },
        popExitTransition = {
            val from = initialState.destination.route.orEmpty()
            val to = targetState.destination.route.orEmpty()
            val isAutoPlayNav = initialState.arguments
                ?.getString("autoPlayNav")
                ?.toBooleanStrictOrNull() == true
            if (isPlayerToStream(from, to) && isAutoPlayNav) {
                ExitTransition.None
            } else {
                fadeOut(animationSpec = tween(NuvioMotion.tokens.durations.medium))
            }
        }
    ) {
        composable(Screen.ExperienceModeSelection.route) {
            val launchRoute = LocalLaunchRoute.current
            ExperienceModeSelectionScreen(
                onContinue = { mode ->
                    val destination = if (mode == ExperienceMode.ESSENTIAL) {
                        launchRoute
                    } else {
                        Screen.LayoutSelection.route
                    }
                    navController.navigate(destination) {
                        popUpTo(Screen.ExperienceModeSelection.route) { inclusive = true }
                    }
                }
            )
        }

        composable(Screen.LayoutSelection.route) {
            val launchRoute = LocalLaunchRoute.current
            LayoutSelectionScreen(
                onContinue = {
                    navController.navigate(launchRoute) {
                        popUpTo(Screen.LayoutSelection.route) { inclusive = true }
                    }
                }
            )
        }

        rootComposable(Screen.LiveTv.route) { entry ->
            // Reuse Home's live state so its selected channel/group survives opening the guide.
            // Live TV can also be the start destination, with no Home entry on the back stack.
            val liveTvOwner = androidx.compose.runtime.remember(entry) {
                runCatching { navController.getBackStackEntry(Screen.Home.route) }.getOrNull() ?: entry
            }
            val vm: com.nuvio.tv.livetv.ui.LiveTvViewModel = androidx.hilt.navigation.compose.hiltViewModel(liveTvOwner)
            com.nuvio.tv.livetv.ui.LiveTvGuideScreen(
                showGuide = entry.consumeSectionRequest(),
                viewModel = vm,
                onOpenFullscreen = { com.nuvio.tv.livetv.ui.LiveTvFullscreen.request() },
                onOpenSettings = { navController.navigate(Screen.LiveTvSettings.route) },
                onMultiview = ::openMultiview,
                onReturnToSports = {
                    if (!navController.popBackStack(Screen.Sports.route, inclusive = false)) {
                        navController.navigate(Screen.Sports.route) {
                            popUpTo(Screen.LiveTv.route) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                },
                onFindInNuvio = ::findGuideTitle
            )
        }
        composable(Screen.Multiview.route) { entry ->
            val request = androidx.compose.runtime.remember(entry) {
                com.nuvio.tv.livetv.multiview.MultiviewRouteAccess.takeRequest()
            }
            if (request != null) {
                com.nuvio.tv.livetv.multiview.MultiviewScreen(onBack = { navController.popBackStack() },
                    initialChannelKey = request.channelKey)
            } else {
                androidx.compose.runtime.LaunchedEffect(entry) {
                    navController.navigate(Screen.LiveTv.route) {
                        popUpTo(Screen.Multiview.route) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            }
        }
        for (sportsRoute in listOf(Screen.Sports.route, Screen.CalendarGame.route)) rootComposable(sportsRoute) { entry ->
            com.nuvio.tv.livetv.sports.SportsScreen(
                showHub = entry.consumeSectionRequest(),
                initialEventId = entry.arguments?.getString("eventId"),
                onCloseInitialEvent = if (sportsRoute == Screen.CalendarGame.route) ({ navController.popBackStack(); Unit }) else null,
                onChannelMultiview = ::openMultiview,
                onOpenLive = {
                    com.nuvio.tv.livetv.ui.LiveTvFullscreen.request()
                    navController.navigate(Screen.LiveTv.route) { launchSingleTop = true }
                },
                onOpenGuide = {
                    com.nuvio.tv.livetv.sports.SportsLaunch.clearReturn()
                    navController.navigate(Screen.LiveTv.route) { launchSingleTop = true }
                },
                onOpenSettings = { navController.navigate(Screen.LiveTvSettings.route) },
                onFindInNuvio = ::findGuideTitle
            )
        }
        for (route in listOf(Screen.Recordings.route, Screen.SettingsRecordings.route)) rootComposable(route) {
            com.nuvio.tv.livetv.record.RecordingsScreen(onPlay = { url, title, poster, recordingId, fromStart ->
                navController.navigate(Screen.Player.createRoute(
                    streamUrl = url,
                    title = title,
                    contentName = title,
                    contentType = com.nuvio.tv.livetv.record.RecordingResume.CONTENT_TYPE,
                    contentId = com.nuvio.tv.livetv.record.RecordingResume.contentIdFor(recordingId),
                    poster = poster,
                    startFromBeginning = fromStart
                ))
            })
        }
        rootComposable(Screen.Calendar.route) {
            com.nuvio.tv.livetv.calendar.CalendarScreen(
                onDetail = { id, type, title, artwork ->
                    navController.navigate(Screen.Detail.createRoute(id, type))
                    navController.currentBackStackEntry?.savedStateHandle?.apply {
                        set("calendarPreviewTitle", title)
                        set("calendarPreviewArtwork", artwork)
                    }
                },
                onSports = { id -> navController.navigate(Screen.CalendarGame.createRoute(id)) { launchSingleTop = true } },
                onEditSports = { navController.navigate(Screen.CalendarTeams.route) { launchSingleTop = true } }
            )
        }
        composable(Screen.CalendarTeams.route) {
            com.nuvio.tv.livetv.calendar.CalendarSportsPicker { navController.popBackStack() }
        }
        composable(Screen.OnDemand.route) {
            val vm: com.nuvio.tv.livetv.ondemand.OnDemandViewModel = androidx.hilt.navigation.compose.hiltViewModel()
            val context = androidx.compose.ui.platform.LocalContext.current
            val homeEntry = androidx.compose.runtime.remember {
                runCatching { navController.getBackStackEntry(Screen.Home.route) }.getOrNull()
            }
            val homeSettings = homeEntry?.let {
                val homeVm: com.nuvio.tv.ui.screens.home.HomeViewModel = androidx.hilt.navigation.compose.hiltViewModel(it)
                homeVm.layoutState.collectAsStateWithLifecycle().value
            }
            var selectedUid by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
            val providerItem by androidx.compose.runtime.produceState<com.nuvio.tv.livetv.ondemand.VodItem?>(null, selectedUid) {
                value = selectedUid?.let { com.nuvio.tv.livetv.ondemand.onDemandRepository(context).itemByUid(it) }
            }
            val play: (String, String, String, String?) -> Unit = { url, title, type, poster ->
                selectedUid = null
                navController.navigate(Screen.Player.createRoute(streamUrl = url, title = title,
                    contentType = type, contentName = title, poster = poster,
                    addonName = com.nuvio.tv.livetv.ondemand.OnDemandStreams.GROUP_NAME))
            }
            com.nuvio.tv.livetv.ondemand.OnDemandHomeScreen(
                onBack = { navController.popBackStack() },
                homeSettings = homeSettings,
                onOpenDetail = { _, _, _, uid -> selectedUid = uid },
                onPlay = play,
                onOpenSearch = { navController.navigate(Screen.OnDemandSearch.route) { launchSingleTop = true } },
                viewModel = vm
            )
            providerItem?.let { item ->
                com.nuvio.tv.livetv.ondemand.ProviderDetailDialog(item = item, viewModel = vm,
                    onDismiss = { selectedUid = null },
                    onPlay = { url, title, poster -> play(url, title,
                        if (item.kind == com.nuvio.tv.livetv.ondemand.VodKind.SERIES) "series" else "movie", poster) })
            }
        }
        composable(Screen.OnDemandSearch.route) {
            com.nuvio.tv.livetv.ondemand.OnDemandLibrarySearchScreen(
                onBack = { navController.popBackStack() },
                onPlay = { url, title, type, poster ->
                    navController.navigate(Screen.Player.createRoute(streamUrl = url, title = title,
                        contentType = type, contentName = title, poster = poster,
                        addonName = com.nuvio.tv.livetv.ondemand.OnDemandStreams.GROUP_NAME))
                }
            )
        }
        composable(Screen.LiveTvSettings.route) {
            androidx.activity.compose.BackHandler { navController.popBackStack() }
            com.nuvio.tv.ui.screens.settings.LiveTvSettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenRecordings = { navController.navigate(Screen.SettingsRecordings.route) { launchSingleTop = true } },
                onOpenIptvLibrary = { navController.navigate(Screen.OnDemand.route) { launchSingleTop = true } })
        }
        composable(TV_MIX_ROUTE, arguments = listOf(
            navArgument("mixId") { type = NavType.StringType },
            navArgument("manage") { type = NavType.BoolType; defaultValue = false }
        )) { entry ->
            com.nuvio.tv.ui.screens.tvmix.TvMixScreen(
                id = entry.arguments?.getString("mixId").orEmpty(),
                manageOnOpen = entry.arguments?.getBoolean("manage") == true,
                viewModel = mixViewModel,
                onBack = { navController.popBackStack() },
                onPlay = { selection ->
                    navController.navigate(selection.streamRoute(mixViewModel.session.playing.value?.profileId))
                }
            )
        }
        val playRecommendation: (RecommendationTarget, Boolean) -> Unit = { target, returnHome ->
            when (target) {
                is RecommendationTarget.Movie -> navController.navigate(Screen.Stream.createRoute(
                    videoId = target.id, contentType = "movie", title = target.title, contentId = target.id,
                    contentName = target.title, manualSelection = true, userOpenedPicker = true,
                    returnToHomeOnBack = returnHome))
                is RecommendationTarget.Series -> navController.navigate(Screen.Detail.createRoute(
                    itemId = target.id, itemType = "series", returnToHomeOnBack = returnHome))
                is RecommendationTarget.Search -> {
                    navController.navigate(Screen.Search.route)
                    navController.currentBackStackEntry?.savedStateHandle?.set("recommendationQuery", target.query)
                }
            }
        }
        listOf(Screen.Home.route, Screen.Shows.route, Screen.Movies.route).forEach { route ->
        rootComposable(route) {
            val mediaSection = when (route) {
                Screen.Shows.route -> com.nuvio.tv.domain.model.MediaHomeSection.SHOWS
                Screen.Movies.route -> com.nuvio.tv.domain.model.MediaHomeSection.MOVIES
                else -> null
            }
            CompositionLocalProvider(
                com.nuvio.tv.livetv.home.LocalLiveTvHomeActions provides
                    com.nuvio.tv.livetv.home.LiveTvHomeActions(
                        onHome = mediaSection == null,
                        openFullscreen = {
                            com.nuvio.tv.livetv.ui.LiveTvFullscreen.request()
                            navController.navigate(Screen.LiveTv.route) { launchSingleTop = true }
                        },
                        openGuide = {
                            navController.navigate(Screen.LiveTv.route) { launchSingleTop = true }
                        }
                    )
            ) {
                HomeScreen(
                    mediaSection = mediaSection,
                    onOpenFlickPick = if (mediaSection == com.nuvio.tv.domain.model.MediaHomeSection.MOVIES) {
                        { navController.navigate(Screen.FlickPick.route) { launchSingleTop = true } }
                    } else null,
                    onPlayFeatured = { item ->
                        navController.navigate(Screen.Detail.createRoute(
                            itemId = item.id,
                            itemType = item.apiType,
                            addonBaseUrl = item.sourceAddonBaseUrl,
                            heroBackdropUrl = item.backdropUrl,
                            playOnLoad = true
                        ))
                    },
                    onPlayRecommendation = { target -> playRecommendation(target, true) },
                    onCatalogMix = ::openCatalogMix,
                    onNavigateToMix = { id, manage -> navController.navigate("tv-mix/$id?manage=$manage") },
                    onNavigateToDetail = { itemId, itemType, addonBaseUrl ->
                        val heroBackdrop = HeroBackdropState.consumeAndClear()
                        navController.navigate(
                            Screen.Detail.createRoute(
                                itemId = itemId,
                                itemType = itemType,
                                addonBaseUrl = addonBaseUrl,
                                heroBackdropUrl = heroBackdrop
                            )
                        )
                    },
                    onNextUpDetails = { info ->
                        navController.navigate(Screen.Detail.createRoute(
                            info.contentId, info.contentType,
                            heroBackdropUrl = HeroBackdropState.consumeAndClear()
                        ))
                        navController.currentBackStackEntry?.savedStateHandle?.set("nextUpFocus", android.os.Bundle().apply {
                            putString("videoId", info.videoId)
                            putInt("season", info.tvdbContext?.season ?: info.displaySeason ?: info.season)
                            putInt("episode", info.tvdbContext?.episode ?: info.displayEpisode ?: info.episode)
                            info.tvdbEpisodeId?.let { putLong("tvdbId", it) }
                        })
                    },
                    onEpisodeDetails = { id, type, focus ->
                        navController.navigate(Screen.Detail.createRoute(id, type, returnFocusSeason = focus?.season,
                            returnFocusEpisode = focus?.episode, returnToHomeOnBack = mediaSection == null))
                    },
                    onContinueWatchingClick = onContinueWatchingClick@{ item ->
                        if (!playbackAvailability.canStream(item)) {
                            Toast.makeText(context, R.string.playback_unavailable_message, Toast.LENGTH_SHORT).show()
                            return@onContinueWatchingClick
                        }
                        navController.navigate(createContinueWatchingRoute(item, returnToHome = mediaSection == null))
                    },
                    onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginning@{ item ->
                        if (!playbackAvailability.canStream(item)) {
                            Toast.makeText(context, R.string.playback_unavailable_message, Toast.LENGTH_SHORT).show()
                            return@onContinueWatchingStartFromBeginning
                        }
                        navController.navigate(
                            createContinueWatchingRoute(item, startFromBeginning = true, returnToHome = mediaSection == null)
                        )
                    },
                    onContinueWatchingPlayManually = onContinueWatchingPlayManually@{ item ->
                        if (!playbackAvailability.canStream(item)) {
                            Toast.makeText(context, R.string.playback_unavailable_message, Toast.LENGTH_SHORT).show()
                            return@onContinueWatchingPlayManually
                        }
                        navController.navigate(
                            createContinueWatchingRoute(item, manualSelection = true, returnToHome = mediaSection == null)
                        )
                    },
                    onNavigateToCatalogSeeAll = { catalogId, addonId, type ->
                        navController.navigate(Screen.CatalogSeeAll.createRoute(catalogId, addonId, type))
                    },
                    onNavigateToFolderDetail = { collectionId, folderId ->
                        navController.navigate(Screen.FolderDetail.createRoute(collectionId, folderId, mediaSection?.routeValue))
                    }
                )
            }
        }
        }

        rootComposable(Screen.Apps.route) {
            com.nuvio.tv.launcher.DedicatedAppsScreen(
                onCustomize = { navController.navigate(tvLayoutCustomizationRoute("apps")) },
                onDetails = { id, type, addon -> navController.navigate(Screen.Detail.createRoute(id, type, addon)) },
                onPlay = { playRecommendation(it, false) }
            )
        }

        composable(
            route = Screen.Detail.route,
            arguments = listOf(
                navArgument("itemId") { type = NavType.StringType },
                navArgument("itemType") { type = NavType.StringType },
                navArgument("addonBaseUrl") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("returnFocusSeason") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("returnFocusEpisode") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("returnFocusAllowSeasonAdvance") {
                    type = NavType.BoolType
                    defaultValue = true
                },
                navArgument("returnToHomeOnBack") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("heroBackdropUrl") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("playOnLoad") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("manualSelection") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                }
            )
        ) { backStackEntry ->
            val detailArgs = backStackEntry.arguments
            if (ServerCatalog.isCollection(detailArgs?.getString("itemId"), detailArgs?.getString("itemType"))) {
                ServerCatalogDestination(navController, backStackEntry, ::openCatalogMix)
                return@composable
            }
            val savedState = backStackEntry.savedStateHandle
            val previewTitle = savedState.get<String>("calendarPreviewTitle")
            val loadingPreview: (@Composable () -> Unit)? = previewTitle?.let { title ->
                { CalendarDetailPreview(title, savedState.get<String>("calendarPreviewArtwork")) }
            }
            if (loadingPreview != null) {
                var previewDrawn by rememberSaveable { mutableStateOf(false) }
                if (!previewDrawn) {
                    loadingPreview()
                    // Paint the selected show before constructing the detail screen and its ViewModel.
                    LaunchedEffect(backStackEntry) { withFrameNanos { }; previewDrawn = true }
                    return@composable
                }
            }
            val launchRoute = LocalLaunchRoute.current
            val returnToHomeOnBack = detailArgs
                ?.getString("returnToHomeOnBack")
                ?.toBooleanStrictOrNull() == true
            val returnFocusSeason by savedState.getStateFlow(
                "returnFocusSeason", detailArgs?.getString("returnFocusSeason")?.toIntOrNull()
            ).collectAsState()
            val returnFocusEpisode by savedState.getStateFlow(
                "returnFocusEpisode", detailArgs?.getString("returnFocusEpisode")?.toIntOrNull()
            ).collectAsState()
            val returnFocusAllowSeasonAdvance by savedState.getStateFlow(
                "returnFocusAllowSeasonAdvance",
                detailArgs?.getBoolean("returnFocusAllowSeasonAdvance", true) ?: true
            ).collectAsState()
            val heroRestoreToken by savedState.getStateFlow(
                "heroRestoreToken", 0
            ).collectAsState()
            val heroBackdropUrl = detailArgs?.getString("heroBackdropUrl")?.takeIf { it.isNotBlank() }
            val playOnLoad = detailArgs?.getString("playOnLoad")?.toBooleanStrictOrNull() == true
            val manualSelection = detailArgs?.getString("manualSelection")?.toBooleanStrictOrNull() == true
            DetailChildHost(parentNavController = navController) { childNav ->
            val nextUpFocus by savedState.getStateFlow<android.os.Bundle?>("nextUpFocus", null).collectAsState()
            val guideBundle by savedState.getStateFlow<android.os.Bundle?>("guideAiring", null).collectAsState()
            MetaDetailsScreen(
                nextUpFocus = remember(nextUpFocus) { nextUpFocus?.let { entry ->
                    com.nuvio.tv.ui.screens.detail.NextUpEpisodeFocus(
                        entry.getString("videoId"), entry.getInt("season"), entry.getInt("episode"),
                        entry.getLong("tvdbId").takeIf { it > 0 }
                    )
                } },
                guideListing = remember(guideBundle) { guideBundle?.let { com.nuvio.tv.livetv.ui.GuideLookup.from(it) } },
                returnFocusSeason = returnFocusSeason,
                returnFocusEpisode = returnFocusEpisode,
                returnFocusAllowSeasonAdvance = returnFocusAllowSeasonAdvance,
                heroRestoreToken = heroRestoreToken,
                heroBackdropUrl = heroBackdropUrl,
                loadingPreview = loadingPreview,
                playOnLoad = playOnLoad,
                playOnLoadManually = manualSelection,
                onReturnFocusConsumed = {
                    savedState.set<android.os.Bundle?>("nextUpFocus", null)
                    savedState["returnFocusSeason"] = null
                    savedState["returnFocusEpisode"] = null
                    savedState["returnFocusAllowSeasonAdvance"] = true
                },
                onBackPress = {
                    if (returnToHomeOnBack) {
                        val popped = navController.popBackStack(launchRoute, inclusive = false)
                        if (!popped) {
                            navController.navigate(launchRoute) {
                                launchSingleTop = true
                            }
                        }
                    } else {
                        navController.popBackStack()
                    }
                },
                onNavigateToCastDetail = { personId, personName, preferCrew ->
                    childNav.navigate(Screen.CastDetail.createRoute(personId, personName, preferCrew))
                },
                onNavigateToTmdbEntityBrowse = { entityKind, entityId, entityName, sourceType ->
                    childNav.navigate(
                        Screen.TmdbEntityBrowse.createRoute(
                            entityKind = entityKind,
                            entityId = entityId,
                            entityName = entityName,
                            sourceType = sourceType
                        )
                    )
                },
                onNavigateToDetail = { itemId, itemType, addonBaseUrl ->
                    childNav.navigateNestedDetail(itemId, itemType, addonBaseUrl)
                },
                onPlayClick = { videoId, contentType, contentId, title, poster, backdrop, logo, season, episode, episodeName, genres, year, runtime, contentLanguage ->
                    val pickProfile = savedState.remove<Int>("flickPickProfileId")
                    navController.navigate(
                        Screen.Stream.createRoute(
                            videoId = videoId,
                            contentType = contentType,
                            title = title,
                            poster = poster,
                            backdrop = backdrop,
                            logo = logo,
                            season = season,
                            episode = episode,
                            episodeName = episodeName,
                            genres = genres,
                            year = year,
                            contentId = contentId,
                            contentName = title,
                            runtime = runtime,
                            returnToDetailOnBack = contentType.equals("series", ignoreCase = true),
                            profileId = pickProfile,
                            userOpenedPicker = pickProfile == null,
                            autoSelectStream = pickProfile != null,
                            contentLanguage = contentLanguage
                        )
                    )
                },
                onPlayManuallyClick = { videoId, contentType, contentId, title, poster, backdrop, logo, season, episode, episodeName, genres, year, runtime, contentLanguage ->
                    navController.navigate(
                        Screen.Stream.createRoute(
                            videoId = videoId,
                            contentType = contentType,
                            title = title,
                            poster = poster,
                            backdrop = backdrop,
                            logo = logo,
                            season = season,
                            episode = episode,
                            episodeName = episodeName,
                            genres = genres,
                            year = year,
                            contentId = contentId,
                            contentName = title,
                            runtime = runtime,
                            manualSelection = true,
                            userOpenedPicker = true,
                            returnToDetailOnBack = contentType.equals("series", ignoreCase = true),
                            contentLanguage = contentLanguage
                        )
                    )
                },
                onPlayStartFromBeginningClick = { videoId, contentType, contentId, title, poster, backdrop, logo, season, episode, episodeName, genres, year, runtime, contentLanguage ->
                    navController.navigate(
                        Screen.Stream.createRoute(
                            videoId = videoId,
                            contentType = contentType,
                            title = title,
                            poster = poster,
                            backdrop = backdrop,
                            logo = logo,
                            season = season,
                            episode = episode,
                            episodeName = episodeName,
                            genres = genres,
                            year = year,
                            contentId = contentId,
                            contentName = title,
                            runtime = runtime,
                            startFromBeginning = true,
                            userOpenedPicker = true,
                            returnToDetailOnBack = contentType.equals("series", ignoreCase = true),
                            contentLanguage = contentLanguage
                        )
                    )
                }
            )
            }
        }

        composable(
            route = Screen.Stream.route,
            arguments = listOf(
                navArgument("videoId") { type = NavType.StringType },
                navArgument("contentType") { type = NavType.StringType },
                navArgument("title") {
                    type = NavType.StringType
                    nullable = true
                },
                navArgument("poster") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("backdrop") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("logo") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("season") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("episode") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("episodeName") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("genres") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("year") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("contentId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("contentName") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("runtime") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("manualSelection") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("returnToDetailOnBack") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("returnToHomeOnBack") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("startFromBeginning") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("userOpenedPicker") { type = NavType.BoolType; defaultValue = false },
                navArgument("autoSelectStream") {
                    type = NavType.BoolType
                    defaultValue = false
                },
                navArgument("contentLanguage") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("profileId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("tvdbContext") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            val streamArgs = backStackEntry.arguments
            val ticket = streamArgs?.getString("queueTicket")
            if (!com.nuvio.tv.ui.components.queueRouteActive(ticket, navController, queueVm)) return@composable
            val ticketSuffix = ticket?.let { "&queueTicket=" + it }.orEmpty()
            val streamSavedState = backStackEntry.savedStateHandle
            val restoreSourceSelection by streamSavedState.getStateFlow(
                SOURCE_SELECTION_RESTORE_STATE_KEY, false
            ).collectAsState()
            val returnToDetailOnBack = streamArgs
                ?.getString("returnToDetailOnBack")
                ?.toBooleanStrictOrNull() == true
            val returnToHomeOnBack = streamArgs
                ?.getString("returnToHomeOnBack")
                ?.toBooleanStrictOrNull() == true
            val startFromBeginning = streamArgs
                ?.getString("startFromBeginning")
                ?.toBooleanStrictOrNull() == true
            StreamScreen(
                onLinkedDetails = if (streamArgs?.getBoolean("userOpenedPicker") == true && mixPlaying == null) { target ->
                    if (navController.currentBackStackEntry == backStackEntry) {
                        navController.navigate(Screen.Detail.createRoute(target.id, target.type)) {
                            popUpTo(backStackEntry.destination.id) { inclusive = true }
                        }
                    }
                } else null,
                startFromBeginning = startFromBeginning,
                onExternalPlayerLaunched = if (mixPlaying != null) ({ returnToMix() }) else null,
                restoreSourceSelection = restoreSourceSelection,
                onSourceSelectionRestoreHandled = {
                    streamSavedState[SOURCE_SELECTION_RESTORE_STATE_KEY] = false
                },
                onBackPress = mixStreamBack@{
                    ticket?.let { token -> queueVm.repository.owner()?.let { owner -> queueVm.repository.submit(owner) { it.cancel(token) } } }
                    if (mixViewModel.session.playing.value != null) {
                        mixViewModel.session.end()
                        returnToMix()
                        return@mixStreamBack
                    }
                    val streamContentType = streamArgs?.getString("contentType").orEmpty()
                    val streamContentId = streamArgs?.getString("contentId").orEmpty()
                    val season = streamArgs?.getString("season")?.toIntOrNull()
                    val episode = streamArgs?.getString("episode")?.toIntOrNull()
                    if (streamContentType.equals("series", ignoreCase = true) && streamContentId.isNotBlank()) {
                        val detailEntry = runCatching { navController.getBackStackEntry(Screen.Detail.route) }.getOrNull()
                        if (detailEntry != null) {
                            detailEntry.savedStateHandle["returnFocusSeason"] = season
                            detailEntry.savedStateHandle["returnFocusEpisode"] = episode
                            detailEntry.savedStateHandle["returnFocusAllowSeasonAdvance"] = false
                            navController.popBackStack(Screen.Detail.route, inclusive = false)
                        } else {
                            navController.navigate(
                                Screen.Detail.createRoute(
                                    itemId = streamContentId,
                                    itemType = streamContentType,
                                    addonBaseUrl = null,
                                    returnFocusSeason = season,
                                    returnFocusEpisode = episode,
                                    returnFocusAllowSeasonAdvance = false,
                                    returnToHomeOnBack = returnToHomeOnBack,
                                    heroBackdropUrl = streamArgs?.getString("backdrop")
                                )
                            ) {
                                popUpTo(Screen.Stream.route) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    } else {
                        navController.popBackStack()
                    }
                },
                onStreamSelected = { playbackInfo ->
                    val streamUrl = playbackInfo.url
                        ?: if (playbackInfo.isTorrent) "torrent://${playbackInfo.infoHash}" else null
                    streamUrl?.let { url ->
                        navController.navigate(
                            Screen.Player.createRoute(
                                streamUrl = url,
                                title = playbackInfo.title,
                                streamName = playbackInfo.streamName,
                                year = playbackInfo.year,
                                headers = playbackInfo.headers,
                                contentId = playbackInfo.contentId,
                                contentType = playbackInfo.contentType,
                                contentName = playbackInfo.contentName,
                                poster = playbackInfo.poster,
                                backdrop = playbackInfo.backdrop,
                                logo = playbackInfo.logo,
                                videoId = playbackInfo.videoId,
                                season = playbackInfo.season,
                                episode = playbackInfo.episode,
                                episodeTitle = playbackInfo.episodeTitle,
                                bingeGroup = playbackInfo.bingeGroup,
                                autoPlayNav = false,
                                returnToDetailOnBack = returnToDetailOnBack,
                                returnToHomeOnBack = returnToHomeOnBack,
                                filename = playbackInfo.filename,
                                videoHash = playbackInfo.videoHash,
                                videoSize = playbackInfo.videoSize,
                                startFromBeginning = startFromBeginning,
                                addonName = playbackInfo.addonName,
                                addonLogo = playbackInfo.addonLogo,
                                streamDescription = playbackInfo.streamDescription,
                                infoHash = playbackInfo.infoHash,
                                fileIdx = playbackInfo.fileIdx,
                                sources = playbackInfo.sources,
                                contentLanguage = playbackInfo.contentLanguage,
                                profileId = playbackInfo.profileId,
                                audioDelayMs = playbackInfo.audioDelayMs,
                                audioDelayLanguage = playbackInfo.audioDelayLanguage,
                                tvdbContext = playbackInfo.tvdbContextJson,
                                clearKeys = playbackInfo.clearKeys,
                                streamType = playbackInfo.streamType
                            ) + ticketSuffix
                        )
                    }
                },
                onAutoPlayResolved = { playbackInfo ->
                    val autoPlayUrl = playbackInfo.url
                        ?: if (playbackInfo.isTorrent) "torrent://${playbackInfo.infoHash}" else null
                    autoPlayUrl?.let { url ->
                        navController.navigate(
                            Screen.Player.createRoute(
                                streamUrl = url,
                                title = playbackInfo.title,
                                streamName = playbackInfo.streamName,
                                year = playbackInfo.year,
                                headers = playbackInfo.headers,
                                contentId = playbackInfo.contentId,
                                contentType = playbackInfo.contentType,
                                contentName = playbackInfo.contentName,
                                poster = playbackInfo.poster,
                                backdrop = playbackInfo.backdrop,
                                logo = playbackInfo.logo,
                                videoId = playbackInfo.videoId,
                                season = playbackInfo.season,
                                episode = playbackInfo.episode,
                                episodeTitle = playbackInfo.episodeTitle,
                                bingeGroup = playbackInfo.bingeGroup,
                                autoPlayNav = true,
                                returnToDetailOnBack = returnToDetailOnBack,
                                returnToHomeOnBack = returnToHomeOnBack,
                                filename = playbackInfo.filename,
                                videoHash = playbackInfo.videoHash,
                                videoSize = playbackInfo.videoSize,
                                startFromBeginning = startFromBeginning,
                                addonName = playbackInfo.addonName,
                                addonLogo = playbackInfo.addonLogo,
                                streamDescription = playbackInfo.streamDescription,
                                infoHash = playbackInfo.infoHash,
                                fileIdx = playbackInfo.fileIdx,
                                sources = playbackInfo.sources,
                                contentLanguage = playbackInfo.contentLanguage,
                                profileId = playbackInfo.profileId,
                                audioDelayMs = playbackInfo.audioDelayMs,
                                audioDelayLanguage = playbackInfo.audioDelayLanguage,
                                tvdbContext = playbackInfo.tvdbContextJson,
                                clearKeys = playbackInfo.clearKeys,
                                fromLinkCache = playbackInfo.fromLinkCache,
                                streamType = playbackInfo.streamType
                            ) + ticketSuffix
                        ) {
                            popUpTo(Screen.Stream.route) { inclusive = true }
                        }
                    }
                }
            )
        }

        composable(
            route = Screen.Player.route,
            arguments = listOf(
                navArgument("streamUrl") { type = NavType.StringType },
                navArgument("title") {
                    type = NavType.StringType
                    nullable = true
                },
                navArgument("streamName") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("year") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("headers") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("contentId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("contentType") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("contentName") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("poster") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("backdrop") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("logo") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("videoId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("season") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("episode") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("episodeTitle") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("bingeGroup") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("autoPlayNav") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("fromLinkCache") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("streamType") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("returnToDetailOnBack") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("returnToHomeOnBack") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("filename") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("videoHash") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("videoSize") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("startFromBeginning") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = "false"
                },
                navArgument("addonName") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("addonLogo") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("streamDescription") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("contentLanguage") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("cloudSessionToken") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("launchStartedAtMs") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("profileId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("audioDelayMs") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("audioDelayLanguage") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("tvdbContext") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("clearKeys") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            if (!com.nuvio.tv.ui.components.queueRouteActive(backStackEntry.arguments?.getString("queueTicket"), navController, queueVm)) return@composable
            fun popBackToStream(): Boolean {
                val autoPlayNavigation = backStackEntry.arguments
                    ?.getString("autoPlayNav")
                    ?.toBooleanStrictOrNull() == true
                val restoreEntry = navController.previousBackStackEntry?.takeIf { previousEntry ->
                    shouldArmSourceSelectionRestore(
                        autoPlayNavigation = autoPlayNavigation,
                        previousRoute = previousEntry.destination.route
                    )
                }
                val returnedToStream = navController.popBackStack(Screen.Stream.route, inclusive = false)
                if (returnedToStream && restoreEntry != null) {
                    restoreEntry.savedStateHandle[SOURCE_SELECTION_RESTORE_STATE_KEY] = true
                }
                return returnedToStream
            }

            fun navigateFromPostPlay(
                recommendation: PostPlayRecommendation,
                playOnLoad: Boolean,
                manualSelection: Boolean = false
            ) {
                val returnToHomeOnBack = backStackEntry.arguments
                    ?.getString("returnToHomeOnBack")
                    ?.toBooleanStrictOrNull() == true
                val playbackRootRoute = postPlayRecommendationPopUpRoute(
                    navController.previousBackStackEntry?.destination?.route
                )
                navController.navigate(
                    Screen.Detail.createRoute(
                        itemId = recommendation.id,
                        itemType = recommendation.contentType,
                        addonBaseUrl = recommendation.sourceAddonBaseUrl,
                        returnToHomeOnBack = returnToHomeOnBack,
                        heroBackdropUrl = recommendation.backdrop,
                        playOnLoad = playOnLoad,
                        manualSelection = manualSelection
                    )
                ) {
                    popUpTo(playbackRootRoute) { inclusive = true }
                }
            }

            PlayerScreen(
                onWatchedRatingRequested = { ratingRequest = it },
                onBackPress = mixPlayerBack@{ currentVideoId, currentSeason, currentEpisode, autoPlayEnabled, playbackCompleted ->
                    if (mixViewModel.session.playing.value != null) {
                        mixViewModel.session.end()
                        returnToMix()
                        return@mixPlayerBack
                    }
                    val args = backStackEntry.arguments
                    val initialSeason = args?.getString("season")?.toIntOrNull()
                    val initialEpisode = args?.getString("episode")?.toIntOrNull()
                    val episodeChangedInPlace = playerEpisodeChangedInPlace(
                        initialSeason = initialSeason,
                        initialEpisode = initialEpisode,
                        currentSeason = currentSeason,
                        currentEpisode = currentEpisode
                    )
                    val returnToDetailOnBack = args?.getString("returnToDetailOnBack")
                        ?.toBooleanStrictOrNull() == true
                    val returnToHomeOnBack = args?.getString("returnToHomeOnBack")
                        ?.toBooleanStrictOrNull() == true
                    val contentType = args?.getString("contentType").orEmpty()
                    val contentId = args?.getString("contentId").orEmpty()
                    val focusSeason = currentSeason ?: initialSeason
                    val focusEpisode = currentEpisode ?: initialEpisode
                    fun returnToDetail() {
                        val detailEntry = navController.currentBackStack.value
                            .lastOrNull {
                                val itemId = it.arguments?.getString("itemId").orEmpty()
                                val itemType = it.arguments?.getString("itemType").orEmpty()
                                it.destination.route?.startsWith("detail/") == true &&
                                    itemId == contentId &&
                                    (itemType.isBlank() || contentType.isBlank() || itemType.equals(contentType, ignoreCase = true))
                            }
                        if (detailEntry != null) {
                            detailEntry.savedStateHandle["returnFocusSeason"] = focusSeason
                            detailEntry.savedStateHandle["returnFocusEpisode"] = focusEpisode
                            detailEntry.savedStateHandle["returnFocusAllowSeasonAdvance"] = playbackCompleted
                            navController.popBackStack(Screen.Detail.route, inclusive = false)
                        } else {
                            navController.navigate(
                                Screen.Detail.createRoute(
                                    itemId = contentId,
                                    itemType = contentType,
                                    addonBaseUrl = null,
                                    returnFocusSeason = focusSeason,
                                    returnFocusEpisode = focusEpisode,
                                    returnFocusAllowSeasonAdvance = playbackCompleted,
                                    returnToHomeOnBack = returnToHomeOnBack,
                                    heroBackdropUrl = args?.getString("backdrop")
                                )
                            ) {
                                popUpTo(Screen.Player.route) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    }

                    when {
                        playbackCompleted && contentId.isNotBlank() -> {
                            returnToDetail()
                        }
                        episodeChangedInPlace && autoPlayEnabled -> {
                            // autoplay moved to next episode — skip Stream, go to detail
                            if (returnToDetailOnBack && contentType.equals("series", ignoreCase = true) && contentId.isNotBlank()) {
                                returnToDetail()
                            } else if (
                                navController.previousBackStackEntry?.destination?.route
                                    ?.startsWith("stream/") == true
                            ) {
                                // Binge group reuse keeps the first episode's manual Stream screen
                                // below the player; drop it like the autoplay path does
                                navController.popBackStack(Screen.Stream.route, inclusive = true)
                                navController.currentBackStackEntry
                                    ?.takeIf { it.destination.route?.startsWith("detail/") == true }
                                    ?.savedStateHandle
                                    ?.let { state ->
                                        state["returnFocusSeason"] = focusSeason
                                        state["returnFocusEpisode"] = focusEpisode
                                        state["returnFocusAllowSeasonAdvance"] = playbackCompleted
                                    }
                            } else {
                                navController.popBackStack()
                            }
                        }
                        playerBackOpensCurrentEpisodeStreams(episodeChangedInPlace, autoPlayEnabled) -> {
                            // manual stream switch to next episode — go to Stream of current episode
                            val videoId = currentVideoId ?: args?.getString("videoId").orEmpty()
                            if (videoId.isNotBlank() && contentType.isNotBlank()) {
                                navController.navigate(
                                    Screen.Stream.createRoute(
                                        videoId = videoId,
                                        contentType = contentType,
                                        title = args?.getString("title").orEmpty(),
                                        poster = args?.getString("poster"),
                                        backdrop = args?.getString("backdrop"),
                                        logo = args?.getString("logo"),
                                        season = focusSeason,
                                        episode = focusEpisode,
                                        year = args?.getString("year"),
                                        contentId = contentId.takeIf { it.isNotBlank() },
                                        contentName = args?.getString("contentName"),
                                        manualSelection = true,
                                        returnToDetailOnBack = returnToDetailOnBack,
                                        returnToHomeOnBack = returnToHomeOnBack,
                                        profileId = args?.getString("profileId")?.toIntOrNull(),
                                tvdbContext = args?.getString("tvdbContext")
                                    )
                                ) {
                                    popUpTo(Screen.Stream.route) { inclusive = true }
                                    launchSingleTop = true
                                }
                            } else {
                                navController.popBackStack()
                            }
                        }
                        else -> {
                            val returnedToStream = popBackToStream()
                            if (!returnedToStream) {
                                if (returnToDetailOnBack && contentType.equals("series", ignoreCase = true) && contentId.isNotBlank()) {
                                    returnToDetail()
                                } else {
                                    navController.popBackStack()
                                }
                            }
                        }
                    }
                },
                onMixPlaybackEnded = if (backStackEntry.arguments?.getString("queueTicket") == null && mixPlaying?.let { playing -> mixViewModel.session.matches(
                    playing.profileId, backStackEntry.arguments?.getString("contentId"), backStackEntry.arguments?.getString("videoId")) } == true) ({ autoplay, bingeGroup ->
                    mixViewModel.completed(autoplay, bingeGroup)
                    returnToMix()
                }) else null,
                onPlaybackEnded = { nextVideoId, nextSeason, nextEpisode, exitReason ->
                    val args = backStackEntry.arguments
                    val contentType = args?.getString("contentType").orEmpty()
                    val contentId = args?.getString("contentId").orEmpty()
                    val returnToDetailOnBack = args?.getString("returnToDetailOnBack")
                        ?.toBooleanStrictOrNull() == true
                    val returnToHomeOnBack = args?.getString("returnToHomeOnBack")
                        ?.toBooleanStrictOrNull() == true
                    if (nextVideoId != null && nextSeason != null && nextEpisode != null) {
                        val route = Screen.Stream.createRoute(
                            videoId = nextVideoId,
                            contentType = contentType,
                            title = args?.getString("title").orEmpty(),
                            poster = args?.getString("poster"),
                            backdrop = args?.getString("backdrop"),
                            logo = args?.getString("logo"),
                            season = nextSeason,
                            episode = nextEpisode,
                            episodeName = null,
                            genres = null,
                            year = args?.getString("year"),
                            contentId = contentId.takeIf { it.isNotBlank() },
                            contentName = args?.getString("contentName"),
                            runtime = null,
                            returnToDetailOnBack = returnToDetailOnBack,
                            returnToHomeOnBack = returnToHomeOnBack,
                            profileId = args?.getString("profileId")?.toIntOrNull(),
                                tvdbContext = args?.getString("tvdbContext")
                        )
                        navController.navigate(route) {
                            popUpTo(Screen.Player.route) { inclusive = true }
                        }
                    } else {
                        if (exitReason != null) {
                            val detailEntry = runCatching { navController.getBackStackEntry(Screen.Detail.route) }.getOrNull()
                            if (detailEntry != null) {
                                detailEntry.savedStateHandle["returnFocusSeason"] = null
                                detailEntry.savedStateHandle["returnFocusEpisode"] = null
                                detailEntry.savedStateHandle["returnFocusAllowSeasonAdvance"] = true
                                val token = (detailEntry.savedStateHandle.get<Int>("heroRestoreToken") ?: 0) + 1
                                detailEntry.savedStateHandle["heroRestoreToken"] = token
                                navController.popBackStack(Screen.Detail.route, inclusive = false)
                            } else {
                                val contentId = args?.getString("contentId").orEmpty()
                                val contentType = args?.getString("contentType").orEmpty()
                                val returnToHomeOnBack = args?.getString("returnToHomeOnBack")
                                    ?.toBooleanStrictOrNull() == true
                                if (contentId.isNotBlank()) {
                                    navController.navigate(
                                        Screen.Detail.createRoute(
                                            itemId = contentId,
                                            itemType = contentType,
                                            addonBaseUrl = null,
                                            returnToHomeOnBack = returnToHomeOnBack,
                                            heroBackdropUrl = args?.getString("backdrop")
                                        )
                                    ) {
                                        popUpTo(Screen.Player.route) { inclusive = true }
                                        launchSingleTop = true
                                    }
                                } else {
                                    val poppedToStream = navController.popBackStack(Screen.Stream.route, inclusive = true)
                                    if (!poppedToStream) {
                                        navController.popBackStack()
                                    }
                                }
                            }
                        } else {
                            val contentId = args?.getString("contentId").orEmpty()
                            val contentType = args?.getString("contentType").orEmpty()
                            val returnToHomeOnBack = args?.getString("returnToHomeOnBack")
                                ?.toBooleanStrictOrNull() == true
                            val focusSeason = args?.getString("season")?.toIntOrNull()
                            val focusEpisode = args?.getString("episode")?.toIntOrNull()
                            if (contentId.isNotBlank()) {
                                val detailEntry = navController.currentBackStack.value
                                    .lastOrNull {
                                        val itemId = it.arguments?.getString("itemId").orEmpty()
                                        val itemType = it.arguments?.getString("itemType").orEmpty()
                                        it.destination.route?.startsWith("detail/") == true &&
                                            itemId == contentId &&
                                            (itemType.isBlank() || contentType.isBlank() || itemType.equals(contentType, ignoreCase = true))
                                    }
                                if (detailEntry != null) {
                                    detailEntry.savedStateHandle["returnFocusSeason"] = focusSeason
                                    detailEntry.savedStateHandle["returnFocusEpisode"] = focusEpisode
                                    detailEntry.savedStateHandle["returnFocusAllowSeasonAdvance"] = true
                                    navController.popBackStack(Screen.Detail.route, inclusive = false)
                                } else {
                                    navController.navigate(
                                        Screen.Detail.createRoute(
                                            itemId = contentId,
                                            itemType = contentType,
                                            addonBaseUrl = null,
                                            returnFocusSeason = focusSeason,
                                            returnFocusEpisode = focusEpisode,
                                            returnToHomeOnBack = returnToHomeOnBack,
                                            heroBackdropUrl = args?.getString("backdrop")
                                        )
                                    ) {
                                        popUpTo(Screen.Player.route) { inclusive = true }
                                        launchSingleTop = true
                                    }
                                }
                            } else {
                                val poppedToStream = navController.popBackStack(Screen.Stream.route, inclusive = true)
                                if (!poppedToStream) {
                                    navController.popBackStack()
                                }
                            }
                        }
                    }
                },
                onPlayRecommendation = { recommendation, manualSelection ->
                    navigateFromPostPlay(
                        recommendation = recommendation,
                        playOnLoad = true,
                        manualSelection = manualSelection
                    )
                },
                onOpenRecommendationDetails = { recommendation ->
                    navigateFromPostPlay(
                        recommendation = recommendation,
                        playOnLoad = false
                    )
                },
                onOpenPartyMedia = ::openPartyMedia,
                onPlaybackErrorBack = { currentVideoId, currentSeason, currentEpisode, currentTvdbContext ->
                    val args = backStackEntry.arguments
                    // After the player moved on to another episode, the Stream screen below it
                    // still lists the episode playback started with. Going back there plays that
                    // episode again: a Stream screen created anew, as after the app was killed in
                    // the background, starts its episode's reused link by itself.
                    val openCurrentEpisode = playerErrorBackOpensCurrentEpisodeStreams(
                        currentVideoId = currentVideoId,
                        episodeChangedInPlace = playerEpisodeChangedInPlace(
                            initialSeason = args?.getString("season")?.toIntOrNull(),
                            initialEpisode = args?.getString("episode")?.toIntOrNull(),
                            currentSeason = currentSeason,
                            currentEpisode = currentEpisode
                        )
                    )
                    val returnedToStream = !openCurrentEpisode && popBackToStream()
                    if (!returnedToStream) {
                        val videoId = currentVideoId?.takeIf { openCurrentEpisode }
                            ?: args?.getString("videoId").orEmpty()
                        val contentType = args?.getString("contentType").orEmpty()
                        val title = args?.getString("title").orEmpty()

                        if (videoId.isBlank() || contentType.isBlank() || title.isBlank()) {
                            navController.popBackStack()
                        } else {
                            val route = Screen.Stream.createRoute(
                                videoId = videoId,
                                contentType = contentType,
                                title = title,
                                poster = args?.getString("poster"),
                                backdrop = args?.getString("backdrop"),
                                logo = args?.getString("logo"),
                                season = if (openCurrentEpisode) currentSeason else args?.getString("season")?.toIntOrNull(),
                                episode = if (openCurrentEpisode) currentEpisode else args?.getString("episode")?.toIntOrNull(),
                                episodeName = args?.getString("episodeTitle")?.takeUnless { openCurrentEpisode },
                                genres = null,
                                year = args?.getString("year"),
                                contentId = args?.getString("contentId"),
                                contentName = args?.getString("contentName"),
                                runtime = null,
                                manualSelection = true,
                                returnToDetailOnBack = args?.getString("returnToDetailOnBack")
                                    ?.toBooleanStrictOrNull() == true,
                                returnToHomeOnBack = args?.getString("returnToHomeOnBack")
                                    ?.toBooleanStrictOrNull() == true,
                                contentLanguage = args?.getString("contentLanguage"),
                                profileId = args?.getString("profileId")?.toIntOrNull(),
                                tvdbContext = if (openCurrentEpisode) currentTvdbContext else args?.getString("tvdbContext")
                            )
                            // The earlier episode's Stream screen goes too, so Back from this list
                            // does not reach it.
                            val earlierEpisodeStreams = openCurrentEpisode &&
                                try {
                                    navController.getBackStackEntry(Screen.Stream.route)
                                    true
                                } catch (_: IllegalArgumentException) {
                                    false
                                }

                            navController.navigate(route) {
                                popUpTo(if (earlierEpisodeStreams) Screen.Stream.route else Screen.Player.route) {
                                    inclusive = true
                                }
                                launchSingleTop = true
                            }
                        }
                    }
                }
            )
        }

        rootComposable(Screen.Search.route) { backStackEntry ->
            val searchViewModel: com.nuvio.tv.ui.screens.search.SearchViewModel =
                androidx.hilt.navigation.compose.hiltViewModel(backStackEntry)
            val handle = backStackEntry.savedStateHandle
            val recommendation by handle.getStateFlow<String?>("recommendationQuery", null).collectAsState()
            LaunchedEffect(recommendation) {
                val title = recommendation ?: return@LaunchedEffect
                if (handle.get<Boolean>("recommendationSubmitted") == true) return@LaunchedEffect
                handle["recommendationSubmitted"] = true
                searchViewModel.onEvent(com.nuvio.tv.ui.screens.search.SearchEvent.QueryChanged(title))
                searchViewModel.onEvent(com.nuvio.tv.ui.screens.search.SearchEvent.SubmitSearch)
            }
            val bundle by handle.getStateFlow<android.os.Bundle?>("guideLookup", null).collectAsState()
            val guide = remember(bundle) { bundle?.let { com.nuvio.tv.livetv.ui.GuideLookup.from(it) } }
            fun openDetails(id: String, type: String, addon: String?, exact: Boolean) {
                if (guide != null) handle["guideEdited"] = true
                val match = searchViewModel.uiState.value.catalogRows.asSequence().flatMap { it.items.asSequence() }
                    .firstOrNull { it.id == id && it.apiType == type }
                val pickMovie = recommendation != null && type == "movie" &&
                    searchViewModel.uiState.value.query == recommendation && match != null
                val route = Screen.Detail.createRoute(itemId = id, itemType = type, addonBaseUrl = addon,
                    playOnLoad = pickMovie, manualSelection = pickMovie,
                    heroBackdropUrl = HeroBackdropState.consumeAndClear())
                navController.navigate(route) { if (exact) popUpTo(backStackEntry.destination.id) { inclusive = true } }
                if (guide != null && match != null && guide.matchesTitle(match)) {
                    navController.currentBackStackEntry?.savedStateHandle?.set("guideAiring", guide.toBundle())
                }
            }
            LaunchedEffect(guide) {
                val listing = guide ?: return@LaunchedEffect
                if (handle.get<Boolean>("guideEdited") == true) return@LaunchedEffect
                if (searchViewModel.uiState.value.submittedQuery != listing.query) {
                    searchViewModel.onEvent(com.nuvio.tv.ui.screens.search.SearchEvent.QueryChanged(listing.query))
                    searchViewModel.onEvent(com.nuvio.tv.ui.screens.search.SearchEvent.SubmitSearch)
                }
                searchViewModel.uiState.collect { state ->
                    if (state.query != listing.query) handle["guideEdited"] = true
                    if (handle.get<Boolean>("guideEdited") != true && !state.isSearching && state.completedQuery == listing.query && state.submittedQuery == listing.query) {
                        listing.exactMatch(state.catalogRows)?.let { (item, addon) ->
                            openDetails(item.id, item.apiType, addon, true)
                        }
                    }
                }
            }
            SearchScreen(
                viewModel = searchViewModel,
                recommendationQuery = recommendation,
                onBackToApps = remember(backStackEntry, recommendation) {
                    navController.appsSearchBackAction(backStackEntry, recommendation)
                },
                onPlayNzbIndex = { url, title ->
                    navController.navigate(Screen.Player.createRoute(
                        streamUrl = url, title = title, contentName = title,
                        addonName = com.nuvio.tv.core.usenet.NzbIndex.NAME
                    ))
                },
                onNavigateToDetail = { id, type, addon -> openDetails(id, type, addon, false) },
                onNavigateToSeeAll = { catalogId, addonId, type ->
                    navController.navigate(
                        Screen.CatalogSeeAll.createRoute(catalogId, addonId, type, fromSearch = true)
                    )
                },
                onOpenDiscover = { navController.navigate(Screen.Discover.route) },
                onOpenFlickPick = { navController.navigate(Screen.FlickPick.route) { launchSingleTop = true } },
                onOpenAdvancedDiscover = { navController.navigate(Screen.AdvancedDiscover.route) },
                onOpenIptvSearch = { navController.navigate(Screen.OnDemandSearch.route) { launchSingleTop = true } }
            )
        }

        rootComposable(Screen.Discover.route) {
            DiscoverScreen(
                showBuiltInHeader = !hideBuiltInHeaders,
                onOpenAdvancedDiscover = { navController.navigate(Screen.AdvancedDiscover.route) },
                onNavigateToDetail = { itemId, itemType, addonBaseUrl ->
                    val heroBackdrop = HeroBackdropState.consumeAndClear()
                    navController.navigate(
                        Screen.Detail.createRoute(
                            itemId = itemId,
                            itemType = itemType,
                            addonBaseUrl = addonBaseUrl,
                            heroBackdropUrl = heroBackdrop
                        )
                    )
                }
            )
        }

        composable(Screen.AdvancedDiscover.route) {
            com.nuvio.tv.ui.screens.search.AdvancedDiscoverScreen(
                onSavedMix = { id -> navController.navigate("tv-mix/$id?manage=false") },
                onCatalogMix = ::openCatalogMix,
                onPlayPick = { title, profile -> playFlickPick(Screen.AdvancedDiscover, title, profile) },
                onBack = { navController.popBackStack() },
                onOpenTmdbSettings = { navController.navigate(Screen.TmdbSettings.route) },
                onNavigateToDetail = { id, type, addon ->
                    navController.navigate(Screen.Detail.createRoute(
                        itemId = id, itemType = type, addonBaseUrl = addon,
                        heroBackdropUrl = HeroBackdropState.consumeAndClear()
                    ))
                }
            )
        }

        rootComposable(Screen.FlickPick.route) {
            com.nuvio.tv.ui.screens.flickpick.FlickPickScreen(
                onTmdbSettings = { navController.navigate(Screen.TmdbSettings.route) },
                onDetails = { movie -> navController.navigate(Screen.Detail.createRoute(itemId = movie.id,
                    itemType = movie.apiType, addonBaseUrl = movie.sourceAddonBaseUrl, heroBackdropUrl = movie.backdropUrl)) },
                onPlay = { movie, profile -> playFlickPick(Screen.FlickPick, movie, profile) }
            )
        }

        rootComposable(Screen.Downloads.route) {
            com.nuvio.tv.ui.screens.downloads.DownloadsScreen(onPlay = { route -> navController.navigate(route) })
        }
        rootComposable(Screen.Library.route) {
            LibraryScreen(
                onOpenAdvancedDiscover = { navController.navigate(Screen.AdvancedDiscover.route) { launchSingleTop = true } },
                showBuiltInHeader = !hideBuiltInHeaders,
                onNavigateToDetail = { itemId, itemType, addonBaseUrl ->
                    navController.navigate(Screen.Detail.createRoute(itemId, itemType, addonBaseUrl))
                },
                onNavigateToCatalogSeeAll = { catalogId, addonId, type ->
                    navController.navigate(Screen.CatalogSeeAll.createRoute(catalogId, addonId, type))
                },
                onCloudPlaybackResolved = { info ->
                    val filename = info.filename ?: info.file.name
                    navController.navigate(
                        Screen.Player.createRoute(
                            streamUrl = info.url,
                            title = filename,
                            streamName = filename,
                            contentType = "cloud",
                            contentName = info.item.name,
                            videoId = "${info.item.stableKey}:${info.file.stableKey}",
                            season = 1,
                            episode = info.sequenceIndex + 1,
                            episodeTitle = filename,
                            filename = filename,
                            videoSize = info.videoSizeBytes,
                            addonName = info.item.providerName,
                            streamDescription = info.item.name,
                            cloudSessionToken = info.sessionToken
                        )
                    )
                }
            )
        }

        rootComposable(Screen.Settings.route) {
            SettingsScreen(
                onCustomizeTvLayout = { navController.navigate(tvLayoutCustomizationRoute(it)) },
                showBuiltInHeader = !hideBuiltInHeaders,
                onNavigateToAddons = { navController.navigate(Screen.AddonManager.route) },
                onNavigateToPlugins = { navController.navigate(Screen.Plugins.route) },
                onNavigateToCatalogOrder = { navController.navigate(Screen.CatalogOrder.route) },
                onNavigateToCollections = { navController.navigate(Screen.Collections.route) },
                onNavigateToAuthQrSignIn = { navController.navigate(Screen.AuthQrSignIn.route) },
                onNavigateToManageProfiles = { navController.navigate(Screen.ManageProfiles.route) },
                onNavigateToSupportersContributors = {
                    navController.navigate(Screen.SupportersContributors.route)
                },
                onNavigateToLicensesAttributions = {
                    navController.navigate(Screen.LicensesAttributions.route)
                },
                onNavigateToWatchParty = { navController.navigate(Screen.WatchParty.createRoute()) },
                onOpenRecordings = { navController.navigate(Screen.SettingsRecordings.route) { launchSingleTop = true } },
                onOpenIptvLibrary = { navController.navigate(Screen.OnDemand.route) { launchSingleTop = true } }
            )
        }

        composable(
            route = Screen.WatchParty.route,
            arguments = listOf(
                navArgument("code") {
                    type = NavType.StringType
                    defaultValue = ""
                }
            )
        ) { backStackEntry ->
            PartyScreen(
                initialCode = backStackEntry.arguments?.getString("code").orEmpty(),
                onBackPress = { navController.popBackStack() },
                onWatch = ::openPartyMedia
            )
        }

        composable(Screen.ManageProfiles.route) {
            ProfileSelectionScreen(
                onProfileSelected = {},
                screenMode = ProfileSelectionMode.Management,
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(Screen.Tracking.route) {
            TrackingSettingsScreen(
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(Screen.TmdbSettings.route) {
            TmdbSettingsScreen(
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(Screen.ThemeSettings.route) {
            ThemeSettingsScreen(
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(Screen.PlaybackSettings.route) {
            PlaybackSettingsScreen(
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(Screen.About.route) {
            AboutScreen(
                onBackPress = { navController.popBackStack() },
                onNavigateToSupportersContributors = {
                    navController.navigate(Screen.SupportersContributors.route)
                },
                onNavigateToLicensesAttributions = {
                    navController.navigate(Screen.LicensesAttributions.route)
                }
            )
        }

        if (AppFeaturePolicy.supportNuvioEnabled) {
            composable(Screen.SupportersContributors.route) {
                SupportersContributorsScreen(
                    onBackPress = { navController.popBackStack() }
                )
            }
        }

        composable(Screen.LicensesAttributions.route) {
            LicensesAttributionsScreen(
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(Screen.AddonManager.route) {
            AddonManagerScreen(
                showBuiltInHeader = !hideBuiltInHeaders,
                onBackPress = { navController.popBackStack() },
                onNavigateToCatalogOrder = { navController.navigate(Screen.CatalogOrder.route) },
                onNavigateToCollections = { navController.navigate(Screen.Collections.route) }
            )
        }

        composable(Screen.CatalogOrder.route) {
            CatalogOrderScreen(
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(Screen.Collections.route) {
            com.nuvio.tv.ui.screens.collection.CollectionManagementScreen(
                onNavigateToEditor = { collectionId ->
                    navController.navigate(Screen.CollectionEditor.createRoute(collectionId))
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Screen.CollectionEditor.route,
            arguments = listOf(
                navArgument("collectionId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) {
            com.nuvio.tv.ui.screens.collection.CollectionEditorScreen(
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Screen.FolderDetail.route,
            arguments = listOf(
                navArgument("collectionId") { type = NavType.StringType },
                navArgument("folderId") { type = NavType.StringType },
                navArgument("mediaSection") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) {
            com.nuvio.tv.ui.screens.collection.FolderDetailScreen(
                onCatalogMix = ::openCatalogMix,
                onNavigateToDetail = { itemId, itemType, addonBaseUrl ->
                    val heroBackdrop = HeroBackdropState.consumeAndClear()
                    navController.navigate(Screen.Detail.createRoute(itemId, itemType, addonBaseUrl, heroBackdropUrl = heroBackdrop))
                },
                onBack = { navController.popBackStack() }
            )
        }

        if (AppFeaturePolicy.pluginsEnabled) {
            composable(Screen.Plugins.route) {
                PluginScreen(
                    onBackPress = { navController.popBackStack() }
                )
            }
        }

        composable(Screen.Account.route) {
            AuthQrSignInScreen(
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(Screen.AuthSignIn.route) {
            AuthQrSignInScreen(
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(Screen.AuthQrSignIn.route) {
            AuthQrSignInScreen(
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(Screen.LayoutSettings.route) {
            LayoutSettingsScreen(
                onCustomizeTvLayout = { navController.navigate(tvLayoutCustomizationRoute(it)) },
                onBackPress = { navController.popBackStack() }
            )
        }
        composable(
            route = TV_LAYOUT_CUSTOMIZATION,
            arguments = listOf(navArgument("section") { type = NavType.StringType; defaultValue = "menu" })
        ) { entry ->
            TvLayoutCustomization(
                section = entry.arguments?.getString("section") ?: "menu",
                onOpen = { navController.navigate(tvLayoutCustomizationRoute(it)) },
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Screen.CatalogSeeAll.route,
            arguments = listOf(
                navArgument("catalogId") { type = NavType.StringType },
                navArgument("addonId") { type = NavType.StringType },
                navArgument("type") { type = NavType.StringType },
                navArgument("fromSearch") {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { backStackEntry ->
            val catalogId = backStackEntry.arguments?.getString("catalogId") ?: ""
            val addonId = backStackEntry.arguments?.getString("addonId") ?: ""
            val type = backStackEntry.arguments?.getString("type") ?: ""
            val fromSearch = backStackEntry.arguments?.getBoolean("fromSearch") ?: false
            if (ServerCatalog.isServerAddonId(addonId) && !fromSearch) {
                ServerCatalogDestination(navController, backStackEntry, ::openCatalogMix)
                return@composable
            }

            // When coming from search, get the SearchViewModel from the Search back stack entry
            // so we share the same data (existing results + pagination)
            val searchBackStackEntry = androidx.compose.runtime.remember(backStackEntry, fromSearch) {
                if (fromSearch) {
                    try { navController.getBackStackEntry(Screen.Search.route) } catch (_: Exception) { null }
                } else null
            }
            val searchViewModel: com.nuvio.tv.ui.screens.search.SearchViewModel? =
                if (searchBackStackEntry != null) {
                    androidx.hilt.navigation.compose.hiltViewModel<com.nuvio.tv.ui.screens.search.SearchViewModel>(searchBackStackEntry)
                } else null
            val homeBackStackEntry = androidx.compose.runtime.remember(backStackEntry) {
                try { navController.getBackStackEntry(Screen.Home.route) } catch (_: Exception) { null }
            }
            val homeViewModel: com.nuvio.tv.ui.screens.home.HomeViewModel =
                if (homeBackStackEntry != null) {
                    androidx.hilt.navigation.compose.hiltViewModel(homeBackStackEntry)
                } else {
                    androidx.hilt.navigation.compose.hiltViewModel(backStackEntry)
                }

            CatalogSeeAllScreen(
                catalogId = catalogId,
                addonId = addonId,
                type = type,
                searchViewModel = searchViewModel,
                onCatalogMix = ::openCatalogMix,
                viewModel = homeViewModel,
                onNavigateToDetail = { itemId, itemType, addonBaseUrl ->
                    navController.navigate(Screen.Detail.createRoute(itemId, itemType, addonBaseUrl))
                },
                onBackPress = { navController.popBackStack() }
            )
        }

        composable(
            route = Screen.CastDetail.route,
            arguments = listOf(
                navArgument("personId") { type = NavType.StringType },
                navArgument("personName") { type = NavType.StringType },
                navArgument("preferCrew") {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) {
            CastDetailScreen(
                onBackPress = { navController.popBackStack() },
                onNavigateToDetail = { itemId, itemType, addonBaseUrl ->
                    navController.navigate(Screen.Detail.createRoute(itemId, itemType, addonBaseUrl))
                }
            )
        }

        composable(
            route = Screen.TmdbEntityBrowse.route,
            arguments = listOf(
                navArgument("entityKind") { type = NavType.StringType },
                navArgument("entityId") { type = NavType.IntType },
                navArgument("entityName") { type = NavType.StringType },
                navArgument("sourceType") {
                    type = NavType.StringType
                    defaultValue = "tv"
                }
            )
        ) {
            TmdbEntityBrowseScreen(
                onBackPress = { navController.popBackStack() },
                onNavigateToDetail = { itemId, itemType, addonBaseUrl ->
                    navController.navigate(Screen.Detail.createRoute(itemId, itemType, addonBaseUrl))
                }
            )
        }
    }
}
