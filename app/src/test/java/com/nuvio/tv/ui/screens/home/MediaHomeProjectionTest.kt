package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.TmdbCollectionSource
import com.nuvio.tv.domain.model.TmdbCollectionSourceType
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.CollectionPlacement
import com.nuvio.tv.domain.model.MediaHomeSection
import com.nuvio.tv.domain.model.FeaturedHeroPreferences
import com.nuvio.tv.domain.model.TvMix
import com.nuvio.tv.domain.model.TvMixHomeCatalog
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.WatchProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun showsCanOrderTvMixIndependentlyOfHome() {
        val preferences = TvLayoutPreferences(showsOrder = listOf(TvMixHomeCatalog.key))
        val mixes = listOf(TvMix("mix", "My Mix"))
        val shows = MediaHomeSection.SHOWS.projectHome(state, collections, preferences, mixes)
        val films = MediaHomeSection.MOVIES.projectHome(state, collections, preferences, mixes)
        assertEquals(TvMixHomeCatalog.key, shows.homeRows.first().sectionKey())
        assertEquals(listOf("My Mix"), shows.catalogRows.first().items.map { it.name })
        assertEquals(emptyList<Any>(), films.catalogRows)
        assertEquals(emptyList<Any>(), state.catalogRows)
    }

    @Test fun featuredSourcesFollowSectionOrderAndPreferAnEligibleExplicitSource() {
        val order = TvLayoutPreferences(showsOrder = listOf("collection_tv", "collection_mixed"))
        assertEquals(listOf(justTv, mixed), featuredCollections(MediaHomeSection.SHOWS, collections, order))
        val custom = order.copy(showsFeatured = FeaturedHeroPreferences(collectionId = mixed.id))
        assertEquals(listOf(mixed, justTv), featuredCollections(MediaHomeSection.SHOWS, collections, custom))
        val hidden = custom.copy(collectionVisibility = mapOf(mixed.id to CollectionPlacement(shows = false)))
        assertEquals(listOf(justTv), featuredCollections(MediaHomeSection.SHOWS, collections, hidden))
        assertEquals(listOf(mixed), featuredCollections(MediaHomeSection.MOVIES, collections, custom))
    }

    @Test fun catalogFallbackUsesTheFirstEligibleRowAndKeepsTheAddonSource() {
        val section = MediaHomeSection.MOVIES
        val watching = movie("tt1234")
        val series = movie("show").copy(type = ContentType.SERIES, rawType = "series")
        val noArt = movie("no-art").copy(background = null)
        val landscape = movie("landscape").copy(background = "placeholder://empty", landscapePoster = "https://images.test/wide")
        val rows = listOf(
            catalog("empty", listOf(series, watching, noArt)),
            catalog("first-eligible", listOf(landscape)),
            catalog("later", listOf(movie("later")))
        )

        val selected = featuredFromCatalogRows(section, rows, setOf("tt1234"), previousId = null)
        assertEquals("landscape", selected?.id)
        assertEquals(landscape.landscapePoster, selected?.background)
        assertEquals("https://catalog.test", selected?.sourceAddonBaseUrl)
    }

    @Test fun explicitCatalogSourceTakesPriorityAndAnUnavailableSourceCanFallBack() {
        val section = MediaHomeSection.MOVIES
        val first = catalog("first", listOf(movie("first")))
        val selected = catalog("chosen", listOf(movie("previous"), movie("next")))
        val rows = listOf(first, selected)

        assertEquals("next", featuredFromCatalogRows(section, rows, emptySet(), "previous", selected.sectionKey())?.id)
        assertNull(featuredFromCatalogRows(section, rows, emptySet(), null, "missing"))
        assertEquals("first", featuredFromCatalogRows(section, rows, emptySet(), null)?.id)
    }

    @Test fun mixedCatalogsAndTmdbListsCanSupplyBothSections() {
        val mixedSources = listOf(
            AddonCatalogCollectionSource("current", "mixed", "library"),
            TmdbCollectionSource(TmdbCollectionSourceType.LIST, "Mixed list", tmdbId = 42)
        )
        MediaHomeSection.entries.forEach { section ->
            val collection = mixed.copy(folders = listOf(CollectionFolder("mixed", "Mixed", sources = mixedSources)))
            assertEquals(listOf(collection), featuredCollections(section, listOf(collection), TvLayoutPreferences()))
        }
    }

    private fun catalog(id: String, items: List<MetaPreview>) = HomeRow.Catalog(CatalogRow(
        addonId = "catalog", addonName = "Catalog", addonBaseUrl = "https://catalog.test",
        catalogId = id, catalogName = id, type = ContentType.MOVIE, items = items
    ))

    private fun movie(id: String) = MetaPreview(
        id = id, type = ContentType.MOVIE, name = id, poster = null, posterShape = PosterShape.POSTER,
        background = "https://images.test/$id", logo = null, description = null, releaseInfo = null,
        imdbRating = null, genres = emptyList()
    )

    private fun progress(id: String, type: String, position: Long): ContinueWatchingItem =
        ContinueWatchingItem.InProgress(
            WatchProgress(id, type, id, null, null, null, id,
                1.takeIf { type == "series" }, 2.takeIf { type == "series" }, null, position, 100_000, 100)
        )
}
