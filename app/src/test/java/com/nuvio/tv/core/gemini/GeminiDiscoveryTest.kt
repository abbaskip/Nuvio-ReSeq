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
