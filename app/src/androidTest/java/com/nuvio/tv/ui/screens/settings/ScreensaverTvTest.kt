package com.nuvio.tv.ui.screens.settings

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.nuvio.tv.TvHiltTestActivity
import com.nuvio.tv.ui.screens.ambient.AmbientSlide
import com.nuvio.tv.ui.screens.ambient.AmbientSlideshow
import com.nuvio.tv.ui.theme.NuvioTheme
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Rule
import org.junit.Test

class ScreensaverTvTest {
    @get:Rule val compose = createAndroidComposeRule<TvHiltTestActivity>()

    @Test fun remoteReachesPhotoFolderAndSystemChoices() {
        compose.setContent { NuvioTheme { AmbientModeSettingsCard() } }
        compose.onNodeWithText("Screensaver")
            .performSemanticsAction(SemanticsActions.RequestFocus)
            .assertIsFocused()
            .performKeyInput { pressKey(Key.DirectionCenter) }
        val choices = listOf("Catalog artwork", "My photos", "Photo folder", "TV screensaver")
        compose.waitUntil(5_000) { compose.onAllNodes(isFocused() and isSelectable()).fetchSemanticsNodes().isNotEmpty() }
        repeat(choices.lastIndex) {
            compose.onNode(isFocused() and isSelectable()).performKeyInput { pressKey(Key.DirectionUp) }
        }
        choices.forEachIndexed { index, title ->
            val option = compose.onNode(hasText(title) and isSelectable())
            option.assertIsFocused()
            if (index < choices.lastIndex) option.performKeyInput { pressKey(Key.DirectionDown) }
        }
    }

    @Test fun unavailablePhotosReportFailureInsteadOfHoldingABlackScreen() {
        val failed = AtomicBoolean()
        val missing = AmbientSlide("missing", "", "content://invalid.test/missing", null, emptyList())
        compose.setContent {
            NuvioTheme {
                AmbientSlideshow(listOf(missing), onAllFailed = { failed.set(true) })
            }
        }
        compose.waitUntil(5_000) { failed.get() }
    }
}
