package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NextUpEpisodeEligibilityTest {

    @Test
    fun `exact airtime and plain dates use the local clock`() {
        val clock = java.time.Clock.fixed(java.time.Instant.parse("2026-12-24T04:00:00Z"), java.time.ZoneId.of("Australia/Sydney"))
        assertTrue(isNextUpEpisodeUnaired("2026-12-24T15:00:01+11:00", clock))
        assertFalse(isNextUpEpisodeUnaired("2026-12-24T15:00:00+11:00", clock))
        assertFalse(isNextUpEpisodeUnaired("2026-12-24", clock))
    }

    private val today: LocalDate = LocalDate.of(2026, 8, 19)

    @Test
    fun `a past date is aired`() {
        assertFalse(isNextUpEpisodeUnaired(today.minusDays(1), today))
    }

    @Test
    fun `an episode airing today is aired`() {
        assertFalse(isNextUpEpisodeUnaired(today, today))
    }

    @Test
    fun `a future date is unaired`() {
        assertTrue(isNextUpEpisodeUnaired(today.plusDays(1), today))
    }

    @Test
    fun `a missing date is unaired rather than aired`() {
        assertTrue(isNextUpEpisodeUnaired(null, today))
    }
}
