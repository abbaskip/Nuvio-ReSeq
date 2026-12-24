package com.nuvio.tv.core.usenet

import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.data.privatehome.PrivateUsenet
import com.nuvio.tv.data.privatehome.PrivateUsenetSource
import com.nuvio.tv.data.remote.dto.MetaPreviewDto
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.repository.MetaRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class NzbIndexTest {
    private val config = UsenetSourceConfiguration(nzbIndexEnabled = true,
        providers = listOf(UsenetProvider(host = "news.test", name = "Primary"),
            UsenetProvider(host = "disabled.test", enabled = false)))
    private fun MockWebServer.source() = NzbIndex(NzbIndexClient(url("/api/"), 0))
    private fun MockWebServer.reply(data: String) {
        enqueue(MockResponse().setBody("""{"data":$data,"error":false,"errorMessage":""}"""))
    }
    private fun inspect(name: String) = NzbIndexVideo.inspect(NzbIndexCollection("a", name, fileCount = 1))

    @Test fun settingsAndQueries() {
        val old = Json.decodeFromString<UsenetSourceConfiguration>("{}")
        assertFalse(old.nzbIndexEnabled || old.nzbIndexShowUnverified)
        assertTrue(config.nzbIndexReady)
        assertFalse(config.ready)
        assertFalse(config.copy(providers = emptyList()).nzbIndexReady)
        assertEquals("Big Buck Bunny", NzbIndex.query(UsenetSearchRequest(title = "Big Buck Bunny")))
        assertEquals("Show S03E07", NzbIndex.query(UsenetSearchRequest(title = "Show", season = 3, episode = 7, series = true)))
    }

    @Test fun filenamesAndSupportingEvidence() {
        for (ext in "MP4 MKV AVI MOV M4V WMV MPG MPEG TS M2TS WEBM FLV".split(" ")) {
            val hit = inspect("[1/1] \"Movie.$ext\" yEnc (1/77)")!!
            assertEquals(ext, hit.format)
            assertEquals(VideoConfidence.CONFIRMED, hit.confidence)
        }
        for (tag in "1080p 2160p x264 x265 HEVC WEB-DL BluRay".split(" ")) {
            assertEquals(VideoConfidence.LIKELY, inspect("Title.$tag")?.confidence)
        }
        for (name in listOf("Screenshot.png", "Title.1080p.txt", "Title.SAMPLE.mkv", "File.mkv.par2",
            "Title.vol000+01.par2", "Title.nfo", "Title.sfv", "File.MKV.jpg")) assertNull(name, inspect(name))
        for (suffix in listOf("rar", "part01.rar", "r02", "r101")) {
            assertEquals("RAR", inspect("Post.$suffix")?.archive)
        }
        assertEquals("7z", inspect("Post.7z.001")?.archive)
        assertEquals("7z", inspect("Post.7z")?.archive)
        assertEquals("split", inspect("abc.001")?.archive)
        assertEquals(VideoConfidence.UNVERIFIED, inspect("hash.part01.rar")?.confidence)
        assertEquals(VideoConfidence.UNVERIFIED, inspect("hash")?.confidence)
        val subject = NzbIndexCollection("id", "hash", subject = "Film.HEVC", files = listOf(
            NzbIndexFile(name = "cover.jpg"), NzbIndexFile(subject = "sample.mp4"), NzbIndexFile(filename = "Film.webm")))
        assertEquals("WEBM", NzbIndexVideo.inspect(subject)?.format)
        assertNull(NzbIndexVideo.inspect(subject.copy(files = subject.files!!.take(2))))
    }

    @Test fun paginatedResultsKeepEncodesAndEnrichParFirstCollectionWithoutDownloading() = runBlocking {
        MockWebServer().use { server ->
            val source = server.source()
            server.reply("""{"content":[
                {"id":"one","name":"[01/03] \"Film.1080p.par2\" yEnc","fileCount":3,"size":1073741824,"posted":1700000000},
                {"id":"two","name":"Film.720p.mkv","complete":false},
                {"id":"unverified","name":"hash.7z.001","fileCount":1},
                {"id":"other","name":"Film.1080p.sample.mp4","fileCount":1}
                ],"page":{"number":0,"totalPages":2}}""")
            server.reply("""{"id":"one","complete":true,"files":[{"name":"Film.1080p.par2"},
                {"name":"Film.1080p.part1.rar"},{"name":"Film.1080p.part2.rar"}]}""")
            server.reply("""{"content":[{"id":"two","name":"Film.720p.mkv"},
                {"id":"three","name":"Film.2160p.mkv"}],"page":{"number":1,"totalPages":2}}""")
            val lists = mutableListOf<List<UsenetRelease>>()
            val result = source.search("Film & title", config) { lists += it }
            assertEquals("two", lists.first().single().releaseGuid)
            assertEquals(listOf("three", "two", "one"), result.map { it.releaseGuid })
            val archived = result.last()
            assertEquals(1700000000000L, archived.publishedAt)
            val label = archived.nzbIndexLabel(null)
            for (value in listOf("RAR", "1080p", "Likely video", "1.00 GiB", "Complete")) assertTrue(label, value in label)
            assertTrue("Incomplete" in result[1].nzbIndexLabel(null))
            val stream = archived.nzbIndexStream(null, config, UsenetConfiguration(), 4, 2)
            assertTrue(stream.isNzbIndex)
            assertFalse(StreamAutoPlaySelector.isPlayable(stream))
            assertEquals(config.servers(), stream.usenet!!.servers)
            assertEquals(4, stream.usenet!!.season)
            assertEquals(2, stream.usenet!!.episode)
            assertEquals(server.url("/api/download/one.nzb").toString(), stream.usenet!!.nzbUrl)
            assertTrue(stream.usenet!!.filters.isEmpty())
            val all = source.search("Film & title", config.copy(nzbIndexShowUnverified = true))
            assertEquals("unverified", all.last().releaseGuid)
            assertEquals(3, server.requestCount)
            val search = server.takeRequest().requestUrl!!
            assertEquals("/api/search", search.encodedPath)
            assertEquals("Film & title", search.queryParameter("q"))
            assertEquals(setOf("q", "page", "max"), search.queryParameterNames)
            assertEquals("/api/collection/one", server.takeRequest().path)
            assertEquals("1", server.takeRequest().requestUrl!!.queryParameter("page"))
        }
    }

    @Test fun formatsBreakTiesAfterVideoEvidenceBeforeLimit() = runBlocking {
        MockWebServer().use { server ->
            server.reply("""{"content":[
                {"id":"sdr","name":"Film.2160p.SDR.x264.mkv"},
                {"id":"hdr","name":"Film.2160p.HDR10Plus.DTS.HEVC.mkv"},
                {"id":"incomplete","name":"Film.2160p.DV.Atmos.HEVC.mkv","complete":false},
                {"id":"likely","name":"Film.2160p.DV.Atmos.HEVC","fileCount":1}
            ]}""")
            val results = server.source().search("Film", config.copy(maxResults = 2))
            assertEquals(listOf("hdr", "sdr"), results.map { it.releaseGuid })
        }
    }

    @Test fun detailBudgetAndTransientRetry() = runBlocking {
        MockWebServer().use { server ->
            val source = server.source()
            server.enqueue(MockResponse().setResponseCode(503))
            val posts = (1..15).joinToString(",") { """{"id":"$it","name":"hash","fileCount":2}""" }
            server.reply("""{"content":[$posts]}""")
            repeat(4) { i -> server.reply("""{"id":"${i+1}","files":[{"name":"Film.mp4"},{"name":"Film.par2"}]}""") }
            assertEquals(4, source.search("Film", config).size)
            assertEquals(6, server.requestCount)
        }
    }

    @Test fun quotaPausesFurtherRequestsAndCancellationReleasesGate() = runBlocking {
        MockWebServer().use { server ->
            val source = server.source()
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val job = async(Dispatchers.IO) { source.search("cancel", config) }
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            withTimeout(2000) { job.cancelAndJoin() }
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "60"))
            repeat(2) {
                try {
                    source.search("throttled", config)
                    fail("Expected cooldown")
                } catch (_: IndexerCooldownException) { }
            }
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun privateHomeManualAndAutomaticSearchAreSessionLocalAndUseSceneRank() = runBlocking {
        MockWebServer().use { server ->
            val session = PrivateUsenet(config, UsenetConfiguration(), mockk(), server.source())
            assertEquals(listOf(PrivateUsenetSource.NZB_INDEX), session.sources)
            val page = """{"content":[{"id":"a","name":"Fixture.Title.1080p.mkv"},
                {"id":"b","name":"Not.Related.720p.mp4"}]}"""
            server.reply(page)
            val item = MetaPreviewDto(id = "opaque", name = "Fixture Title")
            val results = session.automatic(item, null, null) { error("No fallback needed") }
            assertEquals("a", results.single().releaseGuid)
            assertEquals("Fixture Title", server.takeRequest().requestUrl!!.queryParameter("q"))
            assertEquals(2, session.search("Fixture Title", null).size)
            server.reply(page)
            val second = PrivateUsenet(config, UsenetConfiguration(), mockk(), server.source())
            second.search("Fixture Title", null)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun directIndexerAndRawSearchHaveIndependentGroups() = runBlocking {
        MockWebServer().use { server ->
            val indexer = UsenetIndexer(name = "Test", apiUrl = "https://example.test")
            val client = mockk<NewznabClient>()
            coEvery { client.capabilities(any()) } returns NewznabCapabilities()
            coEvery { client.search(indexer, any(), any()) } returns listOf(
                UsenetRelease("Film.1080p", "https://example.test/1", indexerId = indexer.id))
            val meta = mockk<Meta> {
                every { name } returns "Film"
                every { releaseInfo } returns "2020"
            }
            val metas = mockk<MetaRepository>()
            every { metas.getCachedMeta("movie", "tt1") } returns meta
            val service = BuiltInUsenetService(client, mockk(), mockk(), metas = metas, nzbIndex = server.source())
            server.reply("""{"content":[{"id":"a","name":"Film.2020.1080p.mkv"},{"id":"b","name":"Film.2011.mp4"}]}""")
            val cfg = config.copy(enabled = true, indexers = listOf(indexer))
            val groups = service.search(cfg, "movie", "tt1", null, null).toList().mapNotNull { it.group }
            assertEquals(setOf("Direct Usenet", "NZBIndex"), groups.map { it.addonName }.toSet())
            assertEquals("a", groups.last { it.addonName == NzbIndex.NAME }.streams.single().queueReleaseId)
            assertEquals(1, server.requestCount)
            val rawOnly = service.search(config, "movie", "tt1", null, null).toList()
            assertEquals(NzbIndex.NAME, rawOnly.single().group?.addonName)
            val disabled = service.search(cfg.copy(nzbIndexEnabled = false), "movie", "tt1", null, null).toList()
            assertEquals(BuiltInUsenetService.GROUP_NAME, disabled.single().group?.addonName)
            assertEquals(1, server.requestCount)

            // A stalled raw endpoint must not block the curated group or collection cancellation.
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val fresh = BuiltInUsenetService(client, mockk(), mockk(), metas = metas, nzbIndex = server.source())
            val first = withTimeout(3000) { fresh.search(cfg, "movie", "tt1", null, null).first { it.group != null } }
            assertEquals(BuiltInUsenetService.GROUP_NAME, first.group?.addonName)
        }
    }
}
