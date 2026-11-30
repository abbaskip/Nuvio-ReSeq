package com.nuvio.tv.ui.screens.settings

import android.content.Intent
import android.content.IntentFilter
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.data.simkl.SimklConnectionMode
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SimklTvLinksTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun label(resource: Int) = instrumentation.targetContext.getString(resource)

    private fun assertPhoneLink(url: String) {
        compose.onNodeWithText(url).assertIsDisplayed()
        compose.onNodeWithContentDescription(label(R.string.cd_qr_code)).assertIsDisplayed()
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        compose.onNodeWithText(label(R.string.action_close)).performClick()
    }

    private fun checkBrowserStaysClosed(test: () -> Unit) {
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addDataScheme("http")
            addDataScheme("https")
        }
        val monitor = instrumentation.addMonitor(filter, null, true)
        try {
            test()
            compose.waitForIdle()
            assertEquals(0, monitor.hits)
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun freeAccountPromptCanBeDismissedWithoutOpeningABrowser() = checkBrowserStaysClosed {
        var dismissed = false
        compose.setContent { NuvioTheme { SimklRewatchUpgradeDialog { dismissed = true } } }
        compose.onNodeWithText(label(R.string.settings_tracking_rewatch_pro_description)).assertIsDisplayed()
        assertPhoneLink("https://simkl.com/vip/")
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test fun websiteAndGuideReturnToTheSameSimklPanel() = checkBrowserStaysClosed {
        compose.setContent {
            NuvioTheme {
                SimklAccountDialog(
                    state = SimklSettingsUiState(mode = SimklConnectionMode.CONNECTED, username = "fixture"),
                    onStartConnection = {}, onRetryPolling = {}, onSync = {}, onDisconnect = {}, onDismiss = {}
                )
            }
        }
        compose.onNodeWithText(label(R.string.simkl_visit)).performClick()
        assertPhoneLink("https://simkl.com")
        compose.onNodeWithText(label(R.string.simkl_sync_info_action)).performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(label(R.string.simkl_sync_info_docs)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(label(R.string.simkl_sync_info_docs)).performClick()
        assertPhoneLink("https://api.simkl.org/guides/sync")
        compose.onNodeWithText(label(R.string.simkl_sync_info_docs)).assertIsDisplayed()
    }
}
