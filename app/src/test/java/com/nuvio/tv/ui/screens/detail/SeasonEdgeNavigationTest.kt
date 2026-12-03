package com.nuvio.tv.ui.screens.detail

import org.junit.Assert.assertEquals
import org.junit.Test

class SeasonEdgeNavigationTest {
    @Test fun specialsFollowNumberedSeasons() {
        assertEquals(listOf(2, 5, 0), seasonTabOrder(listOf(5, 0, 2)))
    }

    @Test fun onlyTheVisibleEdgeOfTheSelectedEpisodeOrderCanChangeSeason() {
        val first = "tvdb:42:part1"
        val last = "tvdb:42:part2"
        for (rtl in listOf(false, true)) {
            assertEquals(1, seasonEdgeDirection(!rtl, rtl, last, first, last))
            assertEquals(-1, seasonEdgeDirection(rtl, rtl, first, first, last))
            assertEquals(0, seasonEdgeDirection(!rtl, rtl, first, first, last))
            assertEquals(0, seasonEdgeDirection(!rtl, rtl, "middle", first, last))
            assertEquals(0, seasonEdgeDirection(rtl, rtl, null, null, null))
        }
    }
}
