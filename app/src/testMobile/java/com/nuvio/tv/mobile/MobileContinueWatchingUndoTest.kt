package com.nuvio.tv.mobile

import com.nuvio.tv.data.cw.*
import com.nuvio.tv.data.local.DeviceWatchEvent
import com.nuvio.tv.data.local.DeviceWatchEventStore
import com.nuvio.tv.data.mdblist.*
import com.nuvio.tv.data.simkl.*
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.screens.home.CwMetaSummary
import com.nuvio.tv.ui.screens.home.CwVideoSummary
import com.nuvio.tv.ui.screens.home.resolveNextUpVideoFromMeta
import kotlinx.serialization.json.JsonPrimitive
import com.nuvio.tv.data.repository.survivingNextUpSeeds
import com.nuvio.tv.domain.model.TvdbPlaybackContext
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MobileContinueWatchingUndoTest {
    @get:Rule val rename = AndroidAtomicRenameRule()
    @get:Rule val folder = TemporaryFolder()
    private val journal = DeviceWatchEventStore(mockk(), mockk(), mockk(), mockk(), mockk(), mockk())
    private val office = MdbListMedia(MdbListIds(imdb = "tt0386676"), "The Office")
    private fun watched(season: Int, episode: Int, id: Long, date: String) =
        mdbListTestEpisode(season, episode, date).copy(media = office, episodeTvdbId = id)

    @Test fun seasonSevenCompletionBeatsOldOfficePausesOnEachProgressSource() = runTest {
        val first = "2026-11-01T12:00:00Z"
        val paused = "2026-11-10T12:00:00Z"
        val last = "2026-11-30T12:00:00Z"
        val id = office.ids.contentId
        val simklShow = SimklMedia("The Office", ids = mapOf("imdb" to JsonPrimitive(id)))
        val simkl = SimklSnapshotProjection.create(SimklSyncSnapshot(entries = listOf(SimklLibraryEntry(
            show = simklShow, status = SimklListStatus.WATCHING, lastWatched = "S07E02", lastWatchedAt = last,
            seasons = listOf(SimklSeason(6, listOf(SimklEpisode(18, first)))))),
            playback = listOf(19, 23).map { episode -> SimklPlaybackSession(id = episode.toLong(), progress = 12.0,
                pausedAt = paused, episode = SimklPlaybackEpisode(6, episode), show = simklShow) }))
        // A nested older watch and a direct, more recent play of the same episode can share a page.
        val records = decodeMdbListWatched("""{"shows":[{"show":{"ids":{"imdb":"$id"}},
            "seasons":[{"number":7,"episodes":[{"number":2,"tvdb_ids":{"episode":2788781},"watched_at":"$first"}]}]}],
            "episodes":[{"episode":{"season":7,"number":2},"show":{"ids":{"imdb":"$id"}},"watched_at":"$last"}]}""").items
        val mdb = MdbListProgressProjection(MdbListSyncSnapshot(1, watched = records, playback = listOf(19, 23).map {
            MdbListPlayback(it.toLong(), MdbListItemType.EPISODE, office, 12f, paused, 6, it,
                episodeTvdbId = if (it == 19) 1775891L else 2046171L)
        }))
        val slots = listOf(6 to 18, 6 to 19, 6 to 23, 7 to 2, 7 to 3)
        val catalog = CwMetaSummary(id, "The Office", null, null, null, null, emptyList(), null, null, null, null,
            slots.map { (s, e) -> CwVideoSummary("$id:$s:$e", "Episode $e", "2010-01-01", null, s, e, null) })
        val traktSeed = WatchProgress(id, "series", "The Office", null, null, null, "$id:7:2", 7, 2, "Counseling",
            position = 1, duration = 1, lastWatched = java.time.Instant.parse(last).toEpochMilli(),
            tvdbEpisodeId = 2788781L, source = WatchProgress.SOURCE_TRAKT_SHOW_PROGRESS, trackingProviderId = "trakt")
        val order = com.nuvio.tv.data.tvdb.officeOrderFixtures().getValue("alttwo")
        val extended = com.nuvio.tv.data.tvdb.tvdbEpisodeOverlay(com.nuvio.tv.data.tvdb.recordedProvider(order), 73244, order)
        val shared = com.nuvio.tv.ui.screens.detail.SeriesNextToWatch(mockk(relaxed = true))
        for (furthest in listOf(false, true)) {
            for ((source, seeds, pauses) in listOf(Triple("SIMKL", simkl.nextUp(furthest), simkl.progress),
                Triple("MDBLIST", mdb.nextUp(furthest), mdb.progress),
                Triple("TRAKT", listOf(traktSeed), mdb.progress.map { it.copy(source = WatchProgress.SOURCE_TRAKT_PLAYBACK, trackingProviderId = "trakt") }))) {
                val before = CwMembershipReducer.progress(CwProjection(profileId = 1, source = source), pauses)
                val state = CwMembershipReducer.refresh(before, seeds, pauses)
                assertTrue(source, state.inProgress.isEmpty())
                val seed = requireNotNull(state.members.getValue(id).progress)
                val next = requireNotNull(resolveNextUpVideoFromMeta(seed, catalog, showUnairedNextUp = false))
                assertEquals(source, 7 to 3, next.season to next.episode)
                val recordsForOrder = when (source) {
                    "SIMKL" -> simkl.episodeProgress(id).values.toList()
                    "MDBLIST" -> mdb.watchedEpisodeProgress(id) + pauses
                    else -> listOf(traktSeed) + pauses
                }
                val projected = com.nuvio.tv.data.tvdb.reconcileTvdbProgress(extended, emptyMap(), recordsForOrder)
                val offer = shared.resolve(id, "series", "The Office", extended.videos, true, null,
                    projected, emptySet(), furthest) { emptyMap() }
                assertEquals("$source Extended Cut", 7 to 3, offer.nextSeason to offer.nextEpisode)
                val newer = pauses.last().copy(lastWatched = seed.lastWatched + 1000)
                val resumed = CwMembershipReducer.refresh(state, seeds, listOf(newer))
                assertEquals(source, newer.episode, resumed.inProgress.single().episode)
            }
        }
    }

    @Test fun linkedMdbListHistoryAdvancesInTheRecordedOfficeAltTwoOrder() = runTest {
        val order = com.nuvio.tv.data.tvdb.officeOrderFixtures().getValue("alttwo")
        val meta = com.nuvio.tv.data.tvdb.tvdbEpisodeOverlay(com.nuvio.tv.data.tvdb.recordedProvider(order), 73244, order)
        val history = decodeMdbListWatched("""{"episodes":[{"watched_at":"2026-11-24T00:19:00Z",
            "episode":{"season":6,"number":18,"ids":{"tmdb":501},"tvdb_ids":{"series":73244,"episode":1692591}},
            "show":{"ids":{"imdb":"tt0386676"}}}]}""")
        val raw = MdbListProgressProjection(MdbListSyncSnapshot(1, watched = history.items)).nextUp(false).single()
        val prior = raw.copy(episode = 17, tvdbEpisodeId = 1775891, lastWatched = raw.lastWatched - 60000)
        val seasonFour = raw.copy(season = 4, episode = 1, tvdbEpisodeId = 10718498, lastWatched = prior.lastWatched - 60000)
        val next = com.nuvio.tv.ui.screens.detail.SeriesNextToWatch(mockk(relaxed = true))
        for ((rows, expected) in listOf(listOf(seasonFour, prior, raw) to 21, listOf(seasonFour, prior) to 20)) {
            val watched = com.nuvio.tv.data.tvdb.reconcileTvdbProgress(meta, emptyMap(), rows)
            for (furthest in listOf(false, true)) {
                val offer = next.resolve(meta.id, "series", meta.name, meta.videos, true, null, watched, emptySet(), furthest) { emptyMap() }
                assertEquals(6 to expected, offer.nextSeason to offer.nextEpisode)
            }
        }
    }

    @Test fun undoneAlt2WatchUsesRemainingMdbListHistoryWithEitherPreferenceAfterRestart() = runTest {
        val earlier = watched(3, 2, 302, "2026-11-21T12:00:00Z")
        val furthest = watched(6, 16, 616, "2026-10-21T12:00:00Z")
        val last = watched(6, 17, 617, "2026-11-23T12:00:00Z")
        val snapshot = MdbListSyncSnapshot(1, watched = listOf(earlier, furthest, last))
        val source = MdbListProgressProjection(snapshot)
        val raw = source.nextUp(true).single()
        val context = TvdbPlaybackContext(73244, "alttwo", 100617, 6, 19, listOf(617), "tt0386676:6:19")
        val removed = raw.copy(episode = 19, videoId = context.requestVideoId, tvdbContext = context, deviceWatchEventId = "last")
        val event = DeviceWatchEvent("last", removed, removed.lastWatched, removed.lastWatched, removed = true)
        for (preferFurthest in listOf(true, false)) {
            val chosen = survivingNextUpSeeds(source.nextUp(preferFurthest), listOf(removed), preferFurthest,
                { journal.decorate(it, listOf(event)) }, source::nextUpHistory).single()
            assertEquals(if (preferFurthest) 616L else 302L, chosen.tvdbEpisodeId)
            val store = CwProjectionStore(folder.root)
            val original = CwProjection(profileId = 1, source = "MDBLIST")
            val before = CwMembershipReducer.progress(original, listOf(removed))
            val after = CwMembershipReducer.removeDeviceWatchEvent(before, event)
            val rebuilt = CwMembershipReducer.progress(after, listOf(chosen), seeds = true)
            store.write(rebuilt)
            val restarted = CwProjectionStore(folder.root).read(1, "MDBLIST")
            assertEquals(chosen.tvdbEpisodeId, restarted.members.getValue(raw.contentId).progress!!.tvdbEpisodeId)
            val confirmed = MdbListProgressProjection(snapshot.copy(watched = listOf(earlier, furthest)))
            val refreshed = survivingNextUpSeeds(confirmed.nextUp(preferFurthest), emptyList(), preferFurthest,
                { journal.decorate(it, listOf(event)) }, confirmed::nextUpHistory)
            assertEquals(chosen.tvdbEpisodeId, refreshed.single().tvdbEpisodeId)
        }
        val only = MdbListProgressProjection(snapshot.copy(watched = listOf(last)))
        assertTrue(survivingNextUpSeeds(only.nextUp(true), listOf(removed), true,
            { journal.decorate(it, listOf(event)) }, only::nextUpHistory).isEmpty())
    }
}
