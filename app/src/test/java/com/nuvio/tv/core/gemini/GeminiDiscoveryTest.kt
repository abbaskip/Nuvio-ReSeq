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
    private val tmdb = mockk<TmdbCredentialStore> {
        every { changes } returns MutableStateFlow(0L)
        every { access(1) } returns TmdbCredentialAccess(1, 0, "fixture")
    }

    @Test fun missingProfileTmdbKeyBlocksBothCatalogRequestsBeforeGemini() = runTest {
        every { tmdb.access(2) } returns TmdbCredentialAccess(2, 0, "")
        val account = mockk<GeminiAccount> {
            every { activeProfile } returns MutableStateFlow(2)
            every { revisions } returns MutableStateFlow(0L)
        }
        val transport = mockk<GeminiTransport>()
        val service = GeminiDiscovery(account, transport, tmdb)
        val advanced = runCatching { service.recommendTitles("Comedy", false, 2) }.exceptionOrNull()
        val mood = runCatching { service.suggestTitles("Comedy", com.nuvio.tv.domain.model.DiscoveryQuery(), 2) }.exceptionOrNull()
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

    @Test fun broadSuggestionsAcceptFortyDistinctValidFilmsFromOneAnswer() = runTest {
        val account = mockk<GeminiAccount> {
            every { activeProfile } returns MutableStateFlow(1)
            every { revisions } returns MutableStateFlow(0L)
            every { key(1) } returns "fixture"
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
        val payload = slot<JsonObject>()
        val transport = mockk<GeminiTransport>()
        coEvery { transport.request(capture(payload), "fixture", any()) } returns buildJsonObject {
            put("candidates", buildJsonArray { add(buildJsonObject {
                put("content", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", answer) }) }) })
            }) })
        }.toString()
        val films = GeminiDiscovery(account, transport, tmdb).suggestTitles("Christmas in NYC", com.nuvio.tv.domain.model.DiscoveryQuery(), 1)
        assertEquals((0 until 40).map { "Film $it" }, films.map { it.name })
        assertEquals(8192, payload.captured.getValue("generationConfig").jsonObject.getValue("maxOutputTokens").jsonPrimitive.int)
        coVerify(exactly = 1) { transport.request(any(), any(), any()) }
    }

    @Test fun recommendationsPassTheWholePromptAndRetainAnExplainedDateException() = runTest {
        val account = mockk<GeminiAccount> {
            every { activeProfile } returns MutableStateFlow(1)
            every { revisions } returns MutableStateFlow(0L)
            every { key(1) } returns "fixture"
        }
        val modelText = """{"mediaType":"tv","titles":[{"name":"A series","year":2014,"reason":"Excellent fit although it premiered 12 years ago."}]}"""
        val payload = slot<JsonObject>()
        val transport = mockk<GeminiTransport>()
        coEvery { transport.request(capture(payload), "fixture", any()) } returns buildJsonObject {
            put("candidates", buildJsonArray { add(buildJsonObject {
                put("content", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", modelText) }) }) })
            }) })
        }.toString()
        val service = GeminiDiscovery(account, transport, tmdb)
        for (prompt in listOf("Hollywood rom coms from the last twenty years", "blockbuster bingworthy TV series from the past ten years")) {
            val result = service.recommendTitles(prompt, false, 1)
            val contents = payload.captured.getValue("contents").jsonArray.single().jsonObject
            assertEquals(prompt, contents.getValue("parts").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content)
            assertTrue(result.television)
            assertEquals("Excellent fit although it premiered 12 years ago.", result.titles.single().reason)
        }
    }

    @Test fun rankingUsesOneRequestWithOpaqueIndicesAndRejectsAChangedProfile() = runTest {
        every { tmdb.access(1) } returns TmdbCredentialAccess(1, 0, "")
        val active = MutableStateFlow(1)
        val version = MutableStateFlow(0L)
        val account = mockk<GeminiAccount> {
            every { activeProfile } returns active
            every { revisions } returns version
            every { key(1) } returns "fixture"
        }
        val transport = mockk<GeminiTransport>()
        val payload = slot<JsonObject>()
        val answer = """{"picks":[{"index":0,"reason":"Fits"}]}"""
        val response = buildJsonObject {
            put("candidates", buildJsonArray { add(buildJsonObject {
                put("content", buildJsonObject { put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", answer) })
                }) })
            }) })
        }.toString()
        coEvery { transport.request(capture(payload), "fixture", any()) } returns response
        val service = GeminiDiscovery(account, transport, tmdb)
        val movie = MetaPreview("private:item", ContentType.MOVIE, name = "One", poster = null,
            posterShape = PosterShape.POSTER, background = null, logo = null, description = "A comedy",
            releaseInfo = null, imdbRating = null, genres = emptyList(), sourceAddonBaseUrl = "https://secret.invalid")
        val sample = (1..50).map { movie.copy(id = "private:$it", name = "Film $it") }
        assertEquals(sample.first(), service.rank("Funny", sample, 1).single().item)
        val body = payload.captured.toString()
        assertFalse(body.contains("private:"))
        assertFalse(body.contains("secret.invalid"))
        assertFalse(body.contains("Film 25"))
        coVerify(exactly = 1) { transport.request(any(), any(), any()) }
        service.rank("Closest movie in this list", sample, 1, closest = true)
        assertTrue(payload.captured.toString().contains("Film 50"))
        coVerify(exactly = 2) { transport.request(any(), any(), any()) }
        coEvery { transport.request(any(), any(), any()) } coAnswers { active.value = 2; response }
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
