package com.nuvio.tv.data.cache

import com.nuvio.tv.core.tmdb.TmdbEpisodeEnrichment
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbEpisode
import com.nuvio.tv.data.remote.api.TmdbSeasonResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import retrofit2.Response
import com.nuvio.tv.data.repository.EpisodeMappingEntry
import com.nuvio.tv.domain.model.MDBListRatings
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LookupCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun episodeCataloguesEvictByTotalWeightAndKeepTheActiveShow() {
        val cache = episodeCatalogueCache<Int?>(titles = 3, episodes = 10) { it ?: 0 }
        cache["first"] = 5
        cache["second"] = 4
        assertEquals(5, cache["first"])
        cache["third"] = 4
        assertEquals(setOf("first", "third"), cache.keys)
        cache["first"] = 1
        cache["negative"] = null
        cache["fourth"] = 3
        assertEquals(setOf("first", "negative", "fourth"), cache.keys)
        cache["large"] = 1000
        assertEquals(setOf("large"), cache.keys)
    }

    @Test fun navigationAfterRestartOnlyFetchesMissingSeasons() = runBlocking {
        val dir = folder.newFolder()
        val api = mockk<TmdbApi>()
        coEvery { api.getTvSeasonDetails(any(), any(), any(), any()) } coAnswers {
            val season = arg<Int>(1)
            Response.success(TmdbSeasonResponse(seasonNumber = season,
                episodes = listOf(TmdbEpisode(episodeNumber = 1, name = "Season $season"))))
        }
        val first = LookupDisk(dir)
        TmdbMetadataService(api, first).fetchEpisodeEnrichment("42", listOf(1, 2), "en")
        first.cache.shutdown()
        val second = LookupDisk(dir)
        val service = TmdbMetadataService(api, second)
        val after = service.fetchEpisodeEnrichment("42", listOf(2, 3), "en")
        assertEquals("Season 2", after[2 to 1]?.title)
        assertEquals("Season 3", after[3 to 1]?.title)
        repeat(10) { service.fetchEpisodeEnrichment("42", listOf(3, 2), "en") }
        coVerify(exactly = 3) { api.getTvSeasonDetails(any(), any(), any(), any()) }
        second.cache.shutdown()
    }

    @Test fun restartRestoresTypedRecordsAndPreservesTheOriginalExpiry() {
        val dir = folder.newFolder()
        var time = 1L
        val episode = TmdbEpisodeEnrichment("Pilot", null, null, null, 45)
        val mapping = EpisodeMappingEntry(1, 1, "Pilot")
        val ratings = MDBListRatings(imdb = 8.4)
        val disk = LookupDisk(dir)
        disk.lookup<Map<Int, TmdbEpisodeEnrichment>>("show", 1, 100, { time })["s1"] = mapOf(1 to episode)
        disk.lookup<List<EpisodeMappingEntry>>("ids", 1, 100, { time })["s1"] = listOf(mapping)
        disk.lookup<MDBListRatings>("ratings", 0, 100, { time })["s1"] = ratings
        disk.cache.shutdown()

        time = 99
        val fresh = LookupDisk(dir)
        val shows = fresh.lookup<Map<Int, TmdbEpisodeEnrichment>>("show", 1, 100, { time })
        assertNull(shows.peek("s1"))
        assertEquals(mapOf(1 to episode), shows["s1"])
        assertEquals(listOf(mapping), fresh.lookup<List<EpisodeMappingEntry>>("ids", 1, 100, { time })["s1"])
        assertEquals(ratings, fresh.lookup<MDBListRatings>("ratings", 0, 100, { time })["s1"])
        time = 101
        assertNull(shows["s1"])
        fresh.cache.shutdown()
    }

    @Test fun weightedLruReusesHotResultsWithoutReadingDisk() {
        val disk = LookupDisk(folder.newFolder())
        val entries = disk.lookup<List<Int>>("items", 3) { it.size }
        entries["a"] = listOf(1, 2)
        entries["b"] = listOf(3)
        val warm = entries["a"]
        entries["c"] = listOf(4)
        assertNull(entries.peek("b"))
        entries["big"] = (1..100).toList()
        assertNull(entries.peek("big"))
        assertEquals(100, entries["big"]?.size)
        disk.cache.clear()
        repeat(10_000) { assertSame(warm, entries["a"]) }
        assertNull(entries["b"])
        disk.cache.shutdown()
    }

    @Test fun navigatingSeasonsRehydratesOnceThenReusesDecodedObjects() {
        val dir = folder.newFolder()
        val first = LookupDisk(dir)
        val initial = first.lookup<Map<Int, TmdbEpisodeEnrichment>>("seasons", 128) { it.size }
        repeat(40) { season ->
            initial[season.toString()] = (1..24).associateWith {
                TmdbEpisodeEnrichment("Episode $it", "Description ".repeat(40), null, null, 45)
            }
        }
        first.cache.shutdown()
        val next = LookupDisk(dir)
        val seasons = next.lookup<Map<Int, TmdbEpisodeEnrichment>>("seasons", 128) { it.size }
        val times = LongArray(40) { season ->
            val key = season.toString()
            val start = System.nanoTime()
            val result = requireNotNull(seasons[key])
            val elapsed = System.nanoTime() - start
            assertEquals(24, result.size)
            assertSame(result, seasons[key])
            elapsed
        }.sorted()
        val hot = requireNotNull(seasons.peek("39"))
        val start = System.nanoTime()
        repeat(10_000) { assertSame(hot, seasons["39"]) }
        val warmNs = (System.nanoTime() - start) / 10_000
        println("24 episodes per season, host disk median ${times[20] / 1000} us, p95 ${times[37] / 1000} us, RAM average $warmNs ns")
        next.cache.shutdown()
    }

    @Test fun brokenEntryIsAMissAndCanBeReplaced() {
        val disk = LookupDisk(folder.newFolder())
        disk.lookup<String>("source", 0)["item"] = "old"
        disk.cache.openSnapshot("source:item")!!.use { it.data.toFile().writeText("corrupt") }
        val cache = disk.lookup<String>("source", 0)
        assertNull(cache["item"])
        cache["item"] = "new"
        assertEquals("new", cache["item"])
        disk.cache.shutdown()
    }
}
