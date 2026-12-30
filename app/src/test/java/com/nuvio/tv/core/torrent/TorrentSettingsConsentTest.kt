package com.nuvio.tv.core.torrent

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
            val persisted = settings.setP2pEnabled(false)
            assertFalse(settings.settings.first().p2pEnabled)

            // A fresh reader sees the persisted opt-out after the write completes.
            persisted.join()
            assertFalse(TorrentSettings(context).settings.first().p2pEnabled)
            assertFalse(settings.settings.first().p2pEnabled)
        }
    }
}
