package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.CustomCatalog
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
import com.nuvio.tv.domain.model.HomeRowsPreferences.Companion.CONTINUE_WATCHING
import com.nuvio.tv.domain.model.HomeRowsPreferences.Companion.UPCOMING
import com.nuvio.tv.domain.model.catalogRowLegacyKey
import com.nuvio.tv.domain.model.catalogRowStableKey
import com.nuvio.tv.domain.model.toggleCatalogVisibility
import com.nuvio.tv.domain.model.toggleCollectionVisibility
import com.nuvio.tv.domain.model.TvMix
import com.nuvio.tv.domain.model.TvMixHomeCatalog
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.WatchProgress
import io.mockk.mockk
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

    private val episode = ContinueWatchingItem.NextUp(NextUpInfo(
        contentId = "next", contentType = "series", name = "Next", poster = null, backdrop = null,
        logo = null, videoId = "next:1:3", season = 1, episode = 3, episodeTitle = null,
        thumbnail = null, hasAired = false, lastWatched = 1, sortTimestamp = 1
    ))

    @Test fun upcomingCanBeTheOnlyVisibleRowAndTogglesAreIndependent() {
        val home = state.copy(upcomingItems = listOf(episode), error = "No catalogs")
        val shows = MediaHomeSection.SHOWS
        val movies = MediaHomeSection.MOVIES
        val preferences = TvLayoutPreferences().toggleCatalogVisibility(shows, CONTINUE_WATCHING)
        val upcomingOnly = shows.projectHome(home, emptyList(), preferences)
        assertEquals(emptyList<ContinueWatchingItem>(), upcomingOnly.continueWatchingItems)
        assertEquals(listOf(episode), upcomingOnly.upcomingItems)
        assertNull(upcomingOnly.error)
        val filmRows = movies.projectHome(home, emptyList(), preferences)
        assertEquals(listOf("unfinished"), filmRows.continueWatchingItems.map(ContinueWatchingItem::contentId))
        assertEquals(emptyList<ContinueWatchingItem>(), filmRows.upcomingItems)

        val hidden = preferences.toggleCatalogVisibility(shows, UPCOMING).toggleCatalogVisibility(movies, CONTINUE_WATCHING)
        assertEquals(home.error, shows.projectHome(home, emptyList(), hidden).error)
        assertEquals(home.error, movies.projectHome(home, emptyList(), hidden).error)
        assertEquals(upcomingOnly, shows.projectHome(home, emptyList(), hidden.toggleCatalogVisibility(shows, UPCOMING)))
        assertEquals(home.error, shows.projectHome(home.copy(continueWatchingEnabled = false), emptyList(), TvLayoutPreferences()).error)
    }

    @Test fun builtInPositionsSurviveEmptyRowsAndKeepFocusIndicesInDisplayOrder() {
        val later = pendingCatalog("later", "mixed")
        val home = state.copy(catalogPlaceholders = listOf(later), upcomingItems = listOf(episode))
        val order = listOf("collection_mixed", UPCOMING, later.catalogKey, CONTINUE_WATCHING)
        val preferences = TvLayoutPreferences(showsOrder = order, moviesOrder = listOf(later.catalogKey, "collection_mixed"))
        val shows = MediaHomeSection.SHOWS.projectHome(home, listOf(mixed), preferences)
        val movies = MediaHomeSection.MOVIES.projectHome(home, listOf(mixed), preferences)
        assertEquals(order, shows.mediaRowOrder)
        assertEquals(listOf(CONTINUE_WATCHING, UPCOMING, later.catalogKey, "collection_mixed"), movies.mediaRowOrder)

        val context = mockk<android.content.Context>(relaxed = true)
        val cache = ModernCarouselRowBuildCache()
        fun render(section: HomeUiState) = buildModernHomePresentation(ModernHomePresentationInput(
            homeRows = section.homeRows, catalogRows = section.catalogRows, mediaRowOrder = section.mediaRowOrder,
            continueWatchingItems = section.continueWatchingItems, upcomingItems = section.upcomingItems,
            useLandscapePosters = false, showCatalogTypeSuffix = false, showFullReleaseDate = false,
            showImdbRatings = false, localeTag = "en"
        ), cache, context)
        val displayed = render(shows)
        val expected = listOf("collection_mixed", MODERN_UPCOMING_ROW_KEY, later.stableCatalogKey, MODERN_CONTINUE_WATCHING_ROW_KEY)
        assertEquals(expected, displayed.rows.list.map(HeroCarouselRow::key))
        assertEquals(3, displayed.lookups.rowIndexByKey.map[MODERN_CONTINUE_WATCHING_ROW_KEY])
        assertEquals(later.stableCatalogKey, displayed.lookups.rowKeyByGlobalRowIndex.map[1])
        assertEquals(expected - MODERN_UPCOMING_ROW_KEY, render(shows.copy(upcomingItems = emptyList())).rows.list.map(HeroCarouselRow::key))
        assertEquals(expected, render(shows).rows.list.map(HeroCarouselRow::key))
        assertEquals(listOf(MODERN_CONTINUE_WATCHING_ROW_KEY, later.stableCatalogKey, "collection_mixed"),
            render(movies).rows.list.map(HeroCarouselRow::key))
        val reorderedMovies = MediaHomeSection.MOVIES.projectHome(home, listOf(mixed), preferences.copy(
            moviesOrder = listOf(later.catalogKey, CONTINUE_WATCHING, "collection_mixed", UPCOMING)
        ))
        assertEquals(listOf(later.stableCatalogKey, MODERN_CONTINUE_WATCHING_ROW_KEY, "collection_mixed"),
            render(reorderedMovies).rows.list.map(HeroCarouselRow::key))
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

    @Test fun aiListsAppearOnlyInTheirMatchingSectionEvenWhenHiddenFromHome() {
        val shows = CustomCatalog("ai-comedies", "Comedy series", true, 1)
            .append(listOf(movie("show").copy(type = ContentType.SERIES)), emptyMap(), 1)
        val movies = CustomCatalog("ai-movies", "Comedy films", false, 2)
            .append((1..35).map { movie("film$it") }, emptyMap(), 2)
        val manual = movies.copy(id = "manual")
        val lists = listOf(shows, movies, manual).associate { it.key to it.row() }
        val sectionOnly = lists.sectionOnlyLists(lists.keys)
        assertEquals(setOf(shows.key, movies.key), sectionOnly.keys)
        val home = HomeUiState(isLoading = false, error = "No Home rows")
        val source = home.withSectionCatalogs(sectionOnly.values.toList())
        val preferences = TvLayoutPreferences()
        val series = MediaHomeSection.SHOWS.projectHome(source, emptyList(), preferences)
        val films = MediaHomeSection.MOVIES.projectHome(source, emptyList(), preferences)
        assertEquals(listOf(shows.key), series.homeRows.map(HomeRow::sectionKey))
        assertEquals(listOf(movies.key), films.homeRows.map(HomeRow::sectionKey))
        assertEquals(35, films.catalogRows.single().items.size)
        assertNull(films.error)
        assertEquals(emptyList<CatalogRow>(), home.catalogRows)
        val hidden = preferences.toggleCatalogVisibility(MediaHomeSection.SHOWS, shows.key)
        assertEquals(emptyList<HomeRow>(), MediaHomeSection.SHOWS.projectHome(source, emptyList(), hidden).homeRows)
        assertEquals(films, MediaHomeSection.MOVIES.projectHome(source, emptyList(), hidden))
    }

    @Test fun refreshedAiListReplacesItsHomeCopyOnceAndKeepsTheSectionOrder() {
        val first = CustomCatalog("ai-weekend", "Weekend", false, 1)
            .append(listOf(movie("original")), emptyMap(), 1)
        val other = catalog("ordinary", listOf(movie("other")))
        val home = HomeUiState(catalogRows = listOf(other.row, first.row()),
            homeRows = listOf(other, HomeRow.Catalog(first.row())))
        val refreshed = first.copy(titles = emptyList()).append(listOf(movie("fresh")), emptyMap(), 3)
        val source = home.withSectionCatalogs(listOf(other.row, refreshed.row()))
        val preferences = TvLayoutPreferences(moviesOrder = listOf(first.key, other.sectionKey()))
        val films = MediaHomeSection.MOVIES.projectHome(source, emptyList(), preferences)
        assertEquals(listOf(first.key, other.sectionKey()), films.homeRows.map(HomeRow::sectionKey))
        assertEquals("fresh", (films.homeRows.first() as HomeRow.Catalog).row.items.single().id)
        assertEquals(listOf(other.row), source.withSectionCatalogs(listOf(other.row)).catalogRows)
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
