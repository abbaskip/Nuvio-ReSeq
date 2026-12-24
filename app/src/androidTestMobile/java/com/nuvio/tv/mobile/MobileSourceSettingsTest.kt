package com.nuvio.tv.mobile

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.nuvio.tv.R
import com.nuvio.tv.core.debrid.DebridProviders
import org.junit.Rule
import org.junit.Test

class MobileSourceSettingsTest {
    @get:Rule val compose = createAndroidComposeRule<MobileActivity>()

    @Test fun openingKeyEntryDoesNotRequireAnAccount() {
        val provider = DebridProviders.visible().first()
        val label = compose.activity.getString(R.string.debrid_api_key_dialog_title, provider.displayName)
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                MaterialTheme { Box(Modifier.width(360.dp)) { MobileDebridSettings() } }
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
        compose.onNodeWithText(label).performTouchInput { click() }
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.action_save)).assertIsNotEnabled()
    }

    @Test fun cancellingConsentLeavesP2pDisabled() {
        val enable = compose.activity.getString(R.string.p2p_consent_enable)
        val cancel = compose.activity.getString(R.string.p2p_consent_cancel)
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                MaterialTheme {
                    Column(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                        MobileP2pSettings(hiltViewModel())
                    }
                }
            }
        }
        val toggle = compose.onNode(hasText(enable) and isToggleable())
        toggle.assertIsOff().performTouchInput { click() }
        compose.onNodeWithText(cancel).performClick()
        toggle.assertIsOff()
    }
}
