package com.nuvio.tv.launcher

import android.accessibilityservice.AccessibilityService
import org.junit.Assert.*
import org.junit.Test

class TvSystemControlsTest {
    @Test fun opensOnlyOnePanelWhenTheGoogleTvDashboardIsAvailable() {
        val calls = mutableListOf<Int>()
        assertTrue(openTvDashboard { calls.add(it) })
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), calls)
    }

    @Test fun fallsBackToQuickSettingsAndReportsUnavailableActions() {
        val calls = mutableListOf<Int>()
        assertTrue(openTvDashboard { calls.add(it); it == AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS })
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
            AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS), calls)
        assertFalse(openTvDashboard { false })
    }
}
