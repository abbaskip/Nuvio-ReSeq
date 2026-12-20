package com.nuvio.tv.launcher

import com.nuvio.tv.livetv.home.RECENT_CHANNELS_FEED
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRowArtworkTest {
    @Test fun wallpaperReplacesRecommendationTilesWithEitherNavigationStyle() {
        for (icons in listOf(false, true)) {
            assertFalse(showAppRowArtwork("next.provider", "tile", wallpaperEnabled = true, showShortcutIcons = icons))
            assertFalse(showAppRowArtwork("apps", null, wallpaperEnabled = true, showShortcutIcons = icons))
            assertTrue(showAppRowArtwork("next.provider", "tile", wallpaperEnabled = false, showShortcutIcons = icons))
        }
    }

    @Test fun themeBackgroundPreservesShortcutAndChannelRules() {
        assertFalse(showAppRowArtwork("apps", null, wallpaperEnabled = false))
        assertTrue(showAppRowArtwork("apps", null, wallpaperEnabled = false, showShortcutIcons = true))
        assertFalse(showAppRowArtwork(RECENT_CHANNELS_FEED, "logo", wallpaperEnabled = false, showShortcutIcons = true))
    }
}
