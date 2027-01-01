package com.nuvio.tv.ui.screens.settings

import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.LocalTouchSettings
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RestartReSeqUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cancelKeepsTheTaskAndConfirmLaunchesExactlyOnce() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val touch = BuildConfig.FLAVOR == "mobile"
        val context = instrumentation.targetContext
        val label = context.getString(R.string.restart_reseq)
        val cancel = context.getString(R.string.action_cancel)
        val question = context.getString(R.string.restart_reseq_question)
        val filter = IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(if (touch) Intent.CATEGORY_LAUNCHER else Intent.CATEGORY_LEANBACK_LAUNCHER)
        }
        compose.setContent {
            NuvioTheme {
                CompositionLocalProvider(LocalTouchSettings provides touch) { RestartReSeqRow() }
            }
        }
        fun choose(node: SemanticsNodeInteraction) {
            if (touch) node.performTouchInput { click() }
            else node.performSemanticsAction(SemanticsActions.RequestFocus)
                .performKeyInput { pressKey(Key.DirectionCenter) }
        }
        // Capture the launch so Android does not tear down the test activity.
        val monitor = instrumentation.addMonitor(filter, null, true)
        try {
            choose(compose.onNodeWithText(label))
            compose.onNodeWithText(question).assertIsDisplayed()
            if (!touch) compose.onNodeWithText(cancel).assertIsFocused()
            choose(compose.onNodeWithText(cancel))
            compose.onNodeWithText(question).assertDoesNotExist()
            assertEquals(0, monitor.hits)
            choose(compose.onNodeWithText(label))
            choose(compose.onNode(hasText(label) and hasAnyAncestor(isDialog())))
            compose.waitForIdle()
            assertEquals(1, monitor.hits)
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }
}
