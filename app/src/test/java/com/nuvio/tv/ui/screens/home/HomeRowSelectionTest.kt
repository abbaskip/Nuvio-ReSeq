package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.HomeRowsPreferences
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.TvMix
import com.nuvio.tv.domain.model.TvMixHomeCatalog
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class HomeRowSelectionTest {
    private val item = MetaPreview(
        id = "show", type = ContentType.SERIES, name = "Show", poster = null,
        posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
        releaseInfo = null, imdbRating = null, genres = emptyList()
    )
    private val catalog = CatalogRow("addon", "Addon", "https://addon.test", "series", "Series", ContentType.SERIES, items = listOf(item))
    private val watching = ContinueWatchingItem.InProgress(
        WatchProgress("film", "movie", "Film", null, null, null, "film", null, null, null, 25_000, 90_000, 100)
    )

    @Test fun selectedHomeKeepsCombinedWatchingAndTvMixAcrossLayouts() {
        val rows = listOf<HomeRow>(HomeRow.Catalog(catalog)).withTvMixes(listOf(TvMix("mix", "My Mix")))
        val state = HomeUiState(
            catalogRows = listOf(catalog), homeRows = rows, heroItems = listOf(item),
            continueWatchingItems = listOf(watching, watching.copy(progress = watching.progress.copy(contentType = "series"))),
            gridItems = listOf(
                GridItem.Hero(listOf(item)),
                GridItem.SectionDivider("Series", "series", "https://addon.test", "addon", "series"),
                GridItem.Content(item, "https://addon.test", "series", "Series", "addon"),
                GridItem.SectionDivider("TV Mix", TvMixHomeCatalog.CATALOG_ID, "", TvMixHomeCatalog.ADDON_ID, TvMixHomeCatalog.TYPE)
            )
        )
        assertSame(state, state.withHomeRowSelection(HomeRowsPreferences()))
        val selected = HomeRowsPreferences(selectedOnly = true, selectedRows = setOf(HomeRowsPreferences.CONTINUE_WATCHING, TvMixHomeCatalog.key))
        val result = state.withHomeRowSelection(selected)

        assertEquals(listOf("movie", "series"), result.continueWatchingItems.map(ContinueWatchingItem::contentType))
        assertEquals(listOf(TvMixHomeCatalog.key), result.homeRows.map(HomeRow::sectionKey))
        assertEquals(listOf(state.gridItems.last()), result.gridItems)
        assertFalse(result.heroSectionEnabled)

        val mix = (rows.last() as HomeRow.Catalog).row
        val presented = ModernHomePresentationState(listOf(
            HeroCarouselRow(MODERN_CONTINUE_WATCHING_ROW_KEY, "Continue Watching", -1, emptyList<ModernCarouselItem>().asStable()),
            HeroCarouselRow(catalogRowKey(catalog), "Series", 0, emptyList<ModernCarouselItem>().asStable()),
            HeroCarouselRow(catalogRowKey(mix), "TV Mix", 1, emptyList<ModernCarouselItem>().asStable())
        ).asStable())
        val visible = presented.withHomeRowSelection(result.homeRows, selected).rows.list
        assertEquals(listOf(MODERN_CONTINUE_WATCHING_ROW_KEY, catalogRowKey(mix)), visible.map(HeroCarouselRow::key))
        assertEquals(0, visible.last().globalRowIndex)
    }
}
