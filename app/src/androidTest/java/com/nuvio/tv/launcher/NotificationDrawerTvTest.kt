package com.nuvio.tv.launcher

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.DrawerItem
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.navigation.TopNavigationScaffold
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationDrawerTvTest {
    @get:Rule val compose = createComposeRule()

    @Test fun arrowsAndClearAllKeepFocusOnTheRemainingNotifications() {
        val entries = mutableStateOf(listOf("First", "Second", "Third", "Ongoing").map {
            TvNotice(it, "Test", 1L, it, null, clearable = it != "Ongoing")
        })
        val cleared = mutableListOf<List<String>>()
        var opened: String? = null
        val visible = mutableStateOf(true)
        compose.setContent {
            NuvioTheme {
                if (visible.value) NotificationDrawer(
                    TvNotifications(entries.value.size, entries.value),
                    onOpen = { opened = it.key; true },
                    onClear = { items ->
                        cleared += items.map { it.key }
                        entries.value = entries.value - items.toSet()
                        true
                    }
                ) { visible.value = false }
            }
        }
        fun row(title: String) = compose.onNode(isFocused() and hasAnyDescendant(hasText(title)))
        row("First").performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("First").assertDoesNotExist()
        row("Second").performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Clear all").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("Clear all").assertDoesNotExist()
        row("Ongoing").performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("Notifications").assertDoesNotExist()
        assertEquals(listOf(listOf("First"), listOf("Second", "Third")), cleared)
        assertEquals("Ongoing", opened)
    }

    @Test fun launcherBellTracksAccessAndLivePostsAndReturnsFocusOnBack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(Build.HARDWARE in listOf("ranchu", "goldfish") && Build.VERSION.SDK_INT >= 30)
        assumeTrue(context.packageName.endsWith(".iptvdebug") && !context.hasNotificationAccess())
        val original = context.tvPrefs.all["home"] as? Boolean
        val originalPill = context.tvPrefs.all[NOTIFICATION_PILL] as? Boolean
        val tag = "reseq-test-" + android.os.SystemClock.elapsedRealtime()
        val component = context.packageName + "/com.nuvio.tv.launcher.TvSessions"
        fun shell(command: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
        }
        fun waitFor(text: String) {
            compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        }
        val bell = hasContentDescription("Notifications", substring = true)
        try {
            context.flagSet("home", false)
            compose.setContent {
                NuvioTheme {
                    TopNavigationScaffold(
                        route = Screen.Home.route, rootRoutes = setOf(Screen.Home.route), modernHome = true,
                        items = listOf(DrawerItem(Screen.Home.route, "Home"), DrawerItem(Screen.Settings.route, "Settings")),
                        profileName = "TV", profileColor = "#4266A0", avatarUrl = null,
                        onProfile = {}, onNavigate = {}, onExit = {}, status = {}
                    ) { Box(Modifier.fillMaxSize()) }
                }
            }
            compose.onNode(bell).assertDoesNotExist()
            compose.runOnIdle {
                context.flagSet(NOTIFICATION_PILL, false)
                context.flagSet("home", true)
            }
            compose.onNode(bell).assertDoesNotExist()
            compose.runOnIdle { context.flagSet(NOTIFICATION_PILL, true) }
            compose.onNode(bell).assertExists()
            compose.onNodeWithContentDescription("Settings").performSemanticsAction(SemanticsActions.RequestFocus)
                .performKeyInput { pressKey(Key.DirectionLeft) }
            compose.onNode(bell).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            waitFor("Notification access")
            shell("cmd notification post -t Forecast $tag Sunny")
            shell("cmd notification allow_listener " + component)
            waitFor("Sunny")
            shell("cmd notification post -t Forecast $tag Rain")
            waitFor("Rain")
            compose.onNodeWithText("Sunny").assertDoesNotExist()
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Notifications").fetchSemanticsNodes().isEmpty() }
            compose.onNode(bell).assertIsFocused()
            compose.runOnIdle { context.flagSet("home", false) }
            compose.onNode(bell).assertDoesNotExist()
        } finally {
            val listener = TvSessions::class.java.getDeclaredField("active").apply { isAccessible = true }.get(null) as? TvSessions
            listener?.activeNotifications?.firstOrNull { it.tag == tag && it.packageName == "com.android.shell" }
                ?.let { listener.cancelNotification(it.key) }
            shell("cmd notification disallow_listener " + component)
            if (originalPill == null) context.tvPrefs.edit().remove(NOTIFICATION_PILL).apply()
            else context.flagSet(NOTIFICATION_PILL, originalPill)
            if (original == null) context.tvPrefs.edit().remove("home").apply() else context.flagSet("home", original)
        }
    }
}
