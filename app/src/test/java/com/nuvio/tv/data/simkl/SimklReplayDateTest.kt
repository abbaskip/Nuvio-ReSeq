package com.nuvio.tv.data.simkl

import com.nuvio.tv.core.tracking.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SimklReplayDateTest {
    private val scope = SimklAuthScope(5, 1)
    private val request = """{"shows":[{"ids":{"simkl":20,"imdb":"tt1234567"},"episodes":[{"number":2,"watched_at":"2026-01-02T18:00:00Z"}]}]}"""
    private val success = """{"updated":{"episodes":1,"statuses":[{"request":{"ids":{"simkl":20,"imdb":"tt1234567"}}}]},"errors":[],"not_found":{"episodes":[],"shows":[],"movies":[]}}"""

    @Test fun `date edit uses canonical library numbering and never writes a session or an unverified episode`() {
        val entry = SimklLibraryEntry(mediaType = SimklMediaType.ANIME,
            show = SimklMedia(ids = mapOf("simkl" to JsonPrimitive(20), "imdb" to JsonPrimitive("tt1234567"))),
            seasons = listOf(SimklSeason(1, listOf(SimklEpisode(40, "2026-01-01T00:00:00Z", ids = SimklEpisodeIds(991))))))
        val snapshot = SimklSyncSnapshot(entries = listOf(entry, entry.copy(isRewatch = true, rewatchId = 77)))
        val media = TrackingMediaReference(kind = TrackingMediaKind.ANIME, ids = TrackingExternalIds(simkl = 20),
            episode = TrackingEpisode(3, 2, tvdbId = 991))
        val watchedAt = java.time.Instant.parse("2026-01-02T06:00:00Z").toEpochMilli()
        val edit = snapshot.canonicalReplayDateEdit(media, watchedAt)!!
        val body = Json.parseToJsonElement(edit.body).jsonObject
        val title = body.getValue("anime").jsonArray.single().jsonObject
        val season = title.getValue("seasons").jsonArray.single().jsonObject
        val episode = season.getValue("episodes").jsonArray.single().jsonObject
        assertEquals(1, season.getValue("number").jsonPrimitive.int)
        assertEquals(40, episode.getValue("number").jsonPrimitive.int)
        assertEquals(watchedAt, parseSimklUtcEpochMs(episode.getValue("watched_at").jsonPrimitive.content))
        assertFalse("rewatch_id" in title)
        val conflictingTitle = media.copy(ids = TrackingExternalIds(simkl = 21, imdb = "tt1234567"))
        assertNull(snapshot.canonicalReplayDateEdit(conflictingTitle, watchedAt))
        assertNull(snapshot.canonicalReplayDateEdit(media.copy(episode = TrackingEpisode(1, 40, tvdbId = 992)), watchedAt))
        assertNull(snapshot.canonicalReplayDateEdit(media, watchedAt - 2 * 86_400_000))
        val sameStoredSecond = java.time.Instant.parse("2026-01-01T00:00:00.999Z").toEpochMilli()
        assertNull(snapshot.canonicalReplayDateEdit(media, sameStoredSecond))
    }

    @Test fun `partial and refused edits never confirm a new history date`() {
        fun confirmed(body: String) = SimklApiResponse(201, body, emptyMap()).confirmedEpisodeDateEdit(request)
        assertTrue(confirmed(success))
        assertFalse(confirmed(success.replace("\"simkl\":20", "\"simkl\":21")))
        assertFalse(confirmed(success.replace("\"ids\"", "\"missing_ids\"")))
        assertFalse(confirmed(success.replace("\"errors\":[]", "\"errors\":[{}]")))
        assertFalse(confirmed(success.replace("\"episodes\":[]", "\"episodes\":[{}]")))
        assertFalse(confirmed(success.replace("\"episodes\":1", "\"episodes\":0")))
        assertFalse(confirmed("{}"))
    }

    @Test fun `shared anime series ID edits only the title containing the verified TVDB episode`() {
        fun part(simkl: Int, tvdb: Long) = SimklLibraryEntry(mediaType = SimklMediaType.ANIME,
            show = SimklMedia(ids = mapOf("imdb" to JsonPrimitive("tt1234567"), "simkl" to JsonPrimitive(simkl))),
            seasons = listOf(SimklSeason(null, listOf(SimklEpisode(1, "2026-01-01T00:00:00Z", ids = SimklEpisodeIds(tvdb))))))
        val first = part(20, 100)
        val second = part(30, 200)
        val snapshot = SimklSyncSnapshot(entries = listOf(first, second))
        val media = TrackingMediaReference(kind = TrackingMediaKind.ANIME, ids = TrackingExternalIds(imdb = "tt1234567"),
            episode = TrackingEpisode(2, 1, tvdbId = 200))
        val at = java.time.Instant.parse("2026-01-03T00:00:00Z").toEpochMilli()
        val edit = requireNotNull(snapshot.canonicalReplayDateEdit(media, at))
        assertEquals(second.stableKey(), edit.titleKey)
        val title = Json.parseToJsonElement(edit.body).jsonObject.getValue("anime").jsonArray.single().jsonObject
        assertEquals(30, title.getValue("ids").jsonObject.getValue("simkl").jsonPrimitive.int)
        assertEquals(1, title.getValue("episodes").jsonArray.single().jsonObject.getValue("number").jsonPrimitive.int)
        val readBack = second.copy(seasons = listOf(SimklSeason(null,
            listOf(SimklEpisode(1, "2026-01-03T00:00:00Z", ids = SimklEpisodeIds(200))))))
        val confirmed = snapshot.copy(entries = listOf(first, readBack),
            editedReplays = mapOf(edit.titleKey to listOf(edit.receipt)))
        for (furthest in listOf(false, true)) {
            val anchor = SimklSnapshotProjection.create(confirmed).nextUp(furthest).single()
            assertTrue(anchor.confirmedProviderReplay)
            assertEquals(2, anchor.season)
            assertEquals(1, anchor.episode)
        }
        assertFalse(snapshot.copy(editedReplays = confirmed.editedReplays)
            .toSimklWatchedProjection().items.any { it.confirmedProviderReplay })
        assertNull(snapshot.canonicalReplayDateEdit(media.copy(episode = TrackingEpisode(1, 1)), at))
        assertNull(snapshot.copy(entries = listOf(part(20, 200), second)).canonicalReplayDateEdit(media, at))
    }

    @Test fun `only the exact read back date overrides furthest and survives a stored snapshot`() {
        val original = "2026-01-01T00:00:00Z"
        val edited = "2026-01-02T18:00:00Z"
        val media = SimklMedia(ids = mapOf("imdb" to JsonPrimitive("tt1234567"), "simkl" to JsonPrimitive(20)))
        val entry = SimklLibraryEntry(show = media, status = SimklListStatus.COMPLETED, seasons = listOf(
            SimklSeason(1, listOf(SimklEpisode(2, edited, ids = SimklEpisodeIds(202)), SimklEpisode(8, original)))))
        val receipt = SimklDatedReplay(1, 2, 202, parseSimklUtcEpochMs(edited)!!)
        val state = SimklSyncSnapshot(entries = listOf(entry), editedReplays = mapOf(entry.stableKey()!! to listOf(receipt)))
        val restored = Json.decodeFromString(SimklSyncSnapshot.serializer(), Json.encodeToString(SimklSyncSnapshot.serializer(), state))
        val projection = SimklSnapshotProjection.create(restored)
        for (furthest in listOf(false, true)) {
            val next = projection.nextUp(furthest).single()
            assertEquals(2, next.episode)
            assertTrue(next.confirmedProviderReplay)
        }
        val wrongDate = state.copy(editedReplays = mapOf(entry.stableKey()!! to listOf(receipt.copy(watchedAt = 1))))
        assertEquals(8, SimklSnapshotProjection.create(wrongDate).nextUp(true).single().episode)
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

    @Test fun `a date edit waiting to retry does not follow a profile or grant switch`() = runTest {
        var connection = SimklAuthorization(scope, "fixture", "v2-fixture", setOf("media:write"))
        var calls = 0
        val client = SimklApiClient(SimklHttpEngine { _, _, _, _ ->
            calls++
            SimklRawHttpResponse(503, "")
        }, SimklApiConfiguration("v1-fixture", "test", "test"), { connection }, {},
            sleep = { connection = connection.copy(scope = SimklAuthScope(6, 2)) }, retryJitterMs = { 0L })
        val failure = runCatching { SimklMutationService(client).editReplayDate("{}", scope) }.exceptionOrNull()
        assertTrue(failure is SimklApiException)
        assertEquals(1, calls)
    }

    @Test fun `an offline history write cannot move to the new account during retry`() = runTest {
        var grant = SimklAuthorization(scope, "fixture")
        var calls = 0
        val client = SimklApiClient(SimklHttpEngine { _, _, _, _ ->
            calls++
            SimklRawHttpResponse(503, "")
        }, SimklApiConfiguration("fixture-client", "test", "test"), { grant }, {},
            sleep = { grant = grant.copy(scope = SimklAuthScope(scope.profileId, scope.generation + 1)) },
            retryJitterMs = { 0L })
        val item = TrackingHistoryItem(TrackingMediaReference(kind = TrackingMediaKind.SHOW,
            ids = TrackingExternalIds(simkl = 20), episode = TrackingEpisode(1, 2)))
        val error = runCatching { SimklMutationService(client).addToHistory(listOf(item), expectedAuthScope = scope) }.exceptionOrNull()
        assertTrue(error is SimklApiException)
        assertEquals(1, calls)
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
        assertTrue(service.editReplayDate(request, scope))
        assertEquals(1, calls)
    }
}
