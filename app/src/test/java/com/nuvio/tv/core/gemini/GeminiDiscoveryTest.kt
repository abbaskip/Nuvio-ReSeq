package com.nuvio.tv.core.gemini

import com.nuvio.tv.core.tmdb.TmdbCredentialAccess
import com.nuvio.tv.core.tmdb.TmdbCredentialStore
import com.nuvio.tv.data.repository.DiscoveryException
import com.nuvio.tv.data.repository.DiscoveryFailure
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GeminiDiscoveryTest {
    private val credential = AiCredential(AiProvider.GEMINI, "fixture")

    private val tmdb = mockk<TmdbCredentialStore> {
        every { changes } returns MutableStateFlow(0L)
        every { access(1) } returns TmdbCredentialAccess(1, 0, "fixture")
    }

    private fun recommendations(transport: AiTransport, revision: MutableStateFlow<Long> = MutableStateFlow(0L)): GeminiDiscovery {
        val account = mockk<AiAccount> {
            every { activeProfile } returns MutableStateFlow(1)
            every { revisions } returns revision
            every { key(1) } returns credential
        }
        return GeminiDiscovery(account, transport, tmdb)
    }

    private fun reply(text: String, finish: String = "STOP") = AiReply(AiProvider.GEMINI,
        """{"candidates":[{"finishReason":"$finish","content":{"parts":[{"text":${JsonPrimitive(text)}}]}}]}""")

    private val valid = """{"catalogName":"Mind Games","mediaType":"tv","titles":[{"name":"The Devil's Plan","year":2023,"reason":"Strategy"}]}"""

    @Test fun fencedJsonAndTrailingCommasNeedNoSecondRequest() = runTest {
        val transport = mockk<AiTransport>()
        val payload = slot<AiPrompt>()
        coEvery { transport.request(capture(payload), credential, any()) } returns
            reply("```json\n" + valid.replace("}]", "},]") + "\n```")
        val result = recommendations(transport).recommendTitles("Korean brain survival", true, 1)
        assertEquals("The Devil's Plan", result.titles.single().name)
        assertEquals("Mind Games", result.name)
        val schema = payload.captured.schema!!
        assertTrue(JsonPrimitive("titles") in schema.getValue("required").jsonArray)
        assertTrue(payload.captured.json)
        coVerify(exactly = 1) { transport.request(any(), any(), any()) }
    }

    @Test fun incompleteOrMalformedGeminiAnswerGetsOneRecoveryRequest() = runTest {
        for (bad in listOf(reply(valid, "MAX_TOKENS"), reply(valid.dropLast(5)), reply("[]"),
            reply("""{"mediaType":"tv","titles":[null]}"""), reply("""{"mediaType":"tv"}"""))) {
            val transport = mockk<AiTransport>()
            coEvery { transport.request(any(), credential, any()) } returnsMany listOf(bad, reply(valid))
            val result = recommendations(transport).recommendTitles("Korean brain survival", true, 1)
            assertEquals(2023, result.titles.single().year)
            assertTrue(result.television)
            coVerify(exactly = 2) { transport.request(match { it.input == "Korean brain survival" }, credential, any()) }
        }
    }

    @Test fun repeatedBadFormatStopsAndDoesNotEchoResponse() = runTest {
        val transport = mockk<AiTransport>()
        coEvery { transport.request(any(), credential, any()) } returns reply("private response")
        val failure = runCatching { recommendations(transport).recommendTitles("private input", true, 1) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        assertFalse(failure!!.message!!.contains("private"))
        coVerify(exactly = 2) { transport.request(any(), any(), any()) }
    }

    @Test fun quotaErrorsAndCredentialChangesAreNeverRetried() = runTest {
        val transport = mockk<AiTransport>()
        val quota = java.io.IOException("HTTP 429")
        coEvery { transport.request(any(), credential, any()) } throws quota
        val revision = MutableStateFlow(0L)
        val service = recommendations(transport, revision)
        val failure = runCatching { service.recommendTitles("topic", true, 1) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        assertEquals(quota.message, failure?.message)
        coVerify(exactly = 1) { transport.request(any(), any(), any()) }
        coEvery { transport.request(any(), credential, any()) } coAnswers { revision.value++; reply("invalid") }
        assertTrue(runCatching { service.recommendTitles("topic", true, 1) }.isFailure)
        coVerify(exactly = 2) { transport.request(any(), any(), any()) }
    }

    @Test fun genuineEmptyResultIsNotRetried() = runTest {
        val transport = mockk<AiTransport>()
        coEvery { transport.request(any(), credential, any()) } returns reply("""{"mediaType":"tv","titles":[]}""")
        assertTrue(recommendations(transport).recommendTitles("topic", true, 1).titles.isEmpty())
        coVerify(exactly = 1) { transport.request(any(), any(), any()) }
    }

    @Test fun missingProfileTmdbKeyBlocksBothCatalogRequestsBeforeGemini() = runTest {
        every { tmdb.access(2) } returns TmdbCredentialAccess(2, 0, "")
        val account = mockk<AiAccount> {
            every { activeProfile } returns MutableStateFlow(2)
            every { revisions } returns MutableStateFlow(0L)
        }
        val transport = mockk<AiTransport>()
        val service = GeminiDiscovery(account, transport, tmdb)
        val advanced = runCatching { service.recommendTitles("Comedy", false, 2) }.exceptionOrNull()
        val mood = runCatching { service.suggestTitles("Comedy", 2) }.exceptionOrNull()
        for (error in listOf(advanced, mood)) {
            assertEquals(DiscoveryFailure.CONFIGURATION, (error as? DiscoveryException)?.failure)
        }
        coVerify(exactly = 0) { transport.request(any(), any(), any()) }
    }

    @Test fun releaseDecadesAndKeywordArraysBecomeEditableDiscoverFilters() {
        val expected = com.nuvio.tv.domain.model.DiscoveryQuery(keywords = "christmas", dateFrom = "1990-01-01", dateTo = "1999-12-31")
        for (spoken in listOf("90s Christmas movies", "Nineties Xmas films", "Christmas movies from the ’90s")) {
            assertEquals(spoken, expected, holidayReleaseQuery(spoken, 2026))
        }
        val nyc = requireNotNull(holidayReleaseQuery("Christmas movies set in NYC in the 90s"))
        assertEquals(nyc, holidayReleaseQuery("90s Christmas movie set in New York City"))
        assertEquals(nyc.copy(dateFrom = "", dateTo = ""), holidayReleaseQuery("Christmas in NYC"))
        assertNull(holidayReleaseQuery("Christmas movies set in the 90s"))
        assertNull(holidayReleaseQuery("90s Christmas movies under 90 minutes"))
    }

    @Test fun catalogMoodPicksKeepTwentyFiveValidMoviesInGeminiOrderFromOneResponse() = runTest {
        val account = mockk<AiAccount> {
            every { activeProfile } returns MutableStateFlow(1)
            every { revisions } returns MutableStateFlow(0L)
            every { key(1) } returns credential
        }
        val titles = buildJsonArray {
            add(JsonNull)
            repeat(45) { i ->
                val movie = buildJsonObject { put("name", "Film $i"); put("year", 1992); put("reason", "Fits the theme") }
                add(movie)
                add(movie)
            }
        }
        val answer = buildJsonObject { put("titles", titles) }.toString()
        val payload = slot<AiPrompt>()
        val transport = mockk<AiTransport>()
        coEvery { transport.request(capture(payload), credential, any()) } returns AiReply(AiProvider.GEMINI, buildJsonObject {
            put("candidates", buildJsonArray { add(buildJsonObject {
                put("content", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", answer) }) }) })
            }) })
        }.toString())
        val films = GeminiDiscovery(account, transport, tmdb).suggestTitles("Christmas in NYC", 1)
        assertEquals((0 until 25).map { "Film $it" }, films.map { it.name })
        assertTrue(payload.captured.toString().contains("10 to 25"))
        coVerify(exactly = 1) { transport.request(any(), any(), any()) }
    }

    @Test fun recommendationsPassTheWholePromptAndRetainAnExplainedDateException() = runTest {
        val account = mockk<AiAccount> {
            every { activeProfile } returns MutableStateFlow(1)
            every { revisions } returns MutableStateFlow(0L)
            every { key(1) } returns credential
        }
        val modelText = """{"catalogName":"Weekend Shows","mediaType":"tv","titles":[{"name":"A series","year":2014,"reason":"Excellent fit although it premiered 12 years ago."}]}"""
        val payload = slot<AiPrompt>()
        val transport = mockk<AiTransport>()
        coEvery { transport.request(capture(payload), credential, any()) } returns AiReply(AiProvider.GEMINI, buildJsonObject {
            put("candidates", buildJsonArray { add(buildJsonObject {
                put("content", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", modelText) }) }) })
            }) })
        }.toString())
        val service = GeminiDiscovery(account, transport, tmdb)
        for (prompt in listOf("Hollywood rom coms from the last twenty years", "blockbuster bingworthy TV series from the past ten years")) {
            val result = service.recommendTitles(prompt, false, 1)
            assertEquals(prompt, payload.captured.input)
            assertTrue(result.television)
            assertEquals("Weekend Shows", result.name)
            assertTrue(payload.captured.instruction.contains("aim for 35"))
            assertTrue(payload.captured.instruction.contains("25 to 50"))
            assertEquals("Excellent fit although it premiered 12 years ago.", result.titles.single().reason)
        }
    }

    @Test fun rankingUsesOneRequestWithOpaqueIndicesAndRejectsAChangedProfile() = runTest {
        every { tmdb.access(1) } returns TmdbCredentialAccess(1, 0, "")
        val active = MutableStateFlow(1)
        val version = MutableStateFlow(0L)
        val account = mockk<AiAccount> {
            every { activeProfile } returns active
            every { revisions } returns version
            every { key(1) } returns credential
        }
        val transport = mockk<AiTransport>()
        val payload = slot<AiPrompt>()
        fun response(indices: List<Int>) = AiReply(AiProvider.GEMINI, buildJsonObject {
            put("candidates", buildJsonArray { add(buildJsonObject {
                put("content", buildJsonObject { put("parts", buildJsonArray {
                    val picks = indices.joinToString { """{"index":$it,"reason":"Fits"}""" }
                    add(buildJsonObject { put("text", """{"picks":[$picks]}""") })
                }) })
            }) })
        }.toString())
        coEvery { transport.request(capture(payload), credential, any()) } returns response(listOf(0))
        val service = GeminiDiscovery(account, transport, tmdb)
        val movie = MetaPreview("private:item", ContentType.MOVIE, name = "One", poster = null,
            posterShape = PosterShape.POSTER, background = null, logo = null, description = "A comedy",
            releaseInfo = null, imdbRating = null, genres = emptyList(), sourceAddonBaseUrl = "https://secret.invalid")
        val sample = (1..1500).map { movie.copy(id = "private:$it", name = "Film $it") }
        assertEquals(sample.first(), service.rank("Funny", sample, 1).single().item)
        val body = payload.captured.toString()
        assertFalse(body.contains("private:"))
        assertFalse(body.contains("secret.invalid"))
        assertFalse(body.contains("Film 25"))
        coVerify(exactly = 1) { transport.request(any(), any(), any()) }
        val rankedIndices = sample.indices.reversed().take(40)
        coEvery { transport.request(capture(payload), credential, any()) } returns response(rankedIndices)
        val picks = service.pickFromList("Closest movies in this list", sample, 1)
        assertEquals(rankedIndices.take(25).map(sample::get), picks.map { it.item })
        assertTrue(payload.captured.toString().contains("10 to 25"))
        assertTrue(payload.captured.toString().contains("Film 1500"))
        assertFalse(payload.captured.toString().contains("A comedy"))
        assertFalse(payload.captured.toString().contains("private:"))
        coVerify(exactly = 2) { transport.request(any(), any(), any()) }
        val oversized = (1..3000).map { movie.copy(id = it.toString(), name = "X".repeat(120)) }
        assertTrue(runCatching { service.pickFromList("Comedy", oversized, 1) }.exceptionOrNull()?.message.orEmpty().contains("smaller list"))
        coVerify(exactly = 2) { transport.request(any(), any(), any()) }
        coEvery { transport.request(any(), any(), any()) } coAnswers { active.value = 2; response(listOf(0)) }
        assertTrue(runCatching { service.rank("Funny", sample, 1) }.isFailure)
    }

    @Test fun rankingReturnsOnlyKnownMoviesWithDistinctIndicesAndReasons() {
        val movie = MetaPreview("native:one", ContentType.MOVIE, name = "One", poster = null,
            posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
            releaseInfo = null, imdbRating = null, genres = emptyList(), sourceAddonBaseUrl = "https://example.invalid")
        val other = movie.copy(id = "native:two")
        val picks = decodeRanking("""{"picks":[{"index":1,"reason":"Fits the mood"},{"index":1,"reason":"Duplicate"},
            {"index":999,"reason":"Unknown"},{"index":0,"reason":""},{"index":-1,"reason":"Invalid"}]}""", listOf(movie, other))
        assertEquals(listOf(RankedTitle(other, "Fits the mood")), picks)
    }
}
