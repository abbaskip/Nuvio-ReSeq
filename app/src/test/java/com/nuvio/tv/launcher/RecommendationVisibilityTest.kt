package com.nuvio.tv.launcher

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.domain.model.HomeRowsPreferences
import com.nuvio.tv.domain.model.TvLayoutPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationVisibilityTest {
    private val feed = TvFeed("feed.app.4", "Highlights", emptyList(), placementKey = "channel.highlights")
    private val prefs = mockk<SharedPreferences> {
        every { getBoolean(any(), false) } answers { firstArg<String>() in setOf("channels.1", "feed.app.4.1") }
    }
    private val context = mockk<Context> {
        every { getSharedPreferences("local_tv_controls_v2", Context.MODE_PRIVATE) } returns prefs
    }

    @Test fun explicitHomeChoiceOverridesLegacyLauncherFlagWithoutHidingAppsRow() {
        val original = TvLayoutPreferences()
        assertTrue(context.showsHomeRecommendation(1, feed, original.homeRows))
        assertFalse(context.showsHomeRecommendation(2, feed, original.homeRows))
        val layout = original.withHomeRecommendation(feed.placementKey, false)
        assertFalse(context.showsHomeRecommendation(1, feed, layout.homeRows))
        assertTrue(layout.showsAppRecommendation(feed.placementKey))
    }

    @Test fun appsChoiceSurvivesHomeChangesAndChannelRenumbering() {
        val original = TvLayoutPreferences(homeRows = HomeRowsPreferences(selectedOnly = true),
            appRowsOrder = listOf("next.app", feed.placementKey), hiddenAppRows = setOf("next.app"))
        assertFalse(context.showsHomeRecommendation(1, feed, original.homeRows))
        val hidden = original.withAppRecommendation(feed.placementKey, false)
        val enabled = hidden.withHomeRecommendation(feed.placementKey, true)
        val refreshed = feed.copy(key = "feed.app.99")
        assertFalse(enabled.showsAppRecommendation(refreshed.placementKey))
        assertTrue(context.showsHomeRecommendation(1, refreshed, enabled.homeRows))
        val restored = enabled.withAppRecommendation(refreshed.placementKey, true)
        assertEquals(original.withHomeRecommendation(feed.placementKey, true), restored)
    }
}
