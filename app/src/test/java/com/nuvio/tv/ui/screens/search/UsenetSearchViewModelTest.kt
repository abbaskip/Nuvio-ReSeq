package com.nuvio.tv.ui.screens.search

import android.content.Context
import androidx.lifecycle.ViewModelStore
import com.nuvio.tv.R
import com.nuvio.tv.core.usenet.*
import io.mockk.*
import com.nuvio.tv.mobile.MobileDownloadService
import com.nuvio.tv.mobile.MobileVideo
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UsenetSearchViewModelTest {
    private val store = ViewModelStore()
    private val active = MutableStateFlow(1)
    private val profileManager = mockk<com.nuvio.tv.core.profile.ProfileManager> { every { activeProfileId } returns active }
    private val offline = mockk<com.nuvio.tv.mobile.MobileOfflineMedia>(relaxed = true)
    private val server = MockWebServer()
    private val client = NewznabClient(object : NewznabStateStorage {
        override fun load(): String? = null
        override fun save(value: String) = Unit
    })
    private fun indexer(name: String) = UsenetIndexer(id = name, name = name, apiUrl = server.url("/$name/api").toString(),
        apiKey = "fixture-secret", searchUserAgent = "Search/1", downloadUserAgent = "Grab/2", fetchResultsLimit = 7)
    private fun reply(title: String) {
        server.enqueue(MockResponse().setBody("""<caps><searching><search available="yes" supportedParams="q"/></searching></caps>"""))
        server.enqueue(MockResponse().setBody("""<rss><channel><item><title>$title</title>
            <enclosure type="application/x-nzb" url="/get?apikey=fixture-secret" length="1200000000"/>
            </item></channel></rss>"""))
    }
    private val config = UsenetSourceConfiguration(nzbIndexEnabled = true,
        providers = listOf(UsenetProvider(host = "news.test")))
    private val profiles = MutableStateFlow(1 to Result.success(config))

    @Before fun setup() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun cleanup() {
        store.clear()
        Dispatchers.resetMain()
        server.shutdown()
    }

    private suspend fun model(): UsenetSearchViewModel {
        val sources = mockk<UsenetSourceSettings>()
        every { sources.snapshots } returns profiles
        val context = mockk<Context>(relaxed = true)
        every { context.getString(R.string.usenet_direct_provider_needed) } returns "Provider needed"
        every { context.getString(R.string.search_no_results_title) } returns "No results"
        val index = NzbIndex(NzbIndexClient(server.url("/api/"), 0))
        every { context.getString(R.string.tv_download_started) } returns "Started"
        every { context.getString(R.string.tv_download_exists) } returns "Already downloaded"
        every { offline.transfers } returns MutableStateFlow(emptyMap())
        val settings = mockk<UsenetSettings> { every { this@mockk.settings } returns MutableStateFlow(UsenetConfiguration()) }
        val vm = UsenetSearchViewModel(sources, settings, DirectUsenetSearch(index, client), context, profileManager, offline)
        store.put("direct", vm)
        withTimeout(5000) { vm.enabled.first { it } }
        return vm
    }

    @Test fun directSearchUsesTheExactQueryAndDoesNotDownloadResults() = runBlocking {
        val vm = model()
        server.enqueue(MockResponse().setBody("""{"data":{"content":[{"id":"42","name":"A.1080p.mkv"}]}}"""))
        vm.open("  A & B S01E02  ")
        withTimeout(5000) { while (vm.loading) delay(10) }
        assertEquals("42", vm.results.single().releaseGuid)
        val request = server.takeRequest().requestUrl!!
        assertEquals("/api/search", request.encodedPath)
        assertEquals("A & B S01E02", request.queryParameter("q"))
        vm.edit("a different query")
        assertTrue(vm.results.isEmpty())
        assertEquals(1, server.requestCount)
        vm.close()
        assertFalse(vm.visible)
        assertEquals("", vm.query)
    }

    @Test fun resubmittingOrClosingClearsThePreviousViewport() = runBlocking {
        val vm = model()
        val posts = (1..12).joinToString(",") { """{"id":"$it","name":"Film-$it.mp4"}""" }
        repeat(2) { server.enqueue(MockResponse().setBody("""{"data":{"content":[$posts]}}""")) }
        vm.open("Film")
        withTimeout(5000) { while (vm.loading) delay(10) }
        val scrolled = UsenetSearchPosition(selectedIndex = 11, firstVisibleIndex = 8, scrollOffset = 32)
        vm.position = scrolled
        vm.submit()
        withTimeout(5000) { while (vm.loading) delay(10) }
        assertEquals(12, vm.results.size)
        assertEquals(UsenetSearchPosition(), vm.position)
        vm.position = scrolled
        vm.close()
        assertEquals(UsenetSearchPosition(), vm.position)
    }

    @Test fun emptyInputWaitsForSubmitAndDisablingClosesThePicker() = runBlocking {
        val vm = model()
        vm.open("   ")
        vm.submit()
        vm.edit("filename")
        assertEquals(0, server.requestCount)
        server.enqueue(MockResponse().setBody("""{"data":{"content":[]}}"""))
        vm.submit()
        withTimeout(5000) { while (vm.loading) delay(10) }
        assertEquals("No results", vm.message)
        profiles.value = 1 to Result.success(config.copy(nzbIndexEnabled = false))
        withTimeout(5000) { vm.enabled.first { !it } }
        assertFalse(vm.visible)
        assertTrue(vm.query.isEmpty())
    }

    @Test fun editingCancelsAnInFlightSearchAndKeepsTheNewResults() = runBlocking {
        val vm = model()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        vm.open("first")
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        vm.edit("second")
        server.enqueue(MockResponse().setBody("""{"data":{"content":[{"id":"2","name":"Second.mkv"}]}}"""))
        vm.submit()
        withTimeout(5000) { while (vm.loading) delay(10) }
        assertEquals("2", vm.results.single().releaseGuid)
        assertEquals(2, server.requestCount)
    }

    @Test fun downloadHandsResolvedVideoToOfflineServiceOnceAndHonoursProfile() = runBlocking {
        val vm = model()
        server.enqueue(MockResponse().setBody("""{"data":{"content":[{"id":"42","name":"Film.mp4"}]}}"""))
        vm.open("Film")
        withTimeout(5000) { while (vm.loading) delay(10) }
        val release = vm.results.single()
        val video = MobileVideo(1, "video", "nzbindex:42", "nzbindex:42", release.title)
        val playbackUrl = "http://127.0.0.1:10000/resolved-video"
        every { offline.find(video) } returns null
        mockkObject(UsenetPlayback, MobileDownloadService.Companion)
        try {
            coEvery { UsenetPlayback.resolve(any(), context = any()) } coAnswers {
                firstArg<com.nuvio.tv.domain.model.Stream>().copy(url = playbackUrl)
            }
            every { MobileDownloadService.enqueue(any(), video, playbackUrl, any(), false) } just Runs
            active.value = 2
            vm.download(release)
            coVerify(exactly = 0) { UsenetPlayback.resolve(any(), context = any()) }
            active.value = 1
            vm.download(release)
            withTimeout(5000) { while (vm.message != "Started") delay(10) }
            every { offline.find(video) } returns java.io.File("already-saved.mp4")
            vm.download(release)
            withTimeout(5000) { while (vm.message != "Already downloaded") delay(10) }
            verify(exactly = 1) { MobileDownloadService.enqueue(any(), video, playbackUrl, any(), false) }
            coVerify(exactly = 1) { UsenetPlayback.resolve(any(), context = any()) }
        } finally {
            unmockkObject(UsenetPlayback, MobileDownloadService.Companion)
        }
    }

    @Test fun selectionUsesOnlyEnabledIndexersAndWaitsForExplicitSubmit() = runBlocking {
        val a = indexer("First")
        val b = indexer("Second")
        profiles.value = 1 to Result.success(config.copy(enabled = true,
            indexers = listOf(a, b, indexer("Disabled").copy(enabled = false))))
        val vm = model()
        vm.open("  A & B.S01E02  ")
        assertEquals(listOf("NZBIndex", "First", "Second"), vm.indexers.map { it.name })
        assertFalse(vm.loading)
        assertEquals(0, server.requestCount)
        vm.toggle(vm.indexers[1])
        vm.toggle(vm.indexers[2])
        assertEquals(2, vm.selected.size)
        vm.toggle(vm.indexers[1])
        assertEquals(setOf(vm.indexers[2]), vm.selected)
        reply("Example.1080p")
        vm.submit()
        withTimeout(5000) { while (vm.loading) delay(10) }
        assertEquals("Second", vm.results.single().indexerName)
        assertEquals(2, server.requestCount)
        assertEquals("/Second/api", server.takeRequest().requestUrl!!.encodedPath)
        val search = server.takeRequest()
        val url = search.requestUrl!!
        assertEquals("search", url.queryParameter("t"))
        assertEquals("A & B.S01E02", url.queryParameter("q"))
        assertEquals("7", url.queryParameter("limit"))
        assertNull(url.queryParameter("cat"))
        assertEquals("Search/1", search.getHeader("User-Agent"))
        vm.toggle(null)
        assertTrue(vm.selected.isEmpty())
        assertTrue(vm.results.isEmpty())
        assertEquals("A & B.S01E02", vm.query)
        assertEquals(2, server.requestCount)
    }

    @Test fun newznabAloneSupportsPlayAndOfflineDownloadWithoutGuid() = runBlocking {
        val config = config.copy(nzbIndexEnabled = false, enabled = true, indexers = listOf(indexer("Only")))
        profiles.value = 1 to Result.success(config)
        val vm = model()
        reply("Example.1080p")
        vm.open("Example")
        withTimeout(5000) { while (vm.loading) delay(10) }
        val hit = vm.results.single()
        assertNull(hit.releaseGuid)
        val id = hit.directId()
        assertTrue(id.startsWith("usenet:"))
        assertFalse(id.contains("fixture-secret"))
        assertNotEquals(id, hit.copy(indexerId = "different").directId())
        assertNotEquals(id, hit.copy(nzbUrl = "https://example.test/b").directId())
        val video = MobileVideo(1, "video", id, id, hit.title)
        assertTrue(video.isDirectUsenetDownload)
        val local = "http://127.0.0.1:4567/video"
        every { offline.find(video) } returns null
        mockkObject(UsenetPlayback, MobileDownloadService.Companion)
        try {
            coEvery { UsenetPlayback.resolve(any(), context = any()) } coAnswers {
                val stream = firstArg<com.nuvio.tv.domain.model.Stream>()
                assertEquals("Grab/2", stream.behaviorHints?.proxyHeaders?.request?.get("User-Agent"))
                assertEquals(config.servers(), stream.usenet?.servers)
                assertEquals(hit.nzbUrl, stream.usenet?.nzbUrl)
                stream.copy(url = local)
            }
            every { MobileDownloadService.enqueue(any(), video, local, any(), false) } just Runs
            var opened: List<String>? = null
            vm.play(hit) { url, title, name -> opened = listOf(url, title, name) }
            assertEquals(listOf(local, hit.title, "Only"), opened)
            vm.download(hit)
            withTimeout(5000) { while (vm.message != "Started") delay(10) }
            verify(exactly = 1) { MobileDownloadService.enqueue(any(), video, local, any(), false) }
            active.value = 2
            vm.play(hit) { _, _, _ -> fail("Stale profile") }
            vm.download(hit)
            coVerify(exactly = 2) { UsenetPlayback.resolve(any(), context = any()) }
        } finally {
            unmockkObject(UsenetPlayback, MobileDownloadService.Companion)
        }
    }

    @Test fun allIndexersSearchConcurrentlyAndKeepReleaseIdsSeparate() = runBlocking {
        profiles.value = 1 to Result.success(config.copy(enabled = true, indexerFallback = true,
            indexers = listOf(indexer("First"), indexer("Second").copy(priority = 2))))
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val name = url.pathSegments.first()
                return MockResponse().setBody(when (url.queryParameter("t")) {
                    "caps" -> """<caps><searching><search available="yes" supportedParams="q"/></searching></caps>"""
                    "search" -> """<rss><channel><item><title>$name.1080p</title>
                        <guid>0123456789abcdef</guid><link>/get/$name</link></item></channel></rss>"""
                    else -> """{"data":{"content":[{"id":"1","name":"Hit.mkv"}]}}"""
                })
            }
        }
        val vm = model()
        vm.open("Hit")
        vm.submit()
        withTimeout(5000) { while (vm.loading) delay(10) }
        assertNull(vm.message)
        assertEquals(5, server.requestCount)
        assertEquals(setOf("NZBIndex", "First", "Second"), vm.results.map { it.indexerName }.toSet())
        assertEquals(3, vm.results.map { it.directId() }.distinct().size)
    }

    @Test fun allIndexersKeepOtherResultsWhenOneFailsAndResetOnProfileChange() = runBlocking {
        val first = indexer("First")
        val config = config.copy(enabled = true, indexers = listOf(first))
        profiles.value = 1 to Result.success(config)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) =
                if (request.requestUrl!!.encodedPath == "/api/search") {
                    MockResponse().setBody("""{"data":{"content":[{"id":"1","name":"Hit.mkv"}]}}""")
                } else MockResponse().setResponseCode(403)
        }
        val vm = model()
        vm.open("Hit")
        vm.submit()
        withTimeout(5000) { while (vm.loading) delay(10) }
        assertEquals(2, server.requestCount)
        assertEquals("Hit.mkv", vm.results.single().title)
        assertNotNull(vm.message)
        vm.toggle(vm.indexers.first())
        active.value = 2
        profiles.value = 2 to Result.success(config)
        withTimeout(5000) { while (vm.visible) delay(10) }
        assertTrue(vm.selected.isEmpty())
        assertTrue(vm.results.isEmpty())
        assertEquals("", vm.query)
    }

    @Test fun missingProviderGivesSetupAdviceWithoutSendingTheQuery() = runBlocking {
        profiles.value = 1 to Result.success(config.copy(providers = emptyList()))
        val vm = model()
        vm.open("film")
        assertEquals("Provider needed", vm.message)
        assertEquals(0, server.requestCount)
    }
}
