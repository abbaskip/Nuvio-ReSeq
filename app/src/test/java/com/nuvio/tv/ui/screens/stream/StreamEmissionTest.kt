package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.components.orderedSourceChips
import org.junit.Assert.*
import org.junit.Test

class StreamEmissionTest {
    @Test fun lateAioResultsTakeTheirSavedPositionsInTheSourceRow() {
        val order = listOf("AIO 1", "AIO 2", "Direct Usenet", "IPTV")
        val initial = listOf("Server", "Direct Usenet", "IPTV").map { SourceChipItem(it, SourceChipStatus.LOADING) }
        val partial = orderedSourceChips(initial, order, listOf("Direct Usenet", "AIO 2"))
        assertEquals(listOf("Server", "AIO 2", "Direct Usenet", "IPTV"), partial.map { it.name })
        val complete = orderedSourceChips(partial, order, listOf("AIO 1", "IPTV"))
        assertEquals(listOf("Server") + order, complete.map { it.name })
        assertEquals(SourceChipStatus.LOADING, complete.first().status)
        assertTrue(complete.drop(1).all { it.status == SourceChipStatus.SUCCESS })
    }

    @Test fun syncedOrderReordersVisibleManualResultsAndPreservesSelectionAndPagination() {
        val first = Stream("First result", null, null, "https://example.test/1", null, null,
            null, null, null, "First", null)
        val second = first.copy(addonName = "Second")
        val original = listOf(first, second)
        val state = StreamScreenUiState(addonStreams = original.map { AddonStreams(it.addonName, null, listOf(it)) },
            allStreams = original, filteredStreams = listOf(first), availableAddons = listOf("First", "Second"),
            sourceChips = listOf("First", "Loading", "Second").map { SourceChipItem(it, SourceChipStatus.LOADING) })
        val order = listOf("Second", "First", "Loading")
        val updated = state.withManualSourceOrder(order, emptySet()) { assertEquals(listOf(second, first), it) }
        assertEquals(listOf("Second", "First"), updated.availableAddons)
        assertEquals(order, updated.sourceChips.map { it.name })
        assertEquals(listOf(second), updated.filteredStreams)
        assertEquals(listOf(second, first), updated.allStreams)
        val selected = state.copy(selectedAddonFilter = "First").withManualSourceOrder(order, emptySet()) {
            assertEquals(listOf(first), it)
        }
        assertEquals("First", selected.selectedAddonFilter)
        assertEquals(listOf(first), selected.filteredStreams)
    }

    @Test fun preservesOrderLatestStreamFieldsAndSourceSpecificBadges() {
        val original = Stream("1080p", "Old title", null, "http://localhost/movie", null, null,
            null, null, null, "First", null, badges = listOf(StreamBadge("Cached")))
        val incoming = original.copy(title = "Updated title", badges = emptyList())
        val other = incoming.copy(addonName = "Second")
        val fresh = incoming.copy(badges = listOf(StreamBadge("Fresh")))
        val result = prepareStreamEmission(listOf(AddonStreams("Second", null, listOf(other)),
            AddonStreams("First", null, listOf(incoming, fresh))), listOf("First", "Second"), emptySet(),
            listOf(original)) { streams -> streams.first() }
        assertEquals(listOf("First", "Second"), result.groups.map { it.addonName })
        assertEquals(listOf(incoming.copy(badges = original.badges), fresh, other), result.streams)
        assertSame(result.streams.first(), result.selection)
    }
}
