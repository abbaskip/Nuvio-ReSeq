package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.poster.patternForScreen
import com.nuvio.tv.core.poster.withCustomPosterUrls
import com.nuvio.tv.core.sync.homeCatalogKey
import com.nuvio.tv.core.sync.homeCollectionKey
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.isAiCatalogKey
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.HomeRowsPreferences.Companion.CONTINUE_WATCHING
import com.nuvio.tv.domain.model.HomeRowsPreferences.Companion.UPCOMING
import com.nuvio.tv.domain.model.MediaHomeSection
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.TvMix
import com.nuvio.tv.domain.model.TvMixHomeCatalog
import com.nuvio.tv.domain.model.legacyKey
import com.nuvio.tv.domain.model.hiddenCatalogs
import com.nuvio.tv.domain.model.isCollectionVisible
import com.nuvio.tv.domain.model.orderedByKeys
import com.nuvio.tv.domain.model.rowOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal fun MediaHomeSection.projectHome(
    state: HomeUiState,
    collections: List<Collection>,
    preferences: TvLayoutPreferences,
    mixes: List<TvMix>? = null,
    homeOrder: List<String> = emptyList()
): HomeUiState {
    val hiddenCatalogs = preferences.hiddenCatalogs(this)
    val mediaCatalogs = state.catalogRows.mapNotNull { row ->
        if (row.apiType == TvMixHomeCatalog.TYPE || row.legacyKey() in hiddenCatalogs) return@mapNotNull null
        val items = row.items.filter { matches(it.apiType) }
        if (items.isNotEmpty()) row.copy(items = items) else null
    }
    val mixRows = if (this == MediaHomeSection.SHOWS && TvMixHomeCatalog.key !in hiddenCatalogs) {
        (mixes?.let { emptyList<HomeRow>().withTvMixes(it) } ?: state.homeRows)
            .filterIsInstance<HomeRow.Catalog>().map { it.row }.filter { it.apiType == TvMixHomeCatalog.TYPE }
    } else emptyList()
    val catalogRows = mediaCatalogs + mixRows
    val loadingCatalogs = state.catalogPlaceholders.filter { it.catalogKey !in hiddenCatalogs && matchesCatalog(it.apiType) }
    val mediaRows = (mediaCatalogs.map(HomeRow::Catalog) + loadingCatalogs)
        .orderedByKeys(state.homeRows.map(HomeRow::sectionKey), HomeRow::sectionKey)
    val collectionRows = collections.distinctBy(Collection::id).mapNotNull { collection ->
        if (!preferences.isCollectionVisible(this, collection.id)) return@mapNotNull null
        val folders = collection.folders.mapNotNull { folder ->
            val sources = folder.sources.filter(::matches)
            if (sources.isEmpty()) null else folder.copy(sources = sources)
        }
        if (folders.isEmpty()) null else HomeRow.CollectionRow(collection.copy(folders = folders))
    }
    val order = rowOrder(preferences, homeOrder)
    val rows = (mediaRows + mixRows.map(HomeRow::Catalog) + collectionRows)
        .orderedByKeys(order, HomeRow::sectionKey)
    val watching = if (state.continueWatchingEnabled && CONTINUE_WATCHING !in hiddenCatalogs) {
        state.continueWatchingItems.filter {
            matches(it.contentType()) && (this == MediaHomeSection.SHOWS ||
                it is ContinueWatchingItem.InProgress && it.progress.isResumableForContinueWatching())
        }
    } else emptyList()
    val upcoming = if (state.continueWatchingEnabled && UPCOMING !in hiddenCatalogs) {
        state.upcomingItems.filter { matches(it.contentType()) }
    } else emptyList()
    return state.copy(
        homeLayout = HomeLayout.MODERN,
        catalogRows = catalogRows,
        homeRows = rows,
        mediaRowOrder = order,
        catalogPlaceholders = loadingCatalogs,
        continueWatchingItems = watching,
        upcomingItems = upcoming,
        heroItems = state.heroItems.filter { matches(it.apiType) },
        error = state.error.takeIf { rows.isEmpty() && watching.isEmpty() && upcoming.isEmpty() }
    )
}

internal fun HomeRow.sectionKey(): String = when (this) {
    is HomeRow.Catalog -> homeCatalogKey(row.addonId, row.apiType, row.catalogId)
    is HomeRow.CollectionRow -> homeCollectionKey(collection.id)
    is HomeRow.PlaceholderCatalog -> catalogKey
}

// Use the complete AI lists once, regardless of Home visibility or Home's grid limit.
internal fun HomeUiState.withSectionCatalogs(fullRows: List<CatalogRow>): HomeUiState {
    val saved = fullRows.filter { isAiCatalogKey(it.legacyKey()) }
    if (saved.isEmpty() && catalogRows.none { isAiCatalogKey(it.legacyKey()) }) return this
    return copy(catalogRows = catalogRows.filterNot { isAiCatalogKey(it.legacyKey()) } + saved)
}

internal fun HomeViewModel.mediaHomeState(section: MediaHomeSection) =
    combine(
        combine(uiState, fullCatalogRows) { state, rows -> state.withSectionCatalogs(rows) },
        collectionsDataStore.collections,
        layoutPreferenceDataStore.tvLayoutPreferences,
        tvMixStore?.mixes ?: flowOf(null),
        combine(layoutPreferenceDataStore.homeCatalogOrderKeys, layoutPreferenceDataStore.followAddonsOrder, ::Pair)
    ) { state, collections, preferences, mixes, (savedHomeOrder, followAddons) ->
        val homeOrder = if (followAddons && savedHomeOrder.isNotEmpty()) {
            state.homeRows.map(HomeRow::sectionKey)
        } else savedHomeOrder
        section.projectHome(state, collections, preferences, mixes, homeOrder)
    }.flowOn(Dispatchers.Default)

internal fun HomeViewModel.mediaHomePresentation(state: kotlinx.coroutines.flow.Flow<HomeUiState>) =
    state.map {
        val pattern = patternForScreen(it.customPosterUrlPattern, CustomPosterScreen.CONTINUE_WATCHING, it.customPosterEnabledScreens)
        ModernHomePresentationInput(
            homeRows = it.homeRows,
            mediaRowOrder = it.mediaRowOrder,
            catalogRows = it.catalogRows,
            continueWatchingItems = it.continueWatchingItems.withCustomPosterUrls(pattern),
            upcomingItems = it.upcomingItems.withCustomPosterUrls(pattern),
            useLandscapePosters = it.modernLandscapePostersEnabled,
            showCatalogTypeSuffix = it.catalogTypeSuffixEnabled,
            showFullReleaseDate = it.showFullReleaseDate,
            showImdbRatings = it.homeImdbRatingsVisibility.showRatings,
            detailImdbRatingsVisibility = it.detailImdbRatingsVisibility,
            localeTag = LocaleCache.localeTag
        )
    }.distinctUntilChanged().let { input ->
        val cache = ModernCarouselRowBuildCache()
        input.map { buildModernHomePresentation(it, cache, appContext) }.flowOn(Dispatchers.Default)
    }
