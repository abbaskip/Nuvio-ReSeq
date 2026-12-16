package com.nuvio.tv.ui.screens.addon

import org.junit.Assert.*
import org.junit.Test

class DeviceRowOrderTest {
    private fun catalog(name: String, hidden: Boolean = false) = CatalogOrderItem(
        name, name, name, "addon", typeLabel = "TV", isDisabled = hidden,
        canMoveUp = true, canMoveDown = true, canMove = true
    )

    @Test fun roundTripKeepsInterleavedRowsAndIgnoresHiddenCatalogs() {
        val catalogs = listOf(catalog("A"), catalog("disabled", true), catalog("B"))
        val slots = linkedMapOf("top" to -2, "apps" to -1, "news" to 0,
            "feed" to 1, "music" to 1, "last" to Int.MAX_VALUE)
        val merged = mergeDeviceRows(catalogs, slots.map { DeviceRow(it.key, it.key, it.value) })
        assertEquals(listOf("top","Live TV","apps","Continue Watching","news","A","disabled","feed","music","B","last"),
            merged.map { it.catalogName })
        assertEquals(slots.entries.toList(), devicePlacements(merged).entries.toList())
        assertTrue(merged.filter { it.isAnchor }.none { it.canMove })
        assertFalse(merged.first().canMoveUp)
        assertFalse(merged.last().canMoveDown)
        assertEquals(catalogs, mergeDeviceRows(catalogs, emptyList()))
    }

    @Test fun movingAppsBetweenCataloguesUpdatesItsSlot() {
        val rows = mergeDeviceRows(listOf(catalog("A"), catalog("B")), listOf(DeviceRow("apps","Apps",0))).toMutableList()
        rows.add(3, rows.removeAt(2))
        assertEquals(1, devicePlacements(rows)["apps"])
    }
}
