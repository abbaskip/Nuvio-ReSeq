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
class NzbIndexSearchViewModelTest {
    private val store = ViewModelStore()
    private val active = MutableStateFlow(1)
    private val profileManager = mockk<com.nuvio.tv.core.profile.ProfileManager> { every { activeProfileId } returns active }
    private val offline = mockk<com.nuvio.tv.mobile.MobileOfflineMedia>(relaxed = true)
    private val server = MockWebServer()
    private val config = UsenetSourceConfiguration(nzbIndexEnabled = true,
        providers = listOf(UsenetProvider(host = "news.test")))
    private val profiles = MutableStateFlow(1 to Result.success(config))

    @Before fun setup() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun cleanup() {
        store.clear()
        Dispatchers.resetMain()
        server.shutdown()
    }

    private suspend fun model(): NzbIndexSearchViewModel {
        val sources = mockk<UsenetSourceSettings>()
        every { sources.snapshots } returns profiles
        val context = mockk<Context>(relaxed = true)
        every { context.getString(R.string.nzbindex_provider_needed) } returns "Provider needed"
        every { context.getString(R.string.search_no_results_title) } returns "No results"
        val index = NzbIndex(NzbIndexClient(server.url("/api/"), 0))
        every { context.getString(R.string.tv_download_started) } returns "Started"
        every { context.getString(R.string.tv_download_exists) } returns "Already downloaded"
        every { offline.transfers } returns MutableStateFlow(emptyMap())
        val settings = mockk<UsenetSettings> { every { this@mockk.settings } returns MutableStateFlow(UsenetConfiguration()) }
        val vm = NzbIndexSearchViewModel(sources, settings, index, context, profileManager, offline)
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
        val scrolled = NzbIndexPosition(selectedIndex = 11, firstVisibleIndex = 8, scrollOffset = 32)
        vm.position = scrolled
        vm.submit()
        withTimeout(5000) { while (vm.loading) delay(10) }
        assertEquals(12, vm.results.size)
        assertEquals(NzbIndexPosition(), vm.position)
        vm.position = scrolled
        vm.close()
        assertEquals(NzbIndexPosition(), vm.position)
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

    @Test fun missingProviderGivesSetupAdviceWithoutSendingTheQuery() = runBlocking {
        profiles.value = 1 to Result.success(config.copy(providers = emptyList()))
        val vm = model()
        vm.open("film")
        assertEquals("Provider needed", vm.message)
        assertEquals(0, server.requestCount)
    }
}
