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
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.catalogRowLegacyKey
import com.nuvio.tv.domain.model.catalogRowStableKey
import com.nuvio.tv.domain.model.toggleCatalogVisibility
import com.nuvio.tv.domain.model.toggleCollectionVisibility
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

    @Test fun defaultOrderPlacesCatalogsBeforeCollectionsInBothSections() {
        val film = catalog("film", listOf(movie("film")))
        val series = catalog("series", listOf(movie("series").copy(type = ContentType.SERIES)), ContentType.SERIES)
        val loaded = state.copy(catalogRows = listOf(film.row, series.row))

        val shows = MediaHomeSection.SHOWS.projectHome(loaded, collections, TvLayoutPreferences())
        val films = MediaHomeSection.MOVIES.projectHome(loaded, collections, TvLayoutPreferences())

        assertEquals(listOf(series.sectionKey(), "collection_mixed", "collection_tv"), shows.homeRows.map(HomeRow::sectionKey))
        assertEquals(listOf(film.sectionKey(), "collection_mixed"), films.homeRows.map(HomeRow::sectionKey))
    }

    @Test fun sectionOrderOverridesMatchingAccountRowsAndKeepsUnlistedCatalogsAvailable() {
        val first = catalog("first", listOf(movie("first")))
        val second = catalog("second", listOf(movie("second")))
        val local = catalog("local", listOf(movie("local")))
        val loaded = state.copy(catalogRows = listOf(local.row, first.row, second.row))
        val homeOrder = listOf("missing", second.sectionKey(), "collection_mixed", first.sectionKey())

        val inherited = MediaHomeSection.MOVIES.projectHome(loaded, collections, TvLayoutPreferences(), homeOrder = homeOrder)
        val reordered = MediaHomeSection.MOVIES.projectHome(
            loaded, collections, TvLayoutPreferences(moviesOrder = listOf(first.sectionKey(), "collection_mixed")),
            homeOrder = homeOrder
        )

        assertEquals(listOf(second.sectionKey(), "collection_mixed", first.sectionKey(), local.sectionKey()),
            inherited.homeRows.map(HomeRow::sectionKey))
        assertEquals(listOf(first.sectionKey(), "collection_mixed", second.sectionKey(), local.sectionKey()),
            reordered.homeRows.map(HomeRow::sectionKey))
    }

    @Test fun deferredCatalogsKeepTheirPositionsAndAreReplacedAfterTheyLoad() {
        val series = pendingCatalog("later-series", "series")
        val film = pendingCatalog("later-film", "movie")
        val firstFilm = catalog("first-film", listOf(movie("first-film")))
        val pending = state.copy(
            homeLayout = HomeLayout.CLASSIC,
            homeRows = listOf(film, firstFilm, series),
            catalogRows = listOf(firstFilm.row),
            catalogPlaceholders = listOf(film, series)
        )
        val shows = MediaHomeSection.SHOWS.projectHome(pending, emptyList(), TvLayoutPreferences())
        val films = MediaHomeSection.MOVIES.projectHome(pending, emptyList(), TvLayoutPreferences())
        assertEquals(listOf(series), shows.homeRows)
        assertEquals(listOf(film, firstFilm), films.homeRows)

        val loadedFilm = catalog(film.catalogId, listOf(movie("loaded")))
        val loaded = pending.copy(
            homeRows = listOf(loadedFilm, firstFilm, series),
            catalogRows = listOf(loadedFilm.row, firstFilm.row),
            catalogPlaceholders = listOf(series)
        )
        assertEquals(listOf(loadedFilm, firstFilm),
            MediaHomeSection.MOVIES.projectHome(loaded, emptyList(), TvLayoutPreferences()).homeRows)
    }

    @Test fun hiddenSectionRowsStayOutOfTheDisplayAndPendingLoadsUntilReenabled() {
        val both = catalog("mixed-catalog", listOf(movie("film"), movie("show").copy(type = ContentType.SERIES)))
        val mixedCatalog = HomeRow.Catalog(both.row.copy(type = ContentType.UNKNOWN, rawType = "mixed"))
        val later = pendingCatalog("later", "mixed")
        val loaded = state.copy(
            homeRows = listOf(mixedCatalog, later),
            catalogRows = listOf(mixedCatalog.row),
            catalogPlaceholders = listOf(later)
        )
        val shows = MediaHomeSection.SHOWS
        val keys = listOf(mixedCatalog.sectionKey(), later.sectionKey())
        val hidden = keys.fold(TvLayoutPreferences()) { prefs, key -> prefs.toggleCatalogVisibility(shows, key) }
            .toggleCollectionVisibility(shows, mixed.id)
        val hiddenShows = shows.projectHome(loaded, listOf(mixed), hidden)
        val movies = MediaHomeSection.MOVIES.projectHome(loaded, listOf(mixed), hidden)

        assertEquals(emptyList<HomeRow>(), hiddenShows.homeRows)
        assertEquals(emptyList<HomeRow.PlaceholderCatalog>(), hiddenShows.catalogPlaceholders)
        assertEquals(keys + "collection_mixed", movies.homeRows.map(HomeRow::sectionKey))
        assertEquals(listOf(mixedCatalog, later), loaded.homeRows)

        val reenabled = hidden.toggleCatalogVisibility(shows, later.sectionKey()).toggleCollectionVisibility(shows, mixed.id)
        assertEquals(listOf(later.sectionKey(), "collection_mixed"),
            shows.projectHome(loaded, listOf(mixed), reenabled).homeRows.map(HomeRow::sectionKey))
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

    private fun catalog(id: String, items: List<MetaPreview>, type: ContentType = ContentType.MOVIE) = HomeRow.Catalog(CatalogRow(
        addonId = "catalog", addonName = "Catalog", addonBaseUrl = "https://catalog.test",
        catalogId = id, catalogName = id, type = type, items = items
    ))

    private fun pendingCatalog(id: String, type: String) = HomeRow.PlaceholderCatalog(
        catalogKey = catalogRowLegacyKey("catalog", type, id),
        stableCatalogKey = catalogRowStableKey("catalog", "https://catalog.test", type, id),
        addonId = "catalog", addonName = "Catalog", addonBaseUrl = "https://catalog.test",
        catalogId = id, catalogName = id, apiType = type, displayTitle = id
    )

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
