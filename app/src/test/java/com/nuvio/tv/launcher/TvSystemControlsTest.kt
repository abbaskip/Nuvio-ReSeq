package com.nuvio.tv.launcher

import android.accessibilityservice.AccessibilityService
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class TvSystemControlsTest {
    private fun tile(id: String, name: String, pkg: String = "com.swm.live") =
        TvTile(id, name, pkg, io.mockk.mockk<android.content.Intent>())

    @Test fun sizingUsesContinueWatchingAndKeepsCirclesRound() {
        val cw = DpSize(224.dp, 126.dp)
        assertEquals(cw, tileSize(cw, 100, false))
        assertEquals(DpSize(168.dp, 94.5.dp), tileSize(cw, 75, false))
        assertEquals(DpSize(126.dp, 126.dp), tileSize(cw, 100, true))
        assertEquals(DpSize(280.dp, 157.5.dp), tileSize(cw, 200, false))
    }

    @Test fun shortcutOrderAcceptsOldIdsAndPreservesNewApps() {
        val all = tile("all", "All apps", "")
        val tv = tile("tv", "7plus").copy(aliases = setOf("phone"))
        val other = tile("other", "Other")
        val sorted = orderedShortcuts(listOf(all,tv,other), listOf("gone","phone","all"))
        assertEquals(listOf(tv, all, other), sorted)
        assertEquals(listOf(all, other, tv), moveShortcut(sorted, "tv", 2))
        assertEquals(listOf(other, tv, all), moveShortcut(sorted, "other", -1))
    }

    @Test fun packExpandsShortActivityNamesAndMatchesAliases() {
        val key = fullComponent("ComponentInfo{com.swm.live/.Setup}")
        assertEquals("com.swm.live/com.swm.live.Setup", key)
        val app = tile("tv","7plus").copy(aliases = setOf("com.swm.live/.Setup"))
        val pack = PackIndex("pack", listOf("seven"), mapOf(key to "seven"))
        assertEquals("seven", pack.match(app))
        assertNull(pack.match(tile("all","All apps","")))
    }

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
