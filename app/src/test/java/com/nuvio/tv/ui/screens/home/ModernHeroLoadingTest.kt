package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PLACEHOLDER_IMAGE_URL
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.*
import org.junit.Test

class ModernHeroLoadingTest {
    private val card = HeroPreview(
        title = "Catalog title", logo = "logo", description = "Overview",
        contentTypeText = "Movie", yearText = "2026", imdbText = "7.5",
        genres = listOf("Comedy").asStable(), poster = "poster", backdrop = "scene", imageUrl = "card"
    )
    private val partial = MetaPreview(
        id = "one", type = ContentType.MOVIE, name = "", poster = "poster",
        posterShape = PosterShape.POSTER, background = null, logo = null, description = " ",
        releaseInfo = null, imdbRating = null, genres = emptyList()
    )

    @Test fun pendingMetadataLeavesCatalogDetailsAndArtAvailable() {
        assertSame(card, card.withEnrichment(null))
        assertEquals("scene", card.withEnrichment(null).backdropImage)
    }

    @Test fun featuredArtworkWinsEvenWhenThePosterUsesTheSameImage() {
        val shared = card.copy(backdrop = "poster", frozenBackdropUrl = "poster")
        assertEquals("poster", shared.heroBackdrop(wallpaperEnabled = true, featured = true))
        assertNull(shared.heroBackdrop(wallpaperEnabled = true, featured = false))
        assertEquals("poster", shared.heroBackdrop(wallpaperEnabled = false, featured = false))
        assertEquals("scene", card.heroBackdrop(wallpaperEnabled = true, featured = false))
    }

    @Test fun incompleteResponseKeepsAvailableFieldsAndDoesNotDowngradeBackdropToPoster() {
        assertEquals(card, card.withEnrichment(partial))
        val update = card.withEnrichment(partial.copy(background = "wide", logo = "localized", name = "Title"))
        assertEquals("wide", update.backdropImage)
        assertEquals("Title", update.title)
        assertEquals("localized", update.logo)
        assertEquals("Overview", update.description)
    }

    @Test fun missingArtUsesOnlyTheFocusedCardsImages() {
        val noScene = card.copy(backdrop = PLACEHOLDER_IMAGE_URL)
        assertEquals("card", noScene.backdropImage)
        assertEquals("poster", noScene.copy(imageUrl = null).backdropImage)
        assertNull(noScene.copy(imageUrl = null, poster = null).backdropImage)
    }

    @Test fun singlePressIsNotMistakenForRapidScrolling() {
        assertFalse(isRapidHeroMove(true, 0, 100))
        assertFalse(isRapidHeroMove(true, 100, 800))
        assertFalse(isRapidHeroMove(false, 800, 880))
        assertTrue(isRapidHeroMove(true, 880, 950))
    }
}
