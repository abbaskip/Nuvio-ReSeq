package com.nuvio.tv.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.homeCollectionKey
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.model.HomeRowsPreferences
import com.nuvio.tv.domain.model.MediaHomeSection
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.featured
import com.nuvio.tv.domain.model.hiddenCatalogs
import com.nuvio.tv.domain.model.isAiCatalogKey
import com.nuvio.tv.domain.model.isCollectionVisible
import com.nuvio.tv.domain.model.toggleCatalogVisibility
import com.nuvio.tv.domain.model.toggleCollectionVisibility
import com.nuvio.tv.domain.model.withFeatured
import com.nuvio.tv.domain.model.orderedByKeys
import com.nuvio.tv.domain.model.replaceAvailableOrder
import com.nuvio.tv.domain.model.rowOrder
import com.nuvio.tv.launcher.TvFeed
import com.nuvio.tv.launcher.LISTINGS
import com.nuvio.tv.launcher.rememberApps
import com.nuvio.tv.ui.components.TvReorderList
import com.nuvio.tv.ui.navigation.LocalTvLayoutPreferences
import com.nuvio.tv.ui.navigation.LocalHasDownloads
import com.nuvio.tv.ui.navigation.LocalNavigationEditorDefaults
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.navigation.homeButtonDestinations
import com.nuvio.tv.ui.navigation.topNavigationDefaults
import com.nuvio.tv.ui.screens.addon.CatalogOrderViewModel
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
internal class TvLayoutViewModel @Inject constructor(
    private val layout: LayoutPreferenceDataStore,
    collections: CollectionsDataStore,
    profiles: ProfileManager
) : ViewModel() {
    val collections = collections.collections
    val activeProfileId = profiles.activeProfileId
    val discoverLocation = layout.discoverLocation
    val homeOrder = layout.homeCatalogOrderKeys

    fun update(change: (TvLayoutPreferences) -> TvLayoutPreferences) {
        viewModelScope.launch { layout.updateTvLayout(change) }
    }
}

internal const val TV_LAYOUT_CUSTOMIZATION = "layout_customization?section={section}"

internal fun tvLayoutCustomizationRoute(section: String = "menu"): String = "layout_customization?section=$section"

private val sidebarOptions = listOf(
    Screen.Home to R.string.nav_home,
    Screen.Discover to R.string.nav_discover,
    Screen.Library to R.string.nav_library,
    Screen.Downloads to R.string.tv_downloads,
    Screen.FlickPick to R.string.flick_pick,
    Screen.Search to R.string.nav_search,
    Screen.LiveTv to R.string.tv_nav_live,
    Screen.Recordings to R.string.tv_nav_recordings,
    Screen.Sports to R.string.tv_nav_sports,
    Screen.Calendar to R.string.nav_calendar
)
private val extraOptions = listOf(
    Screen.Shows to R.string.tv_nav_shows,
    Screen.Movies to R.string.tv_nav_movies,
    Screen.Apps to R.string.tv_nav_apps
)

@Composable
internal fun TvLayoutCustomization(
    section: String,
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: TvLayoutViewModel = hiltViewModel()
) {
    BackHandler(onBack = onBack)
    val title = stringResource(when (section) {
        "rows" -> R.string.tv_layout_section_rows
        "home" -> R.string.tv_layout_home_rows
        "shows" -> R.string.tv_layout_shows_rows
        "movies" -> R.string.tv_layout_movies_rows
        "featured_shows" -> R.string.tv_featured_shows
        "featured_movies" -> R.string.tv_featured_movies
        "collections" -> R.string.tv_layout_collections
        "apps" -> R.string.tv_layout_app_rows
        "wallpaper" -> R.string.tv_layout_wallpaper
        else -> R.string.tv_layout_customize_navigation
    })
    val subtitle = stringResource(when (section) {
        "collections" -> R.string.tv_layout_collection_visibility_hint
        "wallpaper" -> R.string.tv_layout_wallpaper_hint
        "rows" -> R.string.tv_layout_section_rows_description
        "home" -> R.string.tv_layout_selected_home_rows_hint
        "featured_shows", "featured_movies" -> R.string.tv_featured_hint
        else -> R.string.tv_layout_move_hint
    })
    SettingsStandaloneScaffold(title, subtitle) {
        SettingsDetailHeader(title, subtitle)
        when (section) {
            "home" -> HomeRowOptions(viewModel)
            "shows" -> MediaRowOptions(MediaHomeSection.SHOWS, viewModel, { onOpen("featured_shows") })
            "movies" -> MediaRowOptions(MediaHomeSection.MOVIES, viewModel, { onOpen("featured_movies") })
            "featured_shows" -> FeaturedHeroOptions(MediaHomeSection.SHOWS, viewModel)
            "featured_movies" -> FeaturedHeroOptions(MediaHomeSection.MOVIES, viewModel)
            "collections" -> CollectionPlacementOptions(viewModel)
            "apps" -> AppRowOptions(viewModel)
            "wallpaper" -> WallpaperOptions(viewModel)
            "rows" -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val sections = listOf(
                    "home" to R.string.tv_layout_home_rows,
                    "shows" to R.string.tv_layout_shows_rows,
                    "movies" to R.string.tv_layout_movies_rows,
                    "collections" to R.string.tv_layout_collections,
                    "apps" to R.string.tv_layout_app_rows
                )
                items(sections, key = { it.first }) { (key, label) ->
                    SettingsActionRow(title = stringResource(label), onClick = { onOpen(key) })
                }
            }
            else -> NavigationOptions(viewModel, onOpenRows = { onOpen("rows") })
        }
    }
}

private data class LayoutEditorRow(
    val key: String,
    val title: String,
    val visible: Boolean? = null,
    val collectionId: String? = null
)

@Composable
private fun NavigationOptions(viewModel: TvLayoutViewModel, onOpenRows: () -> Unit) {
    val preferences = LocalTvLayoutPreferences.current
    val discover by viewModel.discoverLocation.collectAsStateWithLifecycle(DiscoverLocation.IN_SEARCH)
    val visibleDefaults = LocalNavigationEditorDefaults.current
    val hasDownloads = LocalHasDownloads.current
    val defaultOrder = if (preferences.topNavigation) topNavigationDefaults else sidebarOptions.map { it.first.route }
    val rows = (sidebarOptions + extraOptions).filterNot { (screen, _) ->
        (screen == Screen.Discover && discover == DiscoverLocation.OFF) ||
            (screen == Screen.Downloads && !hasDownloads)
    }.map { (screen, title) ->
        val key = screen.route
        LayoutEditorRow(key, stringResource(title), preferences.navigationVisibility[key] ?: (key in visibleDefaults))
    }.orderedByKeys(defaultOrder, LayoutEditorRow::key)
    val homeHidden = rows.none { it.key == Screen.Home.route && it.visible == true }
    val destinationLabels = (sidebarOptions + extraOptions + (Screen.Settings to R.string.nav_settings)).toMap()
    val automatic = stringResource(R.string.tv_layout_home_destination_automatic)
    val destinationOptions = listOf(SettingsPickerOption<String?>(value = null, title = automatic)) +
        homeButtonDestinations.filter { it != Screen.Discover.route || discover != DiscoverLocation.OFF }.mapNotNull { route ->
            val label = destinationLabels.entries.firstOrNull { it.key.route == route }?.value
            label?.let { SettingsPickerOption<String?>(value = route, title = stringResource(it)) }
        }
    val destination = destinationOptions.find { it.value == preferences.homeButtonDestination } ?: destinationOptions.first()
    var choosingDestination by rememberSaveable { mutableStateOf(false) }
    if (homeHidden && choosingDestination) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.tv_layout_home_destination),
            options = destinationOptions,
            selectedValue = destination.value,
            onOptionSelected = { route ->
                choosingDestination = false
                viewModel.update { it.copy(homeButtonDestination = route) }
            },
            onDismiss = { choosingDestination = false }
        )
    }
    LayoutReorderEditor(
        rows = rows.orderedByKeys(preferences.navigationOrder, LayoutEditorRow::key),
        onOrder = { order -> viewModel.update { it.copy(navigationOrder = replaceAvailableOrder(it.navigationOrder, order)) } },
        onToggle = { row -> viewModel.update { it.copy(navigationVisibility = it.navigationVisibility + (row.key to (row.visible != true))) } },
        resetTitle = stringResource(R.string.tv_layout_reset_navigation),
        reset = { viewModel.update { it.copy(navigationOrder = emptyList(), navigationVisibility = emptyMap()) } },
        extraAction = {
            SettingsActionRow(title = stringResource(R.string.tv_layout_section_rows), onClick = onOpenRows)
            if (homeHidden) {
                SettingsActionRow(
                    title = stringResource(R.string.tv_layout_home_destination),
                    subtitle = stringResource(R.string.tv_layout_home_destination_hint),
                    value = destination.title,
                    onClick = { choosingDestination = true }
                )
            }
        },
        footer = {
            Text(
                "${stringResource(R.string.nav_settings)} · ${stringResource(R.string.tv_layout_always_visible)}",
                color = NuvioTheme.colors.TextSecondary,
                modifier = androidx.compose.ui.Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
            )
        }
    )
}

@Composable
private fun MediaRowOptions(
    section: MediaHomeSection,
    viewModel: TvLayoutViewModel,
    onOpenFeatured: () -> Unit,
    catalogViewModel: CatalogOrderViewModel = hiltViewModel()
) {
    val preferences = LocalTvLayoutPreferences.current
    val collections by viewModel.collections.collectAsStateWithLifecycle(emptyList())
    val catalogs by catalogViewModel.uiState.collectAsStateWithLifecycle()
    val savedHomeOrder by viewModel.homeOrder.collectAsStateWithLifecycle(emptyList())
    val shows = section == MediaHomeSection.SHOWS
    val homeOrder = if (catalogs.followAddonsOrder && savedHomeOrder.isNotEmpty()) {
        catalogs.items.filterNot { it.isDisabled }.map { it.key }
    } else savedHomeOrder
    val hiddenCatalogs = preferences.hiddenCatalogs(section)
    val builtInRows = listOf(
        LayoutEditorRow(HomeRowsPreferences.CONTINUE_WATCHING, stringResource(R.string.tv_layout_home_continue_watching),
            visible = HomeRowsPreferences.CONTINUE_WATCHING !in hiddenCatalogs),
        LayoutEditorRow(HomeRowsPreferences.UPCOMING, stringResource(R.string.upcoming_section_title),
            visible = HomeRowsPreferences.UPCOMING !in hiddenCatalogs)
    )
    val catalogRows = catalogs.items.filter { (section.matchesCatalog(it.typeLabel) && (!it.isDisabled || isAiCatalogKey(it.key))) ||
        (shows && it.key == com.nuvio.tv.domain.model.TvMixHomeCatalog.key) }.map {
        LayoutEditorRow(it.key, it.catalogName, visible = it.key !in hiddenCatalogs)
    }
    val collectionRows = collections.distinctBy { it.id }.filter(section::matches).map {
        LayoutEditorRow(homeCollectionKey(it.id), it.title, preferences.isCollectionVisible(section, it.id), collectionId = it.id)
    }
    LayoutReorderEditor(
        rows = (builtInRows + catalogRows + collectionRows)
            .orderedByKeys(section.rowOrder(preferences, homeOrder), LayoutEditorRow::key),
        extraAction = {
            SettingsActionRow(
                title = stringResource(if (shows) R.string.tv_featured_shows else R.string.tv_featured_movies),
                onClick = onOpenFeatured
            )
        },
        onOrder = { keys ->
            viewModel.update {
                if (shows) it.copy(showsOrder = replaceAvailableOrder(it.showsOrder, keys))
                else it.copy(moviesOrder = replaceAvailableOrder(it.moviesOrder, keys))
            }
        },
        onToggle = { row ->
            viewModel.update {
                if (row.collectionId == null) it.toggleCatalogVisibility(section, row.key)
                else it.toggleCollectionVisibility(section, row.collectionId)
            }
        },
        reset = { viewModel.update { if (shows) it.copy(showsOrder = emptyList()) else it.copy(moviesOrder = emptyList()) } }
    )
}

@Composable
private fun FeaturedHeroOptions(
    section: MediaHomeSection,
    viewModel: TvLayoutViewModel,
    catalogViewModel: CatalogOrderViewModel = hiltViewModel()
) {
    val settings = LocalTvLayoutPreferences.current
    val feature = settings.featured(section)
    val collections by viewModel.collections.collectAsStateWithLifecycle(emptyList())
    val eligible = collections.distinctBy { it.id }
        .filter { section.matches(it) && settings.collectionVisibility[it.id]?.let { placement ->
            if (section == MediaHomeSection.SHOWS) placement.shows else placement.movies
        } != false }
    val catalogs by catalogViewModel.uiState.collectAsStateWithLifecycle()
    val automatic = feature.copy(collectionId = null, catalogKey = null)
    val options = buildList {
        add(SettingsPickerOption(
            value = automatic,
            title = stringResource(R.string.tv_featured_automatic),
            description = stringResource(R.string.tv_featured_automatic_hint)
        ))
        eligible.forEach { collection ->
            add(SettingsPickerOption(value = automatic.copy(collectionId = collection.id), title = collection.title))
        }
        catalogs.items.filter { section.matchesCatalog(it.typeLabel) && (!it.isDisabled || isAiCatalogKey(it.key)) }.forEach { catalog ->
            add(SettingsPickerOption(
                value = automatic.copy(catalogKey = catalog.key),
                title = catalog.catalogName,
                description = catalog.addonName.takeIf(String::isNotBlank)
            ))
        }
    }
    val selectedSource = options.find { it.value == feature }?.title ?: stringResource(R.string.tv_featured_source_unavailable)
    var showSources by rememberSaveable { mutableStateOf(false) }
    val minutes = listOf(5, 15, 30, 60, 120, 240)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item("enabled") {
            SettingsToggleRow(
                stringResource(R.string.tv_featured_enabled), null, feature.enabled,
                onToggle = { viewModel.update { it.withFeatured(section, feature.copy(enabled = !feature.enabled)) } }
            )
        }
        item("unwatched") {
            SettingsToggleRow(
                stringResource(R.string.tv_featured_unwatched), null, feature.unwatchedOnly,
                onToggle = { viewModel.update { it.withFeatured(section, feature.copy(unwatchedOnly = !feature.unwatchedOnly)) } }
            )
        }
        item("rotation") {
            SettingsActionRow(
                title = stringResource(R.string.tv_featured_rotation),
                value = stringResource(R.string.tv_wallpaper_minutes, feature.rotationMinutes),
                onClick = {
                    val next = minutes.firstOrNull { it > feature.rotationMinutes } ?: minutes.first()
                    viewModel.update { it.withFeatured(section, feature.copy(rotationMinutes = next)) }
                }
            )
        }
        item("source") {
            SettingsActionRow(
                title = stringResource(R.string.tv_featured_source),
                value = selectedSource,
                onClick = { showSources = true }
            )
        }
    }
    if (showSources) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.tv_featured_source),
            options = options,
            selectedValue = feature,
            onOptionSelected = { source ->
                showSources = false
                viewModel.update {
                    it.withFeatured(section, it.featured(section).copy(
                        collectionId = source.collectionId,
                        catalogKey = source.catalogKey
                    ))
                }
            },
            onDismiss = { showSources = false }
        )
    }
}

@Composable
private fun CollectionPlacementOptions(viewModel: TvLayoutViewModel) {
    val preferences = LocalTvLayoutPreferences.current
    val collections by viewModel.collections.collectAsStateWithLifecycle(emptyList())
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (collections.isEmpty()) item("empty") {
            Text(stringResource(R.string.tv_layout_no_rows), color = NuvioTheme.colors.TextSecondary)
        }
        items(collections.distinctBy { it.id }, key = { it.id }) { collection ->
            SettingsGroupCard {
                Column(androidx.compose.ui.Modifier.padding(8.dp)) {
                    Text(collection.title, style = MaterialTheme.typography.titleMedium)
                    for (section in MediaHomeSection.entries) {
                        val shows = section == MediaHomeSection.SHOWS
                        val label = stringResource(if (shows) R.string.tv_nav_shows else R.string.tv_nav_movies)
                        SettingsToggleRow(
                            title = stringResource(R.string.tv_layout_visible_in, label),
                            subtitle = if (section.matches(collection)) null
                                else stringResource(R.string.tv_layout_matching_titles_required),
                            checked = preferences.isCollectionVisible(section, collection.id),
                            onToggle = { viewModel.update { it.toggleCollectionVisibility(section, collection.id) } }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppRowOptions(viewModel: TvLayoutViewModel) {
    val preferences = LocalTvLayoutPreferences.current
    val context = LocalContext.current
    var listingsAllowed by remember(context) {
        mutableStateOf(context.checkSelfPermission(LISTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    val requestListings = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        listingsAllowed = it
    }
    val feeds = key(listingsAllowed) { rememberApps(enabled = true, channels = true).feeds }
    val rows = feeds.distinctBy(TvFeed::placementKey)
        .map { LayoutEditorRow(it.placementKey, it.title, preferences.showsAppRecommendation(it.placementKey)) }
        .orderedByKeys(preferences.appRowsOrder, LayoutEditorRow::key)
    LayoutReorderEditor(
        rows = rows,
        onOrder = { keys -> viewModel.update { it.copy(appRowsOrder = replaceAvailableOrder(it.appRowsOrder, keys)) } },
        onToggle = { row -> viewModel.update { it.withAppRecommendation(row.key, !it.showsAppRecommendation(row.key)) } },
        reset = { viewModel.update { it.copy(appRowsOrder = emptyList()) } },
        emptyLabel = stringResource(R.string.tv_layout_no_app_rows),
        extraAction = if (!listingsAllowed) {
            { SettingsActionRow(title = stringResource(R.string.tv_layout_allow_recommendations), onClick = { requestListings.launch(LISTINGS) }) }
        } else null
    )
}

@Composable
private fun LayoutReorderEditor(
    rows: List<LayoutEditorRow>,
    onOrder: (List<String>) -> Unit,
    reset: () -> Unit,
    onToggle: ((LayoutEditorRow) -> Unit)? = null,
    resetTitle: String = stringResource(R.string.tv_layout_reset_order),
    emptyLabel: String = stringResource(R.string.tv_layout_no_rows),
    extraAction: @Composable (() -> Unit)? = null,
    footer: @Composable (() -> Unit)? = null
) {
    var draft by remember { mutableStateOf<List<String>?>(null) }
    var moving by remember { mutableStateOf<String?>(null) }
    val current = rows.orderedByKeys(draft.orEmpty(), LayoutEditorRow::key)
    LaunchedEffect(rows, moving) {
        if (moving == null && draft == rows.map(LayoutEditorRow::key) || moving != null && rows.none { it.key == moving }) {
            moving = null
            draft = null
        }
    }
    TvReorderList(
        items = current,
        key = LayoutEditorRow::key,
        canMove = { rows.size > 1 && moving == null },
        movingKey = moving,
        onStartMove = { moving = it; draft = current.map(LayoutEditorRow::key) },
        onMoveBy = { key, direction ->
            val keys = current.map(LayoutEditorRow::key).toMutableList()
            val from = keys.indexOf(key)
            val to = from + direction
            if (from < 0 || to !in keys.indices) null
            else {
                keys.add(to, keys.removeAt(from))
                draft = keys
                to
            }
        },
        onConfirmMove = {
            onOrder(current.map(LayoutEditorRow::key))
            moving = null
        },
        onCancelMove = { moving = null; draft = null },
        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
        rowSpacing = 8.dp,
        header = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsActionRow(
                    title = resetTitle,
                    enabled = moving == null,
                    onClick = { draft = null; reset() }
                )
                if (moving == null) extraAction?.invoke()
                if (rows.isEmpty()) Text(emptyLabel, modifier = androidx.compose.ui.Modifier.padding(18.dp))
            }
        },
        footer = footer
    ) { row, isMoving, startMove, confirmMove ->
        Row(androidx.compose.ui.Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsActionRow(
                title = if (isMoving) stringResource(R.string.tv_layout_moving, row.title) else row.title,
                onClick = if (isMoving) confirmMove else startMove,
                enabled = rows.size > 1 && (moving == null || isMoving),
                modifier = androidx.compose.ui.Modifier.weight(1f)
            )
            if (row.visible != null && onToggle != null) {
                SettingsToggleRow(
                    title = stringResource(R.string.tv_layout_visible, row.title),
                    subtitle = null,
                    checked = row.visible,
                    enabled = moving == null,
                    onToggle = { onToggle(row) },
                    modifier = androidx.compose.ui.Modifier.weight(1f)
                )
            }
        }
    }
}
