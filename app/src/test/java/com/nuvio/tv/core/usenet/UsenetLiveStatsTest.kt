package com.nuvio.tv.core.usenet

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsenetLiveStatsTest {
    @Test fun `aggregate bytes and article counts retain each provider's own latency and refusals`() {
        val stats = nativeTransferStats(JSONObject("""
            {"filledArticles":2,"providers":[
                {"server":1,"articles":20,"bytes":15000000,"missing":0,"errors":1,"ttfbMs":210.0},
                {"server":0,"articles":900,"bytes":700000000,"missing":3,"ttfbMs":84.5,"firstBodyReplyMs":12}
            ],"ranges":[{"startMs":10.0,"firstByteMs":26.0}]}
        """.trimIndent()), listOf("Primary", "Backup"))
        assertEquals(listOf("Primary", "Backup"), stats.providers.map { it.displayName })
        assertEquals(715000000L, stats.decodedBytes)
        assertEquals(920L, stats.fetchedArticles)
        assertEquals(2L, stats.filledArticles)
        assertEquals(16L, stats.firstReadMs)
        assertEquals(listOf(1, 2), stats.providers.map { it.number })
        assertEquals(3L, stats.providers.first().missing)
        assertEquals(1L, stats.providers.last().failures)
        assertEquals(84.5, stats.providers.first().smoothedReplyMs!!, 0.0)
        assertEquals(12L, stats.providers.first().firstReplyMs)
        assertNull(stats.providers.last().firstReplyMs)
    }

    @Test fun `an incomplete report does not attribute an unidentified provider or invent a latency`() {
        val stats = nativeTransferStats(JSONObject("""
            {"providers":[{"bytes":100},{"server":2,"ttfbMs":0,"firstBodyReplyMs":0}],
             "ranges":[{"startMs":9,"firstByteMs":3}]}
        """.trimIndent()))
        assertEquals(0L, stats.decodedBytes)
        assertEquals(3, stats.providers.single().number)
        assertNull(stats.providers.single().smoothedReplyMs)
        assertEquals(0L, stats.providers.single().firstReplyMs)
        assertNull(stats.firstReadMs)
    }
}
