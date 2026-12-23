package com.nuvio.tv.core.debrid

import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.remote.api.PremiumizeApi
import com.nuvio.tv.data.remote.api.TorboxApi
import com.nuvio.tv.data.remote.dto.PremiumizeTransferDto
import com.nuvio.tv.data.remote.dto.TorboxCreateTorrentDataDto
import com.nuvio.tv.data.remote.dto.TorboxEnvelopeDto
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.screens.stream.canDownloadFile
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class CloudTransferTest {
    private val keys = MutableStateFlow(mapOf("premiumize" to "pm", "torbox" to "tb", "realdebrid" to "hidden"))
    private val store = mockk<DebridSettingsDataStore> { every { providerKeysForProfile(3) } returns keys }
    private val premiumize = mockk<PremiumizeApi>()
    private val torbox = mockk<TorboxApi>()
    private val transfers = CloudTransfer(store, premiumize, torbox)
    private val hash = "abcde12345".repeat(4)
    private val magnet = "magnet:?xt=urn:btih:$hash"
    private val source = Stream(null, null, null, "https://example.org/video.mp4?key=private",
        null, hash, 3, null, null, "Addon", null, sources = listOf("tracker:https://example.org/private"))

    @Test fun onlyTheTorrentIdentityIsShared() {
        assertEquals(magnet, source.cloudMagnet())
        assertEquals(magnet, source.copy(infoHash = null, url = "$magnet&tr=private").cloudMagnet())
        assertEquals(magnet, source.copy(infoHash = null, url = "torrent://$hash/3").cloudMagnet())
        assertNull(source.copy(infoHash = "$hash&tr=private").cloudMagnet())
        assertNull(source.copy(infoHash = null).cloudMagnet())
    }

    @Test fun downloadsExcludePlaylistsExternalLinksAndUnresolvedPeerSources() {
        assertTrue(source.canDownloadFile())
        assertFalse(source.copy(url = "https://example.org/live.M3U8?key=abc").canDownloadFile())
        assertFalse(source.copy(url = "https://example.org/live.mpd").canDownloadFile())
        assertFalse(source.copy(url = null, externalUrl = "https://example.org").canDownloadFile())
        assertFalse(source.copy(url = magnet).canDownloadFile())
    }

    @Test fun onlyConfiguredSupportedAccountsAreOfferedAndCredentialsAreRechecked() = runTest {
        assertEquals(listOf(DebridProviders.Premiumize, DebridProviders.Torbox), transfers.destinations(3).first())
        keys.value = mapOf("torbox" to "tb", "premiumize" to " ")
        assertEquals(listOf(DebridProviders.Torbox), transfers.destinations(3).first())
        assertFalse(transfers.submit(3, source, DebridProviders.Premiumize))
        assertFalse(transfers.submit(3, source.copy(infoHash = null), DebridProviders.Torbox))
        verify { listOf(premiumize, torbox) wasNot Called }
    }

    @Test fun premiumizeRequiresProviderSuccessAndATransferId() = runTest {
        coEvery { premiumize.createTransfer("Bearer pm", magnet) } returnsMany listOf(
            Response.success(PremiumizeTransferDto("error")),
            Response.success(PremiumizeTransferDto("success")),
            Response.success(PremiumizeTransferDto("success", "42"))
        )
        assertFalse(transfers.submit(3, source, DebridProviders.Premiumize))
        assertFalse(transfers.submit(3, source, DebridProviders.Premiumize))
        assertTrue(transfers.submit(3, source, DebridProviders.Premiumize))
        verify { torbox wasNot Called }
    }

    @Test fun torboxAcceptsUncachedTransfersWithoutRequestingPlayback() = runTest {
        coEvery { torbox.createTorrent("Bearer tb", any(), any(), any()) } coAnswers {
            val parts = (1..3).map { index ->
                val buffer = Buffer()
                arg<okhttp3.RequestBody>(index).writeTo(buffer)
                buffer.readUtf8()
            }
            assertEquals(listOf(magnet, "false", "false"), parts)
            Response.success(TorboxEnvelopeDto(true, TorboxCreateTorrentDataDto(torrentId = 123)))
        }
        assertTrue(transfers.submit(3, source, DebridProviders.Torbox))
        verify { premiumize wasNot Called }
    }
}
