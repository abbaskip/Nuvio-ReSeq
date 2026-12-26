package com.nuvio.tv.core.torrent

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class TorrentSettingsConsentTest {
    @Test fun disabledByDefaultAndMostRecentOptOutWins() = runBlocking {
        withTimeout(10_000) {
            val context = RuntimeEnvironment.getApplication()
            val settings = TorrentSettings(context)
            assertFalse(settings.settings.first().p2pEnabled)
            settings.setP2pEnabled(true)
            settings.settings.first { it.p2pEnabled }
            settings.setP2pEnabled(false)
            assertFalse(settings.settings.first().p2pEnabled)
            settings.setP2pEnabled(true)
            settings.setP2pEnabled(false)
            assertFalse(settings.settings.first().p2pEnabled)

            // A later write confirms that all earlier writes have drained.
            settings.setP2pEnabled(true)
            settings.settings.first { it.p2pEnabled }
            settings.setP2pEnabled(false)
            assertFalse(settings.settings.first().p2pEnabled)

            // A new instance has no in-memory opt-out. Check the persisted value
            // with fresh reads while the asynchronous write finishes, without
            // depending on a change notification during reader startup.
            val reader = TorrentSettings(context)
            while (reader.settings.first().p2pEnabled) delay(10)
            assertFalse(TorrentSettings(context).settings.first().p2pEnabled)
            assertFalse(settings.settings.first().p2pEnabled)
        }
    }
}
