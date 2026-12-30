package com.nuvio.tv.domain.model

import com.nuvio.tv.core.sync.LocalHomeCatalogSettingsState
import com.nuvio.tv.core.sync.buildHomeCatalogSyncPayload
import com.nuvio.tv.ui.screens.search.discoveryMix
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CustomCatalogTest {
    private val list = CustomCatalog("weekend", "Weekend", true, 1)
    private fun show(id: Int) = MetaPreview(
        id = "tmdb:$id", type = ContentType.SERIES, name = "Show $id", poster = null,
        posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
        releaseInfo = "2020", imdbRating = null, genres = emptyList(), sourceAddonBaseUrl = "private-source"
    )

    @Test fun exactSelectionSurvivesRoundTripAndAppearsAsDirectPosterRow() {
        val shows = (1..50).map(::show).reversed()
        val saved = list.append(shows + shows, mapOf("tmdb:50" to "Great fit"), 2)
        val json = Json.encodeToString(CatalogDocument(1, listOf(saved)))
        assertFalse(json.contains("private-source"))
        val restored = Json.decodeFromString<CatalogDocument>(json).lists.single()
        val row = restored.row()
        assertEquals(shows.map { it.id }, row.items.map { it.id })
        assertEquals("Great fit", row.items.first().description)
        assertEquals(list.key, row.legacyKey())
        assertTrue(isStandaloneHomeRowKey(row.legacyKey()))
        assertFalse(row.hasMore)
        assertEquals(restored, restored.append(shows, emptyMap(), 3))
    }

    @Test fun independentEditsMergeWithoutDuplicatesOrResurrection() {
        val base = list.append(listOf(show(1)), emptyMap(), 2)
        val a = base.append(listOf(show(2)), emptyMap(), 3)
        val b = base.copy(name = "New name", renamed = 4, titles = base.titles.map { it.copy(removed = true) })
            .append(listOf(show(3)), emptyMap(), 5)
        val merged = a.merge(b)
        assertEquals(merged, b.merge(a))
        assertEquals(merged, merged.merge(base))
        assertEquals("New name", merged.name)
        assertEquals(listOf("tmdb:2", "tmdb:3"), merged.active.map { it.id })
        assertEquals(3, merged.append(listOf(show(1)), emptyMap(), 2).merge(b).active.size)
        assertTrue(merged.merge(base.copy(deleted = true)).active.isEmpty())
    }

    @Test fun retainsCustomSettingsAndExcludesTitlesFromSharedHomePayload() {
        val state = LocalHomeCatalogSettingsState(orderKeys = listOf(list.key), disabledKeys = setOf(list.key))
        val entry = buildHomeCatalogSyncPayload(emptyList(), emptyList(), state).items.single()
        assertEquals(CUSTOM_CATALOG_ADDON, entry.addonId)
        assertEquals("series", entry.type)
        assertFalse(entry.enabled)
        assertEquals(listOf("row", list.key), TvMixHomeCatalog.retainPosition(listOf("row"), listOf("row", list.key)))
    }

    @Test fun mixUsesSeriesOnlyAndPreservesSelectionAndMode() {
        val mode = TvMixPlayMode.SHUFFLE_UNWATCHED
        val mix = discoveryMix("Weekend", listOf(show(3), show(1), show(3)), mode)
        assertEquals(mode, mix.effectiveDefault)
        assertEquals(listOf("tmdb:3", "tmdb:1"), mix.shows.map { it.id })
        val movie = show(2).copy(type = ContentType.MOVIE)
        assertTrue(runCatching { discoveryMix("Weekend", listOf(movie), mode) }.isFailure)
        assertTrue(runCatching { list.append(listOf(movie), emptyMap(), 5) }.isFailure)
    }

    @Test fun laterOfflinePauseCannotRestoreAnEarlierBatch() {
        val rule = LiveCatalog("Series", DiscoveryQuery(television = true), CatalogInterval.WEEKLY, 2)
        val original = CatalogDocument(1, emptyList()).editLists(2) {
            it.add(list.append(listOf(show(1)), emptyMap(), 2).copy(live = rule))
        }
        val fresh = original.editLists(3) {
            it[0] = it[0].refreshedWith(listOf(show(2)), emptyMap(), 3)
        }
        val pause = original.editLists(4) { it[0] = it[0].copy(live = rule.copy(paused = true)) }
        val merged = fresh.merge(pause)
        assertEquals(merged, pause.merge(fresh))
        assertEquals(merged, merged.merge(pause))
        val result = merged.managedLists().single()
        assertEquals(listOf("tmdb:2"), result.active.map { it.id })
        assertEquals(rule.copy(paused = true, refreshed = 3), result.live)
    }

    @Test fun incompatibleDocumentsCannotBeOverwritten() {
        assertTrue(runCatching { Json.decodeFromString<CatalogDocument>("""{"version":2,"lists":[]}""") }.isFailure)
        assertTrue(runCatching { CatalogDocument(1, listOf(list, list)) }.isFailure)
    }
}
