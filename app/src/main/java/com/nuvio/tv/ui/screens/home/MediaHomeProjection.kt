package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.poster.patternForScreen
import com.nuvio.tv.core.poster.withCustomPosterUrls
import com.nuvio.tv.core.sync.homeCatalogKey
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.MediaHomeSection
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.TvMix
import com.nuvio.tv.domain.model.orderedByKeys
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
    mixes: List<TvMix>? = null
): HomeUiState {
    val order = if (this == MediaHomeSection.SHOWS) preferences.showsOrder else preferences.moviesOrder
    val mediaCatalogs = state.catalogRows.filterNot { it.apiType == "tvmix" }.mapNotNull { row ->
        val items = row.items.filter { matches(it.apiType) }
        if (items.isNotEmpty()) row.copy(items = items) else null
    }
    val mixRows = if (this == MediaHomeSection.SHOWS) {
        (mixes?.let { emptyList<HomeRow>().withTvMixes(it) } ?: state.homeRows)
            .filterIsInstance<HomeRow.Catalog>().map { it.row }.filter { it.apiType == "tvmix" }
    } else emptyList()
    val catalogRows = mediaCatalogs + mixRows
    val collectionRows = collections.distinctBy(Collection::id).mapNotNull { collection ->
        val placement = preferences.collectionVisibility[collection.id]
        val visible = if (this == MediaHomeSection.SHOWS) placement?.shows else placement?.movies
        if (visible == false) return@mapNotNull null
        val folders = collection.folders.mapNotNull { folder ->
            val sources = folder.sources.filter(::matches)
            if (sources.isEmpty()) null else folder.copy(sources = sources)
        }
        if (folders.isEmpty()) null else HomeRow.CollectionRow(collection.copy(folders = folders))
    }
    val rows = (collectionRows + catalogRows.map(HomeRow::Catalog)).orderedByKeys(order, HomeRow::sectionKey)
    val watching = state.continueWatchingItems.filter {
        matches(it.contentType()) && (this == MediaHomeSection.SHOWS ||
            it is ContinueWatchingItem.InProgress && it.progress.isResumableForContinueWatching())
    }
    return state.copy(
        homeLayout = HomeLayout.MODERN,
        catalogRows = catalogRows,
        homeRows = rows,
        continueWatchingItems = watching,
        upcomingItems = emptyList(),
        heroItems = state.heroItems.filter { matches(it.apiType) },
        error = state.error.takeIf { rows.isEmpty() && watching.isEmpty() }
    )
}

internal fun HomeRow.sectionKey(): String = when (this) {
    is HomeRow.Catalog -> homeCatalogKey(row.addonId, row.apiType, row.catalogId)
    is HomeRow.CollectionRow -> "collection_${collection.id}"
    is HomeRow.PlaceholderCatalog -> stableCatalogKey
}

internal fun HomeViewModel.mediaHomeState(section: MediaHomeSection) =
    combine(uiState, collectionsDataStore.collections, layoutPreferenceDataStore.tvLayoutPreferences,
        tvMixStore?.mixes ?: flowOf(null)) { state, collections, preferences, mixes ->
        section.projectHome(state, collections, preferences, mixes)
    }.flowOn(Dispatchers.Default)

internal fun HomeViewModel.mediaHomePresentation(state: kotlinx.coroutines.flow.Flow<HomeUiState>) =
    state.map {
        ModernHomePresentationInput(
            homeRows = it.homeRows,
            catalogRows = it.catalogRows,
            continueWatchingItems = it.continueWatchingItems.withCustomPosterUrls(
                patternForScreen(it.customPosterUrlPattern, CustomPosterScreen.CONTINUE_WATCHING, it.customPosterEnabledScreens)
            ),
            upcomingItems = emptyList(),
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
