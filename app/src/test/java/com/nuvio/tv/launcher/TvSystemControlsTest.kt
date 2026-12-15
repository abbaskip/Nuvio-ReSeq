package com.nuvio.tv.launcher

import android.accessibilityservice.AccessibilityService
import org.junit.Assert.*
import org.junit.Test

class TvSystemControlsTest {
    private fun tile(id: String, name: String, pkg: String = "com.swm.live") =
        TvTile(id, name, pkg, io.mockk.mockk<android.content.Intent>())

    @Test fun prefersTvEntryAndRecognisesAnExistingPhoneFavourite() {
        val tv = tile("SetupTvActivity", "7plus")
        val phone = tile("SetupActivity", "7plus")
        val result = mergeLaunchTargets(listOf(tv), listOf(phone, tv))
        assertEquals(tv.id, result.single().id)
        assertTrue(result.single().matches(phone.id))
    }

    @Test fun preservesMusicDistinctPackagesAndOrdinaryOnlyApps() {
        val video = tile("watch", "YouTube", "media")
        val music = tile("listen", "YouTube Music", "media")
        val other = tile("other", "YouTube", "other.package")
        val result = mergeLaunchTargets(listOf(video), listOf(video, music, other))
        assertEquals(setOf(video.id, music.id, other.id), result.map { it.id }.toSet())
    }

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
