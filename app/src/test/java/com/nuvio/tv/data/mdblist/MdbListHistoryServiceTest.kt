package com.nuvio.tv.data.mdblist

import com.nuvio.tv.core.tracking.TrackingHistoryItem
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MdbListHistoryServiceTest {
    @Test
    fun `a conflicting TVDB episode cannot clear another pause at the same coordinates`() {
        val pause = mdbListTestPlayback().copy(type = MdbListItemType.EPISODE, season = 1, episode = 2, episodeTvdbId = 22L)
        val target = MdbListMutationTarget(pause.type, pause.media, 1, 2, episodeTvdbId = 11L)
        assertFalse(target.covers(pause))
        assertTrue(target.copy(episodeTvdbId = 22L, episode = 3).covers(pause))
        assertFalse(target.copy(scrobbleCoordinatesResolved = false).covers(pause.copy(episodeTvdbId = null)))
    }

    @Test
    fun `confirmed history is saved without refreshing unrelated buckets`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = """{"updated":{"movies":1},"plays":[{"type":"movie","ids":{"imdb":"tt1","tmdb":1,"mdblist":"public"},"watched_at":"2026-09-06T00:00:00Z","added":true}]}""")

        val result = service(harness).add(harness.repository.currentScope(), listOf(item(1)))

        assertTrue(result.isComplete)
        assertEquals("public", harness.repository.currentSnapshot()?.watched?.single()?.media?.ids?.mdblist)
        assertEquals(1, harness.http.engine.requests.size)
        assertEquals(mapOf("report_added" to "true"), harness.http.engine.requests.single().query)
        assertTrue(harness.repository.currentSnapshot()?.invalidatedBuckets?.isEmpty() == true)
        assertTrue(harness.remote.calls.isEmpty())
    }

    @Test
    fun `large history batches respect receipt and show entry limits`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = """{"updated":{"movies":100}}""")
        harness.http.reply(body = """{"updated":{"movies":100}}""")
        harness.http.reply(body = """{"updated":{"movies":1}}""")

        val result = service(harness).add(harness.repository.currentScope(), (1L..201L).map(::item))

        assertTrue(result.isComplete)
        assertEquals(201, harness.repository.currentSnapshot()?.watched?.size)
        assertEquals(listOf(100, 100, 1), harness.http.engine.requests.map { mdbListResponseElement(it.body).objectValue().arrayValue("movies").size })
    }

    @Test
    fun `duplicate history input does not produce duplicate writes or false failures`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = """{"updated":{"movies":1}}""")
        val result = service(harness).add(harness.repository.currentScope(), listOf(item(1), item(1)))
        assertTrue(result.isComplete)
        assertEquals(1, harness.repository.currentSnapshot()?.watched?.size)
        assertEquals(1, mdbListResponseElement(harness.http.engine.requests.single().body).objectValue().arrayValue("movies").size)
    }

    @Test
    fun `partial results only project confirmed items and request reconciliation`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = """{"updated":{"movies":1},"not_found":{"movies":[{"ids":{"imdb":"tt2"}}]},"plays":[{"type":"movie","ids":{"imdb":"tt1"},"watched_at":"2026-09-06T00:00:00Z","added":false}]}""")

        val result = service(harness).add(harness.repository.currentScope(), listOf(item(1), item(2)))

        assertFalse(result.isComplete)
        assertEquals(1, result.notFoundCount)
        assertEquals(listOf("tt1"), harness.repository.currentSnapshot()?.watched?.map { it.media.ids.imdb })
        assertTrue(MdbListSyncBucket.WATCHED in harness.repository.currentSnapshot()!!.invalidatedBuckets)
    }

    @Test
    fun `marking watched drops the paused playback it covers so unwatching cannot bring it back`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val other = mdbListTestPlayback().copy(id = 8, media = mdbListTestMovie(2).media)
        harness.seed(harness.snapshot().copy(playback = listOf(mdbListTestPlayback(), other)))
        harness.http.reply(body = """{"updated":{"movies":1}}""")
        harness.http.reply(body = """{"deleted":{"movies":1},"not_found":{}}""")

        service(harness).add(harness.repository.currentScope(), listOf(item(1)))
        service(harness).remove(harness.repository.currentScope(), listOf(item(1).media))

        assertEquals(listOf(8L), harness.repository.currentSnapshot()?.playback?.map { it.id })
        assertTrue(MdbListSyncBucket.PLAYBACK in harness.repository.currentSnapshot()!!.invalidatedBuckets)
    }

    @Test
    fun `marking a show watched drops the paused playback of its episodes`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val episode = mdbListTestPlayback().copy(type = MdbListItemType.EPISODE, season = 1, episode = 2)
        harness.seed(harness.snapshot().copy(playback = listOf(episode)))
        harness.http.reply(body = """{"updated":{"shows":1}}""")

        service(harness).add(
            harness.repository.currentScope(),
            listOf(TrackingHistoryItem(TrackingMediaReference(TrackingMediaKind.SHOW, "Show 1", ids = TrackingExternalIds(imdb = "tt1"))))
        )

        assertTrue(harness.repository.currentSnapshot()?.playback?.isEmpty() == true)
    }

    @Test
    fun `removing history keeps paused playback and never calls clear or list endpoints`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.seed(harness.snapshot().copy(playback = listOf(mdbListTestPlayback(timestamp = "2026-09-06T01:00:00Z"))))
        harness.http.reply(body = """{"deleted":{"movies":1},"not_found":{}}""")

        val result = service(harness).remove(harness.repository.currentScope(), listOf(item(1).media))

        assertTrue(result.isComplete)
        assertTrue(harness.repository.currentSnapshot()?.watched?.isEmpty() == true)
        assertEquals(1, harness.repository.currentSnapshot()?.playback?.size)
        assertEquals(listOf("/sync/watched/remove"), harness.http.engine.requests.map { it.path })
    }

    @Test
    fun `a later failed batch preserves already confirmed writes and is not retried`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = """{"updated":{"movies":100}}""")
        harness.http.reply(503)

        expectMdbListFailure<MdbListApiException> {
            service(harness).add(harness.repository.currentScope(), (1L..101L).map(::item))
        }

        assertEquals(100, harness.repository.currentSnapshot()?.watched?.size)
        assertEquals(2, harness.http.engine.requests.size)
        assertTrue(MdbListSyncBucket.WATCHED in harness.repository.currentSnapshot()!!.invalidatedBuckets)
    }

    @Test
    fun `malformed success cannot fabricate watched items`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = "{}")
        expectMdbListFailure<MdbListDecodingException> { service(harness).add(harness.repository.currentScope(), listOf(item(1))) }
        assertTrue(harness.repository.currentSnapshot()?.watched?.isEmpty() == true)
        assertEquals(1, harness.http.engine.requests.size)
    }

    @Test
    fun `unsupported IDs make no requests and report unresolved items`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val unresolved = item(1).copy(media = item(1).media.copy(ids = TrackingExternalIds(mal = 100)))
        val result = service(harness).add(harness.repository.currentScope(), listOf(unresolved))
        assertFalse(result.isComplete)
        assertEquals(1, result.notFoundCount)
        assertTrue(harness.http.engine.requests.isEmpty())
    }

    @Test
    fun `late history response cannot write into another profile`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        harness.http.reply(body = """{"updated":{"movies":1}}""")
        harness.http.engine.intercept = { harness.switch(2, 84) }
        val scope = harness.repository.currentScope()
        expectMdbListFailure<CancellationException> { service(harness).add(scope, listOf(item(1))) }
        assertEquals(1, harness.http.engine.requests.size)
        assertEquals(null, harness.storage.profiles[2])
    }

    private fun service(harness: MdbListSyncTestHarness) = MdbListHistoryService(harness.http.api, harness.repository)
    @Test fun `undoing a dated MDBList rewatch restores the captured older completion and preserves sibling episodes`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val time = mdbListTimestamp("2026-11-17T01:00:00Z")
        val prior = "2015-01-01T00:00:00Z"
        val latest = mdbListTestEpisode(3, 2, "2026-11-17T01:00:00Z")
        val sibling = mdbListTestEpisode(3, 3, prior)
        harness.seed(harness.snapshot().copy(watched = listOf(latest, sibling)))
        harness.remote.watched = listOf(latest, sibling)
        harness.http.reply(body = """{"updated":{"episodes":1}}""")
        val target = com.nuvio.tv.core.tracking.buildTrackingMediaReference("series", "tt1", "tt1:3:2", seasonNumber = 3, episodeNumber = 2)
        val progress = com.nuvio.tv.domain.model.WatchProgress("tt1", "series", "Friends", null, null, null,
            "tt1:3:2", 3, 2, null, 1, 1, time)
        assertTrue(service(harness).undo(harness.repository.currentScope(), target,
            com.nuvio.tv.core.tracking.TrackingWatchEvent("own", progress, time - 10_000, time + 2_000,
                priorKnown = true, priorWatchedAt = mdbListTimestamp(prior))))
        assertEquals(listOf(sibling, latest.copy(watchedAt = "2015-01-01T00:00:00Z")), harness.repository.currentSnapshot()!!.watched)
        assertEquals(listOf("/sync/watched"), harness.http.engine.requests.map { it.path })
        assertTrue(harness.http.engine.requests.single().body.contains(prior))
    }

    @Test fun `unknown pre-play MDBList history never becomes permission to erase all previous watches`() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val time = mdbListTimestamp(MDBLIST_TEST_TIME)
        val latest = mdbListTestEpisode(3, 2)
        harness.seed(harness.snapshot().copy(watched = listOf(latest)))
        harness.remote.watched = listOf(latest)
        val target = com.nuvio.tv.core.tracking.buildTrackingMediaReference("series", "tt1", "tt1:3:2", seasonNumber = 3, episodeNumber = 2)
        val progress = com.nuvio.tv.domain.model.WatchProgress("tt1", "series", "Friends", null, null, null,
            "tt1:3:2", 3, 2, null, 1, 1, time)
        expectMdbListFailure<IllegalStateException> { service(harness).undo(harness.repository.currentScope(), target,
            com.nuvio.tv.core.tracking.TrackingWatchEvent("legacy", progress, time - 1_000, time + 1_000)) }
        assertEquals(listOf(latest), harness.repository.currentSnapshot()!!.watched)
        assertTrue(harness.http.engine.requests.isEmpty())
    }

    @Test fun mobileUndoRemovesOnlyTheMatchingPlayEvenWithoutAPriorBaseline() = runTest {
        val harness = MdbListSyncTestHarness(backgroundScope)
        val latest = mdbListTestEpisode(6, 18).copy(episodeTmdbId = 501, episodeTvdbId = 1692591)
        val previous = "2015-01-01T00:00:00Z"
        val sibling = mdbListTestEpisode(6, 17, previous)
        harness.seed(harness.snapshot().copy(watched = listOf(sibling, latest)))
        harness.remote.watched = listOf(sibling, latest)
        harness.http.reply(body = """{"type":"episode","provider":"tmdb","id":"501","play_count":2,"truncated":false,
            "plays":[{"play_id":87,"watched_at":"$MDBLIST_TEST_TIME"},{"play_id":52,"watched_at":"$previous"}]}""")
        harness.http.reply(body = """{"removed":[87],"not_found":[]}""")
        val ref = com.nuvio.tv.core.tracking.buildTrackingMediaReference("series","tt1","tt1:6:18",seasonNumber=6,episodeNumber=18)
        val progress = MdbListProgressProjection(harness.snapshot().copy(watched = listOf(latest))).nextUp(false).single()
        val event = com.nuvio.tv.core.tracking.TrackingWatchEvent("undo", progress, progress.lastWatched - 2000, progress.lastWatched + 2000)
        assertTrue(service(harness).undo(harness.repository.currentScope(), ref, event, byPlayId = true))
        assertEquals(listOf("/sync/history/episode/tmdb/501", "/sync/watched/plays/remove"), harness.http.engine.requests.map { it.path })
        assertEquals("""{"play_ids":[87]}""", harness.http.engine.requests.last().body)
        assertEquals(listOf(sibling, latest.copy(watchedAt = previous)), harness.repository.currentSnapshot()!!.watched)
    }

    private fun item(id: Long) = TrackingHistoryItem(
        TrackingMediaReference(TrackingMediaKind.MOVIE, "Movie $id", ids = TrackingExternalIds(imdb = "tt$id")),
        mdbListTimestamp(MDBLIST_TEST_TIME)
    )
}
