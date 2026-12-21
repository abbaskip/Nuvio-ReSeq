package com.nuvio.tv.launcher

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class NotificationActionsTest {
    @Test fun physicalArrowsActOnceAndLeaveVerticalNavigationAndBackAlone() {
        val actions = mutableListOf<String>()
        fun send(code: Int, action: Int = KeyEvent.ACTION_DOWN, repeat: Int = 0) =
            handleNoticeKey(KeyEvent(0L, 1L, action, code, repeat), { actions += "open" }, { actions += "clear" })
        for (key in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            assertTrue(send(key))
            assertTrue(send(key, repeat = 1))
            assertTrue(send(key, KeyEvent.ACTION_UP))
        }
        assertFalse(send(KeyEvent.KEYCODE_DPAD_UP))
        assertFalse(send(KeyEvent.KEYCODE_DPAD_DOWN))
        assertFalse(send(KeyEvent.KEYCODE_BACK))
        assertEquals(listOf("open", "clear"), actions)
    }

    private fun StatusBarNotification.row() = TvNotice(key, "Test", postTime, null, null, isClearable)

    @Test fun clearAllOnlyCancelsLiveDismissiblePostsFromTheDrawer() {
        val listener = mockk<NotificationListenerService>()
        fun post(id: String, flags: Int = 0) = mockk<StatusBarNotification> {
            every { key } returns id
            every { postTime } returns 10L
            every { notification } returns Notification().also { it.flags = flags }
            every { isClearable } returns (flags and Notification.FLAG_NO_CLEAR == 0)
        }
        val first = post("first")
        val second = post("second")
        val ongoing = post("ongoing", Notification.FLAG_NO_CLEAR)
        val summary = post("summary", Notification.FLAG_GROUP_SUMMARY)
        val replacement = post("replaced")
        every { listener.getActiveNotifications(any<Array<String>>()) } returns
            arrayOf(first, second, ongoing, summary, replacement, post("new"))
        justRun { listener.cancelNotifications(any()) }
        assertFalse(listener.clearNotices(listOf(ongoing.row())))
        assertTrue(listener.clearNotices(listOf(first.row())))
        assertTrue(listener.clearNotices(listOf(first.row(), second.row(), ongoing.row().copy(clearable = true),
            summary.row(), replacement.row().copy(time = 5L))))
        verify(exactly = 1) { listener.cancelNotifications(arrayOf("first")) }
        verify(exactly = 1) { listener.cancelNotifications(arrayOf("first", "second")) }
        verify(exactly = 2) { listener.cancelNotifications(any()) }
    }

    class Listener : NotificationListenerService()

    @Test fun leftUsesTheNotificationContentActionAndRejectsStalePosts() {
        val app = RuntimeEnvironment.getApplication()
        val listener = Robolectric.buildService(Listener::class.java).create().get()
        val post = Notification().apply {
            contentIntent = PendingIntent.getActivity(app, 42, Intent("test.open").putExtra("item", "episode"),
                PendingIntent.FLAG_IMMUTABLE)
        }
        shadowOf(listener).addActiveNotification(app.packageName, 42, post)
        val row = listener.activeNotifications.single().row()
        assertFalse(listener.openNotice(row.copy(time = row.time - 1)))
        assertNull(shadowOf(app).nextStartedActivity)
        assertTrue(listener.openNotice(row))
        val intent = shadowOf(app).nextStartedActivity
        assertEquals("test.open", intent.action)
        assertEquals("episode", intent.getStringExtra("item"))
    }
}
