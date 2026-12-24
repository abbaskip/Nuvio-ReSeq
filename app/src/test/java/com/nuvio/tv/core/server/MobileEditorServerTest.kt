package com.nuvio.tv.core.server

import com.nuvio.tv.core.streams.StreamBadgeSettings
import fi.iki.elonen.NanoHTTPD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

class MobileEditorServerTest {
    @Test fun editorsUseLoopbackAndServeTheCurrentSettings() {
        checkEditor(DebridFormatterConfigServer.startOnAvailablePort(
            { DebridFormatterSettings("test-title", "description") }, {}, localOnly = true
        ), "test-title")
        checkEditor(StreamBadgeConfigServer.startOnAvailablePort(
            { StreamBadgeSettings() }, {}, localOnly = true
        ), "showFileSizeBadges")
    }

    private fun checkEditor(server: NanoHTTPD?, field: String) {
        requireNotNull(server)
        try {
            assertEquals("127.0.0.1", server.hostname)
            assertTrue(server.listeningPort > 0)
            val settings = URL("http://127.0.0.1:${server.listeningPort}/api/settings").readText()
            assertTrue(settings.contains(field))
        } finally {
            server.stop()
        }
    }
}
