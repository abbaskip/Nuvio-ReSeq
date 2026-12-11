package com.nuvio.tv.livetv.sports

import com.nuvio.tv.core.gemini.GeminiQuota
import com.nuvio.tv.livetv.model.EpgProgram
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GeminiGuideMatchingTest {
    @get:Rule val temporary = TemporaryFolder()
    private val now = 1_793_318_400_000L

    @Test fun `hourly request limit and spacing survive restarting the cache`() {
        val dir = temporary.newFolder()
        var clock = now
        val cache = GeminiGuideCache(dir) { clock }
        repeat(12) {
            assertTrue(cache.reserve())
            assertTrue(cache.reserveOrExplain().orEmpty().contains(if (it == 11) "past hour" else "15 seconds"))
            clock += 15_000
        }
        assertTrue(GeminiGuideCache(dir) { clock }.reserveOrExplain().orEmpty().contains("past hour"))
        clock = now + 61 * 60_000
        assertTrue(GeminiGuideCache(dir) { clock }.reserve())
    }
    @Test fun `rolling daily limit is shared across cache instances`() {
        val dir = temporary.newFolder()
        var clock = now
        repeat(40) { index ->
            clock = now + (index / 12) * 61 * 60_000L + (index % 12) * 15_000
            assertTrue(GeminiGuideCache(dir) { clock }.reserve())
        }
        clock += 15_000
        assertFalse(GeminiGuideCache(dir) { clock }.reserve())
    }
    @Test fun `failed request cooldown persists and a backward clock cannot reset usage`() {
        val dir = temporary.newFolder()
        var clock = now
        val cache = GeminiGuideCache(dir) { clock }
        assertTrue(cache.reserve())
        cache.pause()
        assertFalse(GeminiGuideCache(dir) { clock }.reserve())
        clock += 15 * 60_000
        assertTrue(GeminiGuideCache(dir) { clock }.reserve())
        clock = now - 60_000
        assertFalse(GeminiGuideCache(dir) { clock }.reserve())
    }
    @Test fun `provider cooldown survives restart and shorter pauses cannot cancel it`() {
        val dir = temporary.newFolder()
        var clock = now
        val cache = GeminiGuideCache(dir) { clock }
        cache.pause(GeminiGuideCache.quotaPause(GeminiQuota.parse("7200", clock)), quota = true)
        cache.pause()
        clock += 3_600_000
        val blocked = GeminiGuideCache(dir) { clock }.reserveOrExplain(discovery = true).orEmpty()
        assertTrue(blocked.contains("your AI provider limited an earlier request"))
        assertTrue(blocked.contains("Try again at"))
        clock += 3_600_000
        assertTrue(cache.reserve())
        assertFalse(cache.reserve(discovery = true))
        assertEquals(3_600_000L, GeminiGuideCache.quotaPause(GeminiQuota.parse(null, now)))
        val until = java.time.Instant.ofEpochMilli(now + 7_200_000L).atZone(java.time.ZoneOffset.UTC)
            .format(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
        assertEquals(7_200_000L, GeminiGuideCache.quotaPause(GeminiQuota.parse(until, now)))
        val daily = """{"error":{"details":[{"violations":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel"}]},{"retryDelay":"5s"}]}}"""
        assertTrue(GeminiQuota.parse(null, now, daily).message.contains("daily"))
        val perMinute = daily.replace("PerDay", "PerMinute")
        assertTrue(GeminiQuota.parse(null, now, perMinute).message.contains("per-minute"))
        assertTrue(GeminiQuota.parse(null, now, """{"error":{"message":"Quota exceeded, limit: 0, model: test"}}""").message.contains("zero quota"))
        assertTrue(GeminiQuota.parse(null, now, "unstructured response").message.contains("HTTP 429"))
        val pacific = java.time.ZoneId.of("America/Los_Angeles")
        val reset = java.time.Instant.ofEpochMilli(now).atZone(pacific).toLocalDate().plusDays(1).atStartOfDay(pacific)
        assertEquals(reset.toInstant().toEpochMilli() - now, GeminiGuideCache.quotaPause(GeminiQuota.parse(null, now, daily)))
        val minute = """{"error":{"details":[{"retryDelay":"3600s"}]}}"""
        assertEquals(3_600_000L, GeminiGuideCache.quotaPause(GeminiQuota.parse(null, now, minute)))
    }

    @Test fun `an interrupted ledger write cannot give the app a second daily budget`() {
        val dir = temporary.newFolder()
        val ledger = java.io.File(dir, "gemini-guide-usage.json").apply { writeText("{"); setLastModified(now) }
        assertFalse(GeminiGuideCache(dir) { now + 60_000 }.reserve())
        assertTrue(GeminiGuideCache(dir) { ledger.lastModified() + 86_400_000 }.reserve())
    }

    @Test fun `decisions are profile scoped content keyed and expire`() {
        val dir = temporary.newFolder()
        var clock = now
        val cache = GeminiGuideCache(dir) { clock }
        cache.put(1, "fingerprint", GuideMatchDecision.MATCH)
        assertEquals(GuideMatchDecision.MATCH, GeminiGuideCache(dir) { clock }.get(1, "fingerprint"))
        assertNull(cache.get(2, "fingerprint"))
        assertNull(cache.get(1, "different-input"))
        clock += 3 * 24 * 60 * 60_000L
        assertNull(cache.get(1, "fingerprint"))
    }
    @Test fun `guide verification data excludes stream urls credentials and opaque identifiers`() {
        val event = SportsEvent("public-id", "basketball/nba", now, true, GameState.PRE, "Lakers at Clippers", null, null, null, null)
        val programme = EpgProgram(now, now + 3_600_000, "NBA Basketball",
            description = "LAL @ LAC https://username:password@private.example/live?token=abcdefghijklmnopqrstuvwxyz0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ")
        val data = GeminiGuideInput.data(event, programme)
        assertFalse(data.toString().contains("username"))
        assertFalse(data.toString().contains("password"))
        assertFalse(data.toString().contains("private.example"))
        assertEquals(GeminiGuideInput.key(data), GeminiGuideInput.key(data))
        assertNotEquals(GeminiGuideInput.key(data), GeminiGuideInput.key(GeminiGuideInput.data(event, programme.copy(title = "Different fixture"))))
    }
    @Test fun `only explicit structured decisions are accepted`() {
        fun response(value: String) = """{"candidates":[{"content":{"parts":[{"text":"{\"decision\":\"$value\"}"}]}}]}"""
        fun decision(value: String) = GeminiGuideInput.decisionText(
            com.nuvio.tv.core.gemini.AiReply(com.nuvio.tv.core.gemini.AiProvider.GEMINI, response(value)).text()
        )
        assertEquals(GuideMatchDecision.MATCH, decision("match"))
        assertEquals(GuideMatchDecision.DIFFERENT, decision("different"))
        assertEquals(GuideMatchDecision.UNCERTAIN, decision("uncertain"))
        assertTrue(runCatching { decision("yes") }.isFailure)
    }
}
