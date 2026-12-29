package com.nuvio.tv.launcher

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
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

    @Test fun blankGoogleTvDashboardServiceDoesNotLightTheBellOrAppearInTheDrawer() {
        val app = RuntimeEnvironment.getApplication()
        val listener = Robolectric.buildService(Listener::class.java).create().get()
        val launcher = "com.google.android.apps.tv.launcherx"
        val channel = "NotificationCenterControlChannel"
        fun dashboardPost(channelId: String = channel) = Notification.Builder(app, channelId).build().apply {
            flags = Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_NO_CLEAR
        }
        val posts = shadowOf(listener)
        posts.addActiveNotification(launcher, 1005, dashboardPost())
        posts.addActiveNotification(launcher, 1002, dashboardPost().apply { flags = 0 })
        for (open in listOf(false, true)) {
            assertEquals(TvNotifications(0, emptyList()), app.notificationSnapshot(listener.activeNotifications, open))
        }

        posts.addActiveNotification(launcher, 2, dashboardPost().apply { extras.putString(Notification.EXTRA_TEXT, "Update available") })
        posts.addActiveNotification(launcher, 3, dashboardPost().apply { flags = 0 })
        posts.addActiveNotification(launcher, 4, dashboardPost("other"))
        posts.addActiveNotification("org.example.other", 5, dashboardPost())
        posts.addActiveNotification(launcher, 6, dashboardPost().apply {
            contentIntent = PendingIntent.getActivity(app, 6, Intent("test.dashboard"), PendingIntent.FLAG_IMMUTABLE)
        })
        val active = listener.activeNotifications
        assertEquals(TvNotifications(5, emptyList()), app.notificationSnapshot(active, open = false))
        val drawer = app.notificationSnapshot(active, open = true)
        assertEquals(5, drawer.count)
        assertEquals(active.filter { it.id in 2..6 }.map { it.key }.toSet(), drawer.entries.map { it.key }.toSet())
    }

    @Test fun tclIdleServicesAreHiddenButConnectionRequestsAndErrorsAreVisible() {
        val app = RuntimeEnvironment.getApplication()
        val listener = Robolectric.buildService(Listener::class.java).create().get()
        fun post(pkg: String, id: Int, title: String? = null, body: String? = null) {
            shadowOf(listener).addActiveNotification(pkg, id, Notification().apply {
                flags = Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_NO_CLEAR
                extras.putCharSequence(Notification.EXTRA_TITLE, title)
                extras.putCharSequence(Notification.EXTRA_TEXT, body)
            })
        }
        val info = "Tap for more information or to stop the app."
        for (id in listOf(16, 221, 135, 21, 1001, 2308)) post("com.tcl.ttvs", id)
        for (id in listOf(10000, 666)) post("com.tcl.ttvs", id, "TCSCore is running", info)
        post("com.tcl.airplay2", 1, "AirPlayLaunchService is running", info)
        post("com.tcl.miracast", 12345544, "Miracast service is running in background")
        for (open in listOf(false, true)) {
            assertEquals(TvNotifications(0, emptyList()), app.notificationSnapshot(listener.activeNotifications, open))
        }
        post("com.tcl.ttvs", 10, "Update failed")
        post("com.tcl.airplay2", 11, "AirPlayLaunchService is running", "Pair a device")
        post("com.tcl.miracast", 12, "Connection request")
        post("org.example.other", 13, "TCSCore is running", info)
        assertEquals(4, app.notificationSnapshot(listener.activeNotifications, false).count)
        assertEquals(4, app.notificationSnapshot(listener.activeNotifications, true).entries.size)
    }

    @Test fun tclSetupKeepsRealAlertsWithoutCountingServicePlaceholders() {
        val app = RuntimeEnvironment.getApplication()
        val listener = Robolectric.buildService(Listener::class.java).create().get()
        val dashboard = "NotificationCenterControlChannel"
        val remote = "com.google.android.tv.remote.service"
        val info = "Tap for more information or to stop the app."
        val open = PendingIntent.getActivity(app, 7, Intent("test.open"), PendingIntent.FLAG_IMMUTABLE)
        fun post(pkg: String, id: Int, title: String?, body: String? = null,
                 channel: String = "service", flags: Int = Notification.FLAG_ONGOING_EVENT,
                 configure: Notification.Builder.() -> Unit = {}) {
            val notice = Notification.Builder(app, channel).setContentTitle(title).setContentText(body)
                .apply(configure).build().apply { this.flags = flags }
            shadowOf(listener).addActiveNotification(pkg, id, notice)
        }
        post(GOOGLE_TV_LAUNCHER, 1002, "Notification centre", channel = dashboard, flags = 0)
        post(GOOGLE_TV_LAUNCHER, 1005, null, "Notification Center", dashboard)
        post(remote, 1, "Android TV Remote Service") { setContentIntent(open) }
        post("com.tcl.ttvs", 2, "title", "text") { setContentIntent(open) }
        val service = Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_NO_CLEAR
        post("com.tcl.showmode", 3, "Showmode is running", info, flags = service) { setContentIntent(open) }
        for (openDrawer in listOf(false, true)) {
            assertEquals(TvNotifications(0, emptyList()), app.notificationSnapshot(listener.activeNotifications, openDrawer))
        }

        post("com.android.vending", 4, "Complete setup by installing apps", "Get the most out of your device", flags = 0)
        post("com.tcl.airplay2", 5, "Set Up Apple AirPlay and HomeKit", flags = 0)
        post(remote, 6, "Android TV Remote Service", "Pair a device")
        post("com.tcl.ttvs", 7, "title", "Update failed")
        post(GOOGLE_TV_LAUNCHER, 8, "Notification centre", "Update available", dashboard)
        post("org.example.other", 9, "title", "text")
        post(remote, 10, "Android TV Remote Service") {
            addAction(Notification.Action.Builder(null, "Pair", open).build())
        }
        post("com.tcl.showmode", 11, "Showmode is running", "Update failed", flags = service)
        post("com.tcl.ttvs", 12, "title", "text") { setFullScreenIntent(open, true) }
        post("org.example.other", 13, "Android TV Remote Service", flags = service)
        val active = listener.activeNotifications
        assertEquals(TvNotifications(10, emptyList()), app.notificationSnapshot(active, false))
        val drawer = app.notificationSnapshot(active, true)
        assertEquals(10, drawer.count)
        assertEquals(active.filter { it.id in 4..13 }.map { it.key }.toSet(), drawer.entries.map { it.key }.toSet())
    }

    @Test fun onlyIdleGoogleCastIsExcludedFromBothBellAndDrawer() {
        val app = RuntimeEnvironment.getApplication()
        val listener = Robolectric.buildService(Listener::class.java).create().get()
        fun post(pkg: String, id: Int, body: String) {
            shadowOf(listener).addActiveNotification(pkg, id, Notification().apply {
                flags = Notification.FLAG_NO_CLEAR
                extras.putCharSequence(Notification.EXTRA_TITLE, "Cast Receiver")
                extras.putCharSequence(Notification.EXTRA_TEXT, body)
            })
        }
        val cast = "com.google.android.apps.mediashell"
        post(cast, 1, "Ready to Cast.")
        for (open in listOf(false, true)) {
            assertEquals(TvNotifications(0, emptyList()), app.notificationSnapshot(listener.activeNotifications, open))
        }
        post(cast, 2, "Casting from Living Room")
        post(cast, 3, "Connection lost")
        post("org.example.other_app", 4, "Ready to Cast.")
        val active = listener.activeNotifications
        assertEquals(TvNotifications(3, emptyList()), app.notificationSnapshot(active, open = false))
        val drawer = app.notificationSnapshot(active, open = true)
        assertEquals(3, drawer.count)
        assertEquals(mapOf("Casting from Living Room" to "Google Cast", "Connection lost" to "Google Cast",
            "Ready to Cast." to "Other App"), drawer.entries.associate { it.text to it.app })
    }

    @Test fun drawerUsesTheInstalledAppLabelAndSmallIcon() {
        val app = RuntimeEnvironment.getApplication()
        val pkg = "org.example.weather"
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                nonLocalizedLabel = "Daily Forecast"
                icon = android.R.drawable.ic_dialog_info
            }
        })
        val listener = Robolectric.buildService(Listener::class.java).create().get()
        shadowOf(listener).addActiveNotification(pkg, 1, Notification())
        val row = app.notificationSnapshot(listener.activeNotifications, open = true).entries.single()
        assertEquals("Daily Forecast", row.app)
        assertNotNull(row.icon)
    }

    @Test fun clearAllOnlyCancelsLiveDismissiblePostsFromTheDrawer() {
        val listener = mockk<NotificationListenerService>()
        fun post(id: String, flags: Int = 0) = mockk<StatusBarNotification> {
            every { packageName } returns "org.example.test"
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
