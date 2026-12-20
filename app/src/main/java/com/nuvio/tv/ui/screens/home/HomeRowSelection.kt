package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.sync.homeCatalogKey
import com.nuvio.tv.core.sync.homeCollectionKey
import com.nuvio.tv.domain.model.HomeRowsPreferences
import com.nuvio.tv.domain.model.HomeRowsPreferences.Companion.CONTINUE_WATCHING
import com.nuvio.tv.domain.model.HomeRowsPreferences.Companion.HERO
import com.nuvio.tv.domain.model.HomeRowsPreferences.Companion.UPCOMING
import com.nuvio.tv.domain.model.legacyKey
import com.nuvio.tv.ui.util.asStable

internal fun HomeUiState.withHomeRowSelection(preferences: HomeRowsPreferences): HomeUiState {
    if (!preferences.selectedOnly) return this
    val selected = preferences.selectedRows
    return copy(
        catalogRows = catalogRows.filter { it.legacyKey() in selected },
        catalogPlaceholders = catalogPlaceholders.filter { it.catalogKey in selected },
        homeRows = homeRows.filter { it.sectionKey() in selected },
        continueWatchingItems = continueWatchingItems.takeIf { CONTINUE_WATCHING in selected }.orEmpty(),
        upcomingItems = upcomingItems.takeIf { UPCOMING in selected }.orEmpty(),
        heroSectionEnabled = heroSectionEnabled && HERO in selected,
        heroItems = heroItems.takeIf { HERO in selected }.orEmpty(),
        gridItems = gridItems.filter { item ->
            when (item) {
                is GridItem.Hero -> HERO in selected
                is GridItem.SectionDivider -> homeCatalogKey(item.addonId, item.type, item.catalogId) in selected
                is GridItem.Content -> homeCatalogKey(item.addonId, item.catalogType, item.catalogId) in selected
                is GridItem.SeeAll -> homeCatalogKey(item.addonId, item.type, item.catalogId) in selected
                is GridItem.CollectionHeader -> homeCollectionKey(item.collectionId) in selected
                is GridItem.CollectionFolder -> homeCollectionKey(item.collectionId) in selected
            }
        }
    )
}

internal fun ModernHomePresentationState.withHomeRowSelection(
    homeRows: List<HomeRow>,
    preferences: HomeRowsPreferences
): ModernHomePresentationState {
    if (!preferences.selectedOnly) return this
    val indices = homeRows.mapIndexed { index, row ->
        val key = when (row) {
            is HomeRow.Catalog -> catalogRowKey(row.row)
            is HomeRow.CollectionRow -> homeCollectionKey(row.collection.id)
            is HomeRow.PlaceholderCatalog -> row.stableCatalogKey
        }
        key to index
    }.toMap()
    val selectedRows = rows.list.mapNotNull { row ->
        when (row.key) {
            MODERN_CONTINUE_WATCHING_ROW_KEY -> row.takeIf { preferences.includes(CONTINUE_WATCHING) }
            MODERN_UPCOMING_ROW_KEY -> row.takeIf { preferences.includes(UPCOMING) }
            else -> indices[row.key]?.let { index ->
                if (row.globalRowIndex == index) row else row.copy(globalRowIndex = index)
            }
        }
    }
    return copy(rows = selectedRows.asStable(), lookups = buildCarouselRowLookups(selectedRows))
}
