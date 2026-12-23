package com.nuvio.tv.launcher

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.screens.settings.SizePreference
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SizePreferenceTvTest {
    @get:Rule val compose = createComposeRule()

    private fun select(label: String) {
        compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.RequestFocus)
            .performKeyInput { pressKey(Key.DirectionCenter) }
    }

    @Test fun choosePresetThenEditOrCancelCustomSize() {
        val size = mutableIntStateOf(100)
        compose.setContent {
            NuvioTheme {
                SizePreference("Tile size", "Test size", size.intValue) { size.intValue = it }
            }
        }
        select("Tile size")
        compose.onNodeWithText("✓  100%").assertIsFocused()
        select("90%")
        compose.runOnIdle { assertEquals(90, size.intValue) }

        fun changeCustom() {
            select("Tile size")
            select("Custom size")
            compose.onNodeWithText("Save").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        }
        changeCustom()
        select("Cancel")
        compose.runOnIdle { assertEquals(90, size.intValue) }
        changeCustom()
        compose.onNodeWithText("Save").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(91, size.intValue) }
        select("Tile size")
        compose.onNodeWithText("✓  Custom size · 91%").assertIsFocused()
    }
}
