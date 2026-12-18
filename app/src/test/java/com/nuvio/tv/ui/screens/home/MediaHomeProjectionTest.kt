package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.CollectionPlacement
import com.nuvio.tv.domain.model.MediaHomeSection
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.WatchProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaHomeProjectionTest {
    private val tv = AddonCatalogCollectionSource("current", "series", "tv")
    private val movies = AddonCatalogCollectionSource("current", "movie", "film")
    private val mixed = Collection("mixed", "Mixed", folders = listOf(CollectionFolder("both", "Both", sources = listOf(tv, movies))))
    private val justTv = mixed.copy(id = "tv", folders = listOf(CollectionFolder("shows", "Shows", sources = listOf(tv))))
    private val collections = listOf(mixed, justTv)
    private val state = HomeUiState(
        homeRows = collections.map(HomeRow::CollectionRow),
        continueWatchingItems = listOf(progress("unfinished", "movie", 35_000), progress("complete", "movie", 100_000),
            progress("episode", "series", 35_000))
    )

    @Test fun mixedCollectionsAndContinueWatchingAreFilteredWithoutEditingHome() {
        val preferences = TvLayoutPreferences(showsOrder = listOf("collection_tv", "collection_mixed"))
        val shows = MediaHomeSection.SHOWS.projectHome(state, collections, preferences)
        val films = MediaHomeSection.MOVIES.projectHome(state, collections, preferences)
        assertEquals(listOf("collection_tv", "collection_mixed"), shows.homeRows.map(HomeRow::sectionKey))
        assertEquals(listOf("episode"), shows.continueWatchingItems.map(ContinueWatchingItem::contentId))
        assertEquals(listOf("unfinished"), films.continueWatchingItems.map(ContinueWatchingItem::contentId))
        assertEquals(listOf(movies), (films.homeRows.single() as HomeRow.CollectionRow).collection.folders.single().sources)
        assertEquals(listOf(tv, movies), (state.homeRows.first() as HomeRow.CollectionRow).collection.folders.single().sources)
    }

    @Test fun collectionVisibilityAndEmptyContinueWatchingApplyOnlyToTheChosenSection() {
        val preferences = TvLayoutPreferences(collectionVisibility = mapOf("mixed" to CollectionPlacement(movies = false)))
        val films = MediaHomeSection.MOVIES.projectHome(state.copy(continueWatchingItems = listOf(progress("episode", "series", 35_000))),
            collections, preferences)
        assertEquals(emptyList<HomeRow>(), films.homeRows)
        assertEquals(emptyList<ContinueWatchingItem>(), films.continueWatchingItems)
        assertEquals(2, MediaHomeSection.SHOWS.projectHome(state, collections, preferences).homeRows.size)
    }

    private fun progress(id: String, type: String, position: Long): ContinueWatchingItem =
        ContinueWatchingItem.InProgress(
            WatchProgress(id, type, id, null, null, null, id,
                1.takeIf { type == "series" }, 2.takeIf { type == "series" }, null, position, 100_000, 100)
        )
}
