package com.nuvio.tv.data.simkl

import com.nuvio.tv.core.tracking.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SimklReplayDateTest {
    private val scope = SimklAuthScope(5, 1)
    private val success = """{"updated":{"episodes":1,"statuses":[{}]},"errors":[],"not_found":{"episodes":[],"shows":[],"movies":[]}}"""

    @Test fun `date edit uses canonical library numbering and never writes a session or an unverified episode`() {
        val entry = SimklLibraryEntry(mediaType = SimklMediaType.ANIME,
            show = SimklMedia(ids = mapOf("simkl" to JsonPrimitive(20))),
            seasons = listOf(SimklSeason(1, listOf(SimklEpisode(40, "2026-01-01T00:00:00Z", ids = SimklEpisodeIds(991))))))
        val snapshot = SimklSyncSnapshot(entries = listOf(entry, entry.copy(isRewatch = true, rewatchId = 77)))
        val media = TrackingMediaReference(kind = TrackingMediaKind.ANIME, ids = TrackingExternalIds(simkl = 20),
            episode = TrackingEpisode(3, 2, tvdbId = 991))
        val watchedAt = java.time.Instant.parse("2026-01-02T06:00:00Z").toEpochMilli()
        val body = Json.parseToJsonElement(snapshot.canonicalReplayDateBody(media, watchedAt)!!).jsonObject
        val title = body.getValue("anime").jsonArray.single().jsonObject
        val season = title.getValue("seasons").jsonArray.single().jsonObject
        val episode = season.getValue("episodes").jsonArray.single().jsonObject
        assertEquals(1, season.getValue("number").jsonPrimitive.int)
        assertEquals(40, episode.getValue("number").jsonPrimitive.int)
        assertEquals(watchedAt, parseSimklUtcEpochMs(episode.getValue("watched_at").jsonPrimitive.content))
        assertFalse("rewatch_id" in title)
        assertNull(snapshot.canonicalReplayDateBody(media.copy(episode = TrackingEpisode(1, 40, tvdbId = 992)), watchedAt))
        assertNull(snapshot.canonicalReplayDateBody(media, watchedAt - 2 * 86_400_000))
    }

    @Test fun `partial and refused edits never confirm a new history date`() {
        fun confirmed(body: String) = SimklApiResponse(201, body, emptyMap()).confirmedEpisodeDateEdit()
        assertTrue(confirmed(success))
        assertFalse(confirmed(success.replace("\"errors\":[]", "\"errors\":[{}]")))
        assertFalse(confirmed(success.replace("\"episodes\":[]", "\"episodes\":[{}]")))
        assertFalse(confirmed(success.replace("\"episodes\":1", "\"episodes\":0")))
        assertFalse(confirmed("{}"))
    }

    @Test fun `finishing a known replay only retires its pause until the canonical date is confirmed`() {
        val title = SimklMedia(ids = mapOf("simkl" to JsonPrimitive(20)))
        val original = "2026-01-01T00:00:00Z"
        val entry = SimklLibraryEntry(show = title, seasons = listOf(SimklSeason(1,
            listOf(SimklEpisode(2, original), SimklEpisode(3, original)))))
        val pause = SimklPlaybackSession(id = 42, show = title, episode = SimklPlaybackEpisode(1, 2))
        val sibling = pause.copy(id = 43, episode = SimklPlaybackEpisode(1, 3))
        val state = SimklSyncSnapshot(entries = listOf(entry), playback = listOf(pause, sibling))
        for (status in listOf(null, SimklRewatchStatus.TOO_SOON, SimklRewatchStatus.PRO_REQUIRED, SimklRewatchStatus.ACTIVE)) {
            val stopped = SimklScrobbleResult(SimklScrobbleOutcome.SCROBBLE, 42, 100.0,
                SimklMediaType.SHOWS, title, pause.episode, rewatchStatus = status)
            val result = state.applyScrobbleResult(stopped, java.time.Instant.parse("2026-01-02T06:00:00Z").toEpochMilli())
            assertSame(state.entries, result.entries)
            assertEquals(listOf(sibling), result.playback)
        }
    }

    @Test fun `v1 wrong scopes and profile switches never dispatch a date edit`() = runTest {
        var calls = 0
        var connection = SimklAuthorization(scope, "fixture")
        val client = SimklApiClient(SimklHttpEngine { _, url, _, _ ->
            calls++
            assertTrue(url.contains("client_id=v2-fixture"))
            SimklRawHttpResponse(201, success)
        }, SimklApiConfiguration("v1-fixture", "test", "test"), { connection }, {})
        val service = SimklMutationService(client)
        for (testAuth in listOf(connection, connection.copy(v2ClientId = "v2-fixture", grantedScopes = setOf("media:read")),
            connection.copy(scope = SimklAuthScope(6, 2), v2ClientId = "v2-fixture", grantedScopes = setOf("media:write")))) {
            connection = testAuth
            assertTrue(runCatching { service.editReplayDate("{}", scope) }.exceptionOrNull() is SimklApiException)
        }
        assertEquals(0, calls)
        connection = SimklAuthorization(scope, "fixture", "v2-fixture", setOf("media:write"))
        assertTrue(service.editReplayDate("{}", scope))
        assertEquals(1, calls)
    }
}
