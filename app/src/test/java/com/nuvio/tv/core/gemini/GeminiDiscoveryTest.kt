package com.nuvio.tv.core.gemini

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
    @Test fun releaseDecadesAndKeywordArraysBecomeEditableDiscoverFilters() {
        val expected = decodeFilters("""{"releaseDecade":1990,"keywords":["christmas"],"television":false}""")
        assertEquals("1990-01-01", expected.dateFrom)
        assertEquals("1999-12-31", expected.dateTo)
        assertEquals("christmas", expected.keywords)
        assertEquals("", expected.titleContains)
        for (spoken in listOf("90s Christmas movies", "Nineties Xmas films", "Christmas movies from the ’90s")) {
            assertEquals(spoken, expected, holidayReleaseQuery(spoken, 2026))
        }
        val nyc = requireNotNull(holidayReleaseQuery("Christmas movies set in NYC in the 90s"))
        assertEquals(nyc, holidayReleaseQuery("90s Christmas movie set in New York City"))
        assertEquals(nyc.copy(dateFrom = "", dateTo = ""), holidayReleaseQuery("Christmas in NYC"))
        assertNull(holidayReleaseQuery("Christmas movies set in the 90s"))
        assertNull(holidayReleaseQuery("90s Christmas movies under 90 minutes"))
        val general = decodeFilters("""{"dateFrom":1975,"dateTo":"1981","keywords":["bank robbery","heist"],"genres":[53],"runtimeTo":99}""")
        assertEquals("1975-01-01", general.dateFrom)
        assertEquals("1981-12-31", general.dateTo)
        assertEquals("bank robbery, heist", general.keywords)
        assertEquals("99", general.runtimeTo)
        assertTrue(runCatching { decodeFilters("""{"releaseDecade":1994}""") }.isFailure)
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
        val films = GeminiDiscovery(account, transport).suggestTitles("Christmas in NYC", com.nuvio.tv.domain.model.DiscoveryQuery(), 1)
        assertEquals((0 until 40).map { "Film $it" }, films.map { it.name })
        assertEquals(8192, payload.captured.getValue("generationConfig").jsonObject.getValue("maxOutputTokens").jsonPrimitive.int)
        coVerify(exactly = 1) { transport.request(any(), any(), any()) }
    }

    @Test fun freeFormInterpretationRequestsTypedFiltersForGenresThemesAndDates() = runTest {
        val account = mockk<GeminiAccount> {
            every { activeProfile } returns MutableStateFlow(1)
            every { revisions } returns MutableStateFlow(0L)
            every { key(1) } returns "fixture"
        }
        val modelText = """{"genres":[53],"keywords":["heist"],"releaseDecade":1980,"originalLanguage":"fr","runtimeTo":99}"""
        val payload = slot<JsonObject>()
        val transport = mockk<GeminiTransport>()
        coEvery { transport.request(capture(payload), "fixture", any()) } returns buildJsonObject {
            put("candidates", buildJsonArray { add(buildJsonObject {
                put("content", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", modelText) }) }) })
            }) })
        }.toString()
        val query = GeminiDiscovery(account, transport).interpret("eighties French heist thrillers under 100 minutes",
            com.nuvio.tv.domain.model.DiscoveryQuery(), mapOf(53 to "Thriller"), 1)
        assertEquals("heist", query.keywords)
        assertEquals("1989-12-31", query.tmdbParameters()["primary_release_date.lte"])
        assertEquals("99", query.tmdbParameters()["with_runtime.lte"])
        assertEquals("fr", query.originalLanguage)
        assertEquals(discoveryFilterSchema, payload.captured["generationConfig"]!!.jsonObject["responseSchema"])
    }

    @Test fun interpretsOnlySupportedFilters() {
        val query = decodeFilters("""{"originalLanguage":"fr","genres":[53],"runtimeTo":"99","hideWatched":true}""")
        assertEquals("fr", query.originalLanguage)
        assertEquals("53", query.tmdbParameters()["with_genres"])
        assertTrue(query.hideWatched)
        for (invalid in listOf("{}", """{"url":"invented"}""", """{"runtimeTo":"-5"}""",
            """{"genres":[53],"excludedGenres":[53]}""", """{"television":true,"certification":"PG"}""")) {
            assertTrue(invalid, runCatching { decodeFilters(invalid) }.isFailure)
        }
    }

    @Test fun rankingUsesOneRequestWithOpaqueIndicesAndRejectsAChangedProfile() = runTest {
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
        val service = GeminiDiscovery(account, transport)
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
