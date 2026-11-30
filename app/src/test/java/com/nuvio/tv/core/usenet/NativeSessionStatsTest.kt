package com.nuvio.tv.core.usenet

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeSessionStatsTest {
    @Test fun keepsFirstBodySeparateFromSmoothedProviderLatencyAndRangeWait() {
        val parsed = nativeTransferStats(JSONObject("""{"filledArticles":2,"ranges":[{"startMs":6.5,"firstByteMs":13.9}],
            "providers":[{"server":1,"articles":3,"missing":2,"errors":1,"bytes":700,"ttfbMs":37.2},
                         {"server":0,"articles":8,"bytes":1800,"firstBodyReplyMs":0,"ttfbMs":12}]}"""))
        assertEquals(11L, parsed.fetchedArticles)
        assertEquals(2500L, parsed.decodedBytes)
        assertEquals(7L, parsed.firstReadMs)
        assertEquals(2L, parsed.filledArticles)
        assertEquals(listOf(1, 2), parsed.providers.map { it.number })
        assertEquals(0L, parsed.providers.first().firstReplyMs)
        assertNull(parsed.providers.last().firstReplyMs)
        assertEquals(37.2, parsed.providers.last().smoothedReplyMs!!, 0.01)
        assertEquals(2L, parsed.providers.last().missing)
        assertEquals(1L, parsed.providers.last().failures)
        assertNull(nativeTransferStats(JSONObject("""{"ranges":[{"startMs":0, "firstByteMs":-1}]}""")).firstReadMs)
    }

    @Test fun stalePlaybackRouteRecognizedWithoutGrantingAccessToSessionDiagnostics() {
        val id = "f".repeat(48)
        val route = UsenetEngineUrls.stream("http://127.0.0.1:37641", id, "/stream/$id/BDMV/STREAM/TV clip.m2ts")
        assertTrue(route.endsWith("BDMV/STREAM/TV%20clip.m2ts"))
        assertTrue(UsenetHttpSession.isSessionUrl(route))
        assertFalse(UsenetHttpSession.isSessionUrl(route.replace("127.0.0.1", "example.org")))
        assertFalse(UsenetHttpSession.isSessionUrl(route.replace(":37641", ":99999")))
        assertNull(UsenetEngineUrls.sessionDiagnostics(route))
    }
}
