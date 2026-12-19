package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ModernHomeLayoutTest {
    @Test fun ordinaryBrowsingKeepsTheNextRowPreview() {
        for (height in listOf(281.dp, 265.dp)) {
            assertEquals(height, modernRowsHeight(height, 200.dp, showingFeatured = false, lastRow = false))
        }
    }

    @Test fun featureUsesTheSpaceBelowThePostersAndLeavesRoomForFocus() {
        val height = modernRowsHeight(281.dp, 222.dp, showingFeatured = true, lastRow = false)
        assertEquals(238.dp, height)
        assertEquals(height, modernRowsHeight(281.dp, 222.dp, showingFeatured = false, lastRow = true))
        assertEquals(237.dp, modernRowsHeight(281.dp, 160.dp, showingFeatured = true, lastRow = true))
    }

    @Test fun tallRowsAndLabelsLimitHowFarThePostersMove() {
        assertEquals(270.dp, modernRowsHeight(281.dp, 254.dp, showingFeatured = true, lastRow = true))
        assertEquals(281.dp, modernRowsHeight(281.dp, 300.dp, showingFeatured = true, lastRow = true))
    }
}
