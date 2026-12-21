package com.nuvio.tv.data.mdblist

import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingEpisode
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleAction
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MdbListScrobbleServiceTest {
    @Test
    fun `fractional player progress survives start pause resume and exit for movies and episodes`() = runTest {
        val movie = event(0.0).media
        val episode = movie.copy(kind = TrackingMediaKind.SHOW, episode = TrackingEpisode(1, 1))
        for (media in listOf(movie, episode)) {
            val harness = MdbListSyncTestHarness(backgroundScope)
            val actions = listOf(
                Triple(TrackingScrobbleAction.START, 0.20450681447982788, 0.20),
                Triple(TrackingScrobbleAction.PAUSE, 64.321533203125, 64.32),
                Triple(TrackingScrobbleAction.START, 64.32167053222656, 64.32),
                Triple(TrackingScrobbleAction.STOP, 64.38255310058594, 64.38)
            )
            for ((action, progress, expected) in actions) {
                val start = action == TrackingScrobbleAction.START
                val responseAction = if (start) "start" else "pause"
                val timestamp = if (start) "started_at" else "paused_at"
                harness.http.reply(body = """{"action":"$responseAction","progress":$expected,"$timestamp":"$MDBLIST_TEST_TIME"}""")

                service(harness).scrobble(harness.repository.currentScope(), action, TrackingScrobbleEvent(media, progress))

                val request = harness.http.engine.requests.last()
                assertEquals("/v2/scrobble/${action.wireValue}", request.path)
                assertEquals("Nuvio ReSeq", mdbListResponseElement(request.body).objectValue().text("app_name"))
                assertEquals(expected, mdbListResponseElement(request.body).objectValue().text("progress")!!.toDouble(), 0.0)
                assertTrue(harness.repository.currentSnapshot()!!.watched.isEmpty())
                if (start) assertTrue(harness.repository.currentSnapshot()!!.playback.isEmpty())
                else assertEquals(expected.toFloat(), harness.repository.currentSnapshot()!!.playback.single().progress, 0f)
            }
            assertEquals(4, harness.http.engine.requests.size)
            assertTrue(harness.remote.calls.isEmpty())
        }
    }

    @Test
    fun `start replaces paused progress without marking history even above eighty percent`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.seed(harness.snapshot().copy(watched = emptyList(), playback = listOf(mdbListTestPlayback())))
        harness.http.reply(201, """{"id":8,"action":"start","progress":90,"started_at":"2026-09-06T01:00:00Z"}""")

        service(harness).scrobble(harness.repository.currentScope(), TrackingScrobbleAction.START, event(90.0))

        assertTrue(harness.repository.currentSnapshot()?.watched?.isEmpty() == true)
        assertTrue(harness.repository.currentSnapshot()?.playback?.isEmpty() == true)
        assertEquals(listOf("/v2/scrobble/start"), harness.http.engine.requests.map { it.path })
    }

    @Test
    fun `both pause and stop save below eighty and mark watched at eighty`() = runTest {
        for (action in listOf(TrackingScrobbleAction.PAUSE, TrackingScrobbleAction.STOP)) {
            for (progress in listOf(79.99, 80.0, 100.0)) {
                val harness = MdbListSyncTestHarness(backgroundScope)
                harness.http.reply(body = if (progress < 80.0) {
                    """{"id":7,"action":"pause","progress":$progress,"paused_at":"2026-09-06T01:00:00Z"}"""
                } else """{"action":"scrobble","progress":$progress,"watched_at":"2026-09-06T01:00:00Z"}""")

                service(harness).scrobble(harness.repository.currentScope(), action, event(progress))

                assertEquals(progress >= 80.0, harness.repository.currentSnapshot()!!.watched.isNotEmpty())
                assertEquals(progress < 80.0, harness.repository.currentSnapshot()!!.playback.isNotEmpty())
                assertEquals(1, harness.http.engine.requests.size)
                assertTrue(harness.remote.calls.isEmpty())
            }
        }
    }

    @Test
    fun `minimal stop response still saves resumable progress without inventing a playback ID`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = """{"action":"pause","progress":35}""", headers = mapOf("Date" to "Sun, 06 Sep 2026 01:00:00 GMT"))

        service(harness).scrobble(harness.repository.currentScope(), TrackingScrobbleAction.STOP, event(35.0))

        val playback = harness.repository.currentSnapshot()!!.playback.single()
        assertEquals(null, playback.id)
        assertEquals("2026-09-06T01:00:00Z", playback.updatedAt)
        assertEquals(35f, playback.progress, 0f)
    }

    @Test
    fun `paused timestamp never falls back to an old session start time`() {
        val target = MdbListMutationTarget(MdbListItemType.MOVIE, mdbListTestMovie().media)
        val response = MdbListHttpResponse(200, """{"action":"pause","progress":30,"started_at":"2026-09-05T00:00:00Z"}""", mapOf("Date" to "Sun, 06 Sep 2026 01:00:00 GMT"))
        val receipt = decodeMdbListScrobbleReceipt(response, target, TrackingScrobbleAction.PAUSE, 0)
        assertEquals("2026-09-06T01:00:00Z", receipt.timestamp)
    }

    @Test
    fun `the answer of MDBList decides whether the playback was watched`() {
        val target = MdbListMutationTarget(MdbListItemType.MOVIE, mdbListTestMovie().media)
        val paused = MdbListHttpResponse(200, """{"action":"pause","progress":92,"paused_at":"2026-09-06T01:00:00Z"}""")
        val scrobbled = MdbListHttpResponse(200, """{"action":"scrobble","progress":85,"watched_at":"2026-09-06T01:00:00Z"}""")

        assertFalse(decodeMdbListScrobbleReceipt(paused, target, TrackingScrobbleAction.STOP, 0, 90f).isWatched)
        assertFalse(decodeMdbListScrobbleReceipt(paused, target, TrackingScrobbleAction.PAUSE, 0, 90f).isWatched)
        assertTrue(decodeMdbListScrobbleReceipt(scrobbled, target, TrackingScrobbleAction.STOP, 0, 90f).isWatched)
    }

    @Test
    fun `a stop MDBList skips after a recent watch leaves the snapshot as it was`() {
        val target = MdbListMutationTarget(MdbListItemType.MOVIE, mdbListTestMovie().media)
        val skipped = MdbListHttpResponse(200, """{"action":"skip","progress":40.0,"message":"Item recently marked as watched, ignoring stop event","watched_at":"2026-09-06T01:00:00Z"}""")
        val receipt = decodeMdbListScrobbleReceipt(skipped, target, TrackingScrobbleAction.STOP, 0, 80f)
        val snapshot = MdbListSyncSnapshot(42)
        assertFalse(receipt.isWatched)
        assertTrue(snapshot.applyScrobble(receipt) === snapshot)
    }

    @Test
    fun `server resolved episode coordinates and IDs are applied to local history`() {
        val target = MdbListMutationTarget(MdbListItemType.EPISODE, mdbListTestMovie().media, 1, 12)
        val response = MdbListHttpResponse(200, """{
          "action":"scrobble","progress":95,"watched_at":"2026-09-06T01:00:00Z",
          "show":{"ids":{"tmdb":1,"imdb":"tt1"}},"episode":{"season":2,"number":3,"ids":{"tmdb":900},"title":"Resolved"}
        }""")
        val receipt = decodeMdbListScrobbleReceipt(response, target, TrackingScrobbleAction.STOP, 0)
        val snapshot = MdbListSyncSnapshot(42).applyScrobble(receipt)
        val watched = snapshot.watched.single()
        assertEquals(2, watched.season)
        assertEquals(3, watched.episode)
        assertEquals(900L, watched.episodeTmdbId)
        assertEquals("Resolved", watched.episodeTitle)
    }

    @Test
    fun `malformed or unrelated media response never fabricates progress`() = runTest {
        for (body in listOf("{}", """{"action":"pause","progress":101}""", """{"action":"pause","progress":40,"movie":{"ids":{"imdb":"tt999"}}}""")) {
            val harness = MdbListSyncTestHarness(backgroundScope)
            harness.http.reply(body = body)
            expectMdbListFailure<MdbListDecodingException> {
                service(harness).scrobble(harness.repository.currentScope(), TrackingScrobbleAction.PAUSE, event(40.0))
            }
            assertTrue(harness.repository.currentSnapshot()?.playback?.isEmpty() == true)
            assertTrue(harness.repository.currentSnapshot()?.watched?.isEmpty() == true)
            assertEquals(setOf(MdbListSyncBucket.WATCHED, MdbListSyncBucket.PLAYBACK), harness.repository.currentSnapshot()?.invalidatedBuckets)
            assertEquals(1, harness.http.engine.requests.size)
        }
    }

    @Test
    fun `clear removes paused progress and retains watched history for true false and absent sessions`() = runTest {
        for ((status, body) in listOf(200 to """{"action":"clear","deleted":true}""", 200 to """{"action":"clear","deleted":false}""", 404 to "{}")) {
            val harness = MdbListSyncTestHarness(backgroundScope)
            harness.seed(harness.snapshot().copy(playback = listOf(mdbListTestPlayback())))
            harness.http.reply(status, body)

            service(harness).clear(harness.repository.currentScope(), "tmdb:1", null, null)

            assertEquals(listOf(mdbListTestMovie()), harness.repository.currentSnapshot()?.watched)
            assertTrue(harness.repository.currentSnapshot()?.playback?.isEmpty() == true)
            assertEquals(listOf("/scrobble/clear"), harness.http.engine.requests.map { it.path })
        }
    }

    @Test
    fun `clearing one episode leaves other episodes untouched`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val first = mdbListTestPlayback().copy(type = MdbListItemType.EPISODE, season = 1, episode = 1)
        val second = first.copy(id = 8, episode = 2)
        harness.seed(harness.snapshot().copy(playback = listOf(first, second)))
        harness.http.reply(body = """{"action":"clear","deleted":true}""")
        service(harness).clear(harness.repository.currentScope(), "tt1", 1, 1)
        assertEquals(listOf(second), harness.repository.currentSnapshot()?.playback)
        assertEquals(1, harness.http.engine.requests.size)
    }

    @Test
    fun `cancellation after dispatch records pending reconciliation without retrying the write`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val dispatched = CompletableDeferred<Unit>()
        harness.http.engine.intercept = { dispatched.complete(Unit); awaitCancellation() }
        val job = launch { service(harness).scrobble(harness.repository.currentScope(), TrackingScrobbleAction.STOP, event(95.0)) }
        runCurrent()
        assertTrue(dispatched.isCompleted)
        job.cancel()
        job.join()
        assertEquals(1, harness.http.engine.requests.size)
        assertTrue(harness.repository.currentSnapshot()?.watched?.isEmpty() == true)
        assertEquals(setOf(MdbListSyncBucket.WATCHED, MdbListSyncBucket.PLAYBACK), harness.repository.currentSnapshot()?.invalidatedBuckets)
    }

    @Test
    fun `unsupported identifiers and nonfinite progress never dispatch requests`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val service = service(harness)
        service.scrobble(harness.repository.currentScope(), TrackingScrobbleAction.PAUSE, event(Double.NaN))
        service.scrobble(harness.repository.currentScope(), TrackingScrobbleAction.PAUSE, event(Double.POSITIVE_INFINITY))
        service.scrobble(harness.repository.currentScope(), TrackingScrobbleAction.PAUSE, event(40.0).copy(media = event(40.0).media.copy(ids = TrackingExternalIds(mal = 100))))
        assertTrue(harness.http.engine.requests.isEmpty())
        assertFalse(harness.repository.state.value.hasLoaded)
    }

    @Test fun `clear mapped episode pause keeps completed history and the other episode pause`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val body = """[
          {"id":7,"type":"episode","progress":0.5,"paused_at":"2026-11-17T00:00:00Z",
           "show":{"title":"The Office","ids":{"imdb":"tt0386676","tmdb":2316}},
           "episode":{"season":6,"number":16,"ids":{"tvdb":1832421}}},
          {"id":8,"type":"episode","progress":1,"paused_at":"2026-11-17T00:00:00Z",
           "show":{"title":"The Office","ids":{"imdb":"tt0386676","tmdb":2316}},
           "episode":{"season":6,"number":15,"ids":{"tvdb":1575891}}}
        ]"""
        val pauses = decodeMdbListPlayback(body)
        val history = listOf(mdbListTestEpisode(6, 16).copy(media = pauses.first().media))
        harness.seed(harness.snapshot().copy(watched = history, playback = pauses))
        harness.http.reply(body = body)
        harness.http.reply(body = """{"action":"clear","deleted":true}""")
        service(harness).clearEpisodePause(harness.repository.currentScope(), "tt0386676", 6, 16,
            TrackingEpisode(6, 16, "The Delivery", tvdbId = 1832421))
        assertEquals(history, harness.repository.currentSnapshot()?.watched)
        assertEquals(listOf(pauses.last()), harness.repository.currentSnapshot()?.playback)
        assertEquals(listOf("/sync/playback", "/scrobble/clear"), harness.http.engine.requests.map { it.path })
        assertEquals("{\"id\":7}", harness.http.engine.requests.last().body)
        harness.http.reply(body = body)
        harness.http.reply(body = """{"action":"clear","deleted":true}""")
        val time = mdbListTimestamp("2026-11-17T00:00:00Z")
        val target = com.nuvio.tv.core.tracking.buildTrackingMediaReference("series", "tt0386676", "tt0386676:6:16",
            seasonNumber = 6, episodeNumber = 16)
        val row = com.nuvio.tv.domain.model.WatchProgress("tt0386676", "series", "Office", null, null, null,
            "tt0386676:6:17", 6, 17, "The Delivery Part 1", 1, 1, time)
        assertTrue(service(harness).clearDatedEpisodePause(harness.repository.currentScope(), target,
            com.nuvio.tv.core.tracking.TrackingWatchEvent("own", row, time - 60_000, time + 2_000, completionExpected = false)))
        assertEquals("{\"id\":7}", harness.http.engine.requests.last().body)
        assertEquals(history, harness.repository.currentSnapshot()?.watched)
    }

    @Test
    fun `the call carries the threshold and a stop below it stays paused progress`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = """{"id":7,"action":"pause","progress":85,"paused_at":"2026-09-06T01:00:00Z"}""")

        service(harness).scrobble(harness.repository.currentScope(), TrackingScrobbleAction.STOP, event(85.0), 90)

        assertEquals(mapOf("min_progress" to "90"), harness.http.engine.requests.single().query)
        assertTrue(harness.repository.currentSnapshot()!!.watched.isEmpty())
        assertEquals(85f, harness.repository.currentSnapshot()!!.playback.single().progress, 0f)
    }

    @Test
    fun `a paused receipt above the local bar leaves the same playback eligible for completion`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val service = service(harness)
        val scope = harness.repository.currentScope()
        harness.http.reply(body = """{"action":"pause","progress":85,"paused_at":"2026-09-06T01:00:00Z"}""")
        assertFalse(service.scrobble(scope, TrackingScrobbleAction.STOP, event(85.0), 80))
        harness.http.reply(body = """{"action":"scrobble","progress":95,"watched_at":"2026-09-06T01:05:00Z"}""")
        assertTrue(service.scrobble(scope, TrackingScrobbleAction.STOP, event(95.0), 80))
        assertEquals(1, harness.repository.currentSnapshot()!!.watched.size)
        assertTrue(harness.repository.currentSnapshot()!!.playback.isEmpty())
    }

    private fun service(harness: MdbListSyncTestHarness) = MdbListScrobbleService(harness.http.api, harness.repository)

    @Test fun `a newer remote pause on the selected episode survives a stale removal`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val live = """[{"id":7,"type":"episode","progress":32,"paused_at":"2026-11-18T00:00:00Z",
            "show":{"ids":{"imdb":"tt1"}},"episode":{"season":6,"number":23}}]"""
        val newer = decodeMdbListPlayback(live)
        harness.seed(harness.snapshot().copy(playback = newer))
        harness.http.reply(body = live)
        val scope = harness.repository.currentScope()
        service(harness).clearEpisodePause(scope, "tt1", 6, 23, TrackingEpisode(6, 23),
            com.nuvio.tv.core.tracking.EpisodePauseGuard(scope.profileId, mdbListTimestamp("2026-11-17T00:00:00Z")))
        assertEquals(newer, harness.repository.currentSnapshot()?.playback)
        assertEquals(listOf("/sync/playback"), harness.http.engine.requests.map { it.path })
    }

    @Test fun `an already removed episode pause clears only its cached playback even if it disappears during removal`() = runTest {
        val live = """[{"id":7,"type":"episode","progress":25,"paused_at":"2026-11-17T00:00:00Z",
            "show":{"ids":{"imdb":"tt1"}},"episode":{"season":6,"number":23}}]"""
        for (disappearedDuringRemoval in listOf(false, true)) {
            val harness = MdbListSyncTestHarness(backgroundScope)
            val cached = decodeMdbListPlayback(live).single()
            val other = cached.copy(id = 8, episode = 19)
            val history = listOf(mdbListTestEpisode(7, 1))
            harness.seed(harness.snapshot().copy(watched = history, playback = listOf(cached, other)))
            harness.http.reply(body = if (disappearedDuringRemoval) live else "[]")
            if (disappearedDuringRemoval) harness.http.reply(status = 404)
            service(harness).clearEpisodePause(harness.repository.currentScope(), "tt1", 6, 23, TrackingEpisode(6, 23))
            assertEquals(history, harness.repository.currentSnapshot()?.watched)
            assertEquals(listOf(other), harness.repository.currentSnapshot()?.playback)
            assertEquals(if (disappearedDuringRemoval) 2 else 1, harness.http.engine.requests.size)
        }
    }
    @Test fun duplicateStopNeedsTheSameSessionAndLatestServerPlayForTheExactItem() = runTest {
        val movie = event(95.0).media.copy(ids = TrackingExternalIds(tmdb = 7))
        val episode = movie.copy(kind = TrackingMediaKind.SHOW, episode = TrackingEpisode(1, 3, tmdbId = 501))
        for ((media, type, id) in listOf(Triple(movie, "movie", 7), Triple(episode, "episode", 501))) {
            for (scenario in listOf("confirmed", "old play", "wrong item", "different session", "other conflict", "pause")) {
                val harness = MdbListSyncTestHarness(backgroundScope)
                val service = service(harness)
                val scope = harness.repository.currentScope()
                val play = TrackingScrobbleEvent(media, 95.0, playbackId = 123)
                harness.http.reply(body = """{"action":"scrobble","progress":95,"watched_at":"$MDBLIST_TEST_TIME"}""")
                assertTrue(service.scrobble(scope, TrackingScrobbleAction.PAUSE, play))
                val before = harness.repository.currentSnapshot()!!.watched
                val error = if (scenario == "other conflict") "conflict" else "Item already scrobbled"
                harness.http.reply(409, """{"error":"$error"}""")
                val date = if (scenario == "old play") "2020-01-01T00:00:00Z" else MDBLIST_TEST_TIME
                val responseId = if (scenario == "wrong item") 999 else id
                harness.http.reply(body = """{"type":"$type","provider":"tmdb","id":$responseId,"truncated":false,
                    "play_count":1,"plays":[{"play_id":4,"watched_at":"$date"}]}""")
                val action = if (scenario == "pause") TrackingScrobbleAction.PAUSE else TrackingScrobbleAction.STOP
                val attempt = play.copy(playbackId = if (scenario == "different session") 124 else 123)
                if (scenario == "confirmed") assertTrue(service.scrobble(scope, action, attempt))
                else expectMdbListFailure<MdbListApiException> { service.scrobble(scope, action, attempt) }
                val paths = harness.http.engine.requests.map { it.path }
                if (scenario in setOf("confirmed", "old play", "wrong item")) {
                    assertEquals(listOf("/v2/scrobble/pause", "/v2/scrobble/stop", "/sync/history/$type/tmdb/$id"), paths)
                } else assertEquals(2, paths.size)
                assertEquals(before, harness.repository.currentSnapshot()!!.watched)
            }
        }
    }

    private fun event(progress: Double) = TrackingScrobbleEvent(
        TrackingMediaReference(TrackingMediaKind.MOVIE, "Movie", ids = TrackingExternalIds(imdb = "tt1")), progress
    )
}
