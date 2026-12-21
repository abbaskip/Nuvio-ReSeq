package com.nuvio.tv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvNotificationsTest {
    @Test fun notificationPrefersExpandedBodyAndSkipsBlankOrRepeatedLines() {
        assertEquals("Download" to "Ready to play", notificationLines(" Download ", "Ready to play", "Ready"))
        assertEquals("News" to "Story", notificationLines("News", null, "   ", " News ", "Story"))
        assertEquals(null to null, notificationLines(null, " ", null))
        assertEquals(null to "Now playing", notificationLines("", "Now playing"))
    }

    @Test fun longNotificationsAreBounded() {
        val (title, body) = notificationLines("t".repeat(500), "x".repeat(2000))
        assertEquals(180, title?.length)
        assertEquals(600, body?.length)
    }

    @Test fun adbSetupFitsLegacyShellRequestsAndDoesNotOverwriteOtherListeners() {
        for (command in listOf(LocalNavigationAdb.localCommand, LocalNavigationAdb.remoteNavigationCommand,
            LocalNavigationAdb.homeCommand)) {
            assertTrue("shell:$command".toByteArray().size < 4096)
            assertTrue(command.contains("cmd notification allow_listener 'io.github.abbaskip.nuvioreseq/com.nuvio.tv.launcher.TvSessions'"))
            assertFalse(command.contains("put secure enabled_notification_listeners"))
        }
    }

    @Test fun failureToGrantNotificationAccessPreservesTheActualHomeSetupResult() {
        for ((reply, expected) in listOf(
            "RESEQ_DEFAULT" to LocalNavigationAdb.RemoteResult.DefaultHome,
            "RESEQ_REDIRECT" to LocalNavigationAdb.RemoteResult.HomeRedirect,
            "RESEQ_ENABLED" to LocalNavigationAdb.RemoteResult.NavigationEnabled
        )) {
            val success = LocalNavigationAdb.parseRemoteSetup(reply)
            val partial = LocalNavigationAdb.parseRemoteSetup(reply + "_MANUAL")
            assertEquals(expected, success.result)
            assertEquals(expected, partial.result)
            assertFalse(success.manualNotifications)
            assertTrue(partial.manualNotifications)
        }
    }
}
