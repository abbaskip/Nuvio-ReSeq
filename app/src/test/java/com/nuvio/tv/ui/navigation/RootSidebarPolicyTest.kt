package com.nuvio.tv.ui.navigation

import com.nuvio.tv.livetv.record.LiveTvRecording
import com.nuvio.tv.livetv.record.RecordingStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootSidebarPolicyTest {
    @Test fun `Recordings menu requires both the preference and recorded video`() {
        val starting = LiveTvRecording(
            id = "1", channelKey = "news", channelName = "News", channelLogo = null,
            title = "Bulletin", startedAtMs = 0, stopAtMs = 60_000, dir = "recordings/1"
        )
        val recording = starting.copy(durationSec = 6.0)
        val saved = recording.copy(status = RecordingStatus.DONE)
        assertFalse(showRecordingsInSidebar(true, emptyList()))
        assertFalse(showRecordingsInSidebar(true, listOf(starting)))
        assertFalse(showRecordingsInSidebar(true, listOf(recording.copy(status = RecordingStatus.FAILED))))
        assertTrue(showRecordingsInSidebar(true, listOf(recording)))
        assertTrue(showRecordingsInSidebar(true, listOf(saved)))
        assertFalse(showRecordingsInSidebar(false, listOf(saved)))
    }

    @Test fun `a retained fullscreen flag cannot disable Home or general navigation`() {
        val roots = rootSidebarRoutes(discoverInSidebar = true, livePlaybackFullscreen = true)
        for (screen in listOf(Screen.Home, Screen.Search, Screen.Library, Screen.Settings, Screen.Discover, Screen.Calendar)) {
            assertTrue("${screen.route} must still have its sidebar and Back handler", screen.route in roots)
        }
        assertFalse(Screen.OnDemand.route in roots)
        assertFalse(Screen.OnDemandSearch.route in roots)
        assertFalse(Screen.LiveTv.route in roots)
        assertFalse(Screen.Sports.route in roots)
    }

    @Test fun `returning to preview restores both playback root sidebars`() {
        val roots = rootSidebarRoutes(discoverInSidebar = true, livePlaybackFullscreen = false)
        assertTrue(Screen.LiveTv.route in roots)
        assertTrue(Screen.Sports.route in roots)
        assertTrue(Screen.Home.route in roots)
    }

    @Test fun `hiding Discover does not remove the other root menus`() {
        for (fullscreen in listOf(false, true)) {
            val roots = rootSidebarRoutes(discoverInSidebar = false, livePlaybackFullscreen = fullscreen)
            assertFalse(Screen.Discover.route in roots)
            assertTrue(Screen.FlickPick.route in roots)
            assertTrue(Screen.Home.route in roots)
            assertTrue(Screen.Settings.route in roots)
            assertTrue(Screen.Recordings.route in roots)
            assertFalse(Screen.SettingsRecordings.route in roots)
        }
    }
}
