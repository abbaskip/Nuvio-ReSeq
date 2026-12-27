package com.nuvio.tv.launcher

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.TvHiltTestActivity
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Rule
import org.junit.Test

class LauncherRecommendationsTvTest {
    @get:Rule val compose = createAndroidComposeRule<TvHiltTestActivity>()

    @SdkSuppress(minSdkVersion = 28)
    @Test fun selectOpensRecommendationsAndBackRestoresTheLauncherRow() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(compose.activity.packageName, LISTINGS)
        val entry = FocusRequester()
        val title = compose.activity.getString(R.string.tv_recommendations_title)
        compose.setContent { NuvioTheme { LauncherPanel(entry) } }

        compose.onNode(hasScrollToIndexAction()).performScrollToKey("get-recommendations")
        compose.onNodeWithText("App recommendation size").assertDoesNotExist()
        compose.onNodeWithText(title)
            .performSemanticsAction(SemanticsActions.RequestFocus)
            .assertIsFocused()
            .performKeyInput { pressKey(Key.DirectionCenter) }

        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText("App recommendation size").assertIsFocused()
        compose.onNodeWithText("Streaming apps").assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

        compose.onNodeWithText(title).assertIsFocused()
        compose.onNodeWithText("App recommendation size").assertDoesNotExist()
    }
}
