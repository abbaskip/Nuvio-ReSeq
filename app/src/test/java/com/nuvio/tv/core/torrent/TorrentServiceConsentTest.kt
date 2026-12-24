package com.nuvio.tv.core.torrent

import android.content.Context
import com.nuvio.engine.NuvioEngine
import com.nuvio.engine.NuvioEngineStats
import com.nuvio.engine.NuvioStream
import com.nuvio.tv.R
import io.mockk.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TorrentServiceConsentTest {
    @get:Rule val folder = TemporaryFolder()
    private val hash = "1234567890abcdef".repeat(2) + "12345678"
    private val config = MutableStateFlow(TorrentSettingsData())
    private val settings = mockk<TorrentSettings>()
    private val context = mockk<Context>(relaxed = true)
    private val engine = mockk<NuvioEngine>(relaxed = true)
    private val closed = CompletableDeferred<Unit>()

    @Before fun setup() {
        every { context.cacheDir } returns folder.root
        every { context.noBackupFilesDir } returns folder.root
        every { context.getSystemService(android.app.ActivityManager::class.java) } returns null
        every { context.getString(R.string.p2p_disabled_message) } returns "P2P disabled"
        every { settings.settings } returns config
        mockkObject(NuvioEngine.Companion)
        every { NuvioEngine.create(any(), any()) } returns engine
        every { NuvioEngine.version } returns "test"
        every { NuvioEngine.protocolBackendVersion } returns "test"
        every { engine.stats } returns MutableStateFlow(NuvioEngineStats())
        every { engine.events } returns emptyFlow()
        coEvery { engine.addMagnet(any()) } returns hash
        coEvery { engine.prepareStream(any(), any(), any(), any(), any()) } returns
            NuvioStream("stream", "http://localhost/test", hash, 0, 100L)
        coEvery { engine.shutdown() } coAnswers { closed.complete(Unit); Unit }
    }

    @After fun reset() = unmockkObject(NuvioEngine.Companion)

    @Test fun disabledBlocksEveryStartAndClearsCacheWithoutCreatingAnEngine() = runBlocking {
        val service = TorrentService(context, settings)
        val payload = File(folder.root, "nuvio-engine/payload/chunks")
        assertTrue(payload.mkdirs())
        repeat(2) {
            val failure = runCatching { service.startStream(hash, null) }.exceptionOrNull()
            assertEquals("P2P disabled", failure?.message)
        }
        service.clearCache()
        assertFalse(payload.exists())
        assertEquals(TorrentState.Idle, service.state.value)
        verify(exactly = 0) { NuvioEngine.create(any(), any()) }
        coVerify(exactly = 0) { engine.addMagnet(any()) }
    }

    @Test fun unreadableConsentNeverStartsTheEngine() = runBlocking {
        val unreadable = java.util.concurrent.atomic.AtomicBoolean(true)
        every { settings.settings } returns flow {
            if (unreadable.get()) throw IOException("unreadable")
            emit(TorrentSettingsData())
        }
        val service = TorrentService(context, settings)
        try {
            assertTrue(runCatching { service.startStream(hash, 0) }.exceptionOrNull() is IOException)
        } finally {
            unreadable.set(false)
        }
        verify(exactly = 0) { NuvioEngine.create(any(), any()) }
    }

    @Test fun switchingOffStopsEvenARetainedStreamAndBlocksReuse() = runBlocking {
        config.value = TorrentSettingsData(p2pEnabled = true)
        val service = TorrentService(context, settings)
        val url = service.startStream(hash, 0)
        val owner = requireNotNull(service.retainStream(url))
        config.value = TorrentSettingsData()
        withTimeout(5000) { closed.await() }
        assertEquals(TorrentState.Idle, service.state.value)
        assertNull(service.retainStream(url))
        owner.close()
        assertTrue(runCatching { service.startStream(hash, 0) }.isFailure)
        coVerify(exactly = 1) { engine.addMagnet(any()) }
        coVerify(exactly = 1) { engine.stopStream("stream") }
    }

    @Test fun revocationCancelsAnInFlightStartAndRejectsAQueuedStart() = runBlocking {
        val adding = CompletableDeferred<Unit>()
        coEvery { engine.addMagnet(any()) } coAnswers {
            adding.complete(Unit)
            awaitCancellation()
        }
        config.value = TorrentSettingsData(p2pEnabled = true)
        val service = TorrentService(context, settings)
        val first = async { runCatching { service.startStream(hash, null) } }
        withTimeout(5000) { adding.await() }
        val second = async { runCatching { service.startStream(hash, 1) } }
        config.value = TorrentSettingsData()
        withTimeout(5000) {
            closed.await()
            assertTrue(first.await().isFailure)
            assertTrue(second.await().isFailure)
        }
        coVerify(exactly = 1) { engine.addMagnet(any()) }
        coVerify(exactly = 0) { engine.prepareStream(any(), any(), any(), any(), any()) }
    }
}
