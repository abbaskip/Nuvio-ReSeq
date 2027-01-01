package com.nuvio.tv.launcher

import android.content.IntentFilter
import android.provider.Settings
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeOverrideRecoveryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lostGrantOffersAndroidSettingsWithoutChangingTheGrant() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        assumeTrue(HomeMode.navigationEnabled(app) == false && HomeMode.current(app) != app.packageName)
        val keys = listOf("home", "override", "restore", HOME_REPAIR_DISMISSED)
        val before = app.tvPrefs.all
        val monitor = instrumentation.addMonitor(IntentFilter(Settings.ACTION_ACCESSIBILITY_SETTINGS), null, true)
        try {
            app.tvPrefs.edit().putBoolean("home", true).putBoolean("override", true)
                .remove("restore").remove(HOME_REPAIR_DISMISSED).apply()
            compose.setContent { NuvioTheme { HomeOverrideRecovery() } }
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Open Accessibility").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Open Accessibility").assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.RequestFocus)
                .performKeyInput { pressKey(Key.DirectionCenter) }
            compose.waitForIdle()
            assertEquals(1, monitor.hits)
            assertEquals(false, HomeMode.navigationEnabled(app))
        } finally {
            instrumentation.removeMonitor(monitor)
            val editor = app.tvPrefs.edit()
            for (key in keys) {
                val old = before[key] as? Boolean
                if (old == null) editor.remove(key) else editor.putBoolean(key, old)
            }
            editor.apply()
        }
    }
}
