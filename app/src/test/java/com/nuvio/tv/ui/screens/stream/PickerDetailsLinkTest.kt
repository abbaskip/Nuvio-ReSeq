package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.domain.deeplink.AppDeepLink
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.navigation.Screen
import org.junit.Assert.*
import org.junit.Test

class PickerDetailsLinkTest {
    private val link = Stream(name = "Open item details", title = null, description = null, url = null, ytId = null,
        infoHash = null, fileIdx = null, externalUrl = "nuvio://details/movie/tt1234567", behaviorHints = null,
        addonName = "People Search", addonLogo = null)
    private val playable = link.copy(url = "https://example.invalid/film.mkv", externalUrl = null)
    private val result = StreamScreenUiState(isLoading = false, sourcesFinished = true, allStreams = listOf(link))

    @Test fun opensOnlyAfterSourceCompletionWithAutoplayOnOrOff() {
        for (autoplay in listOf(true, false)) {
            val waiting = result.copy(isDirectAutoPlayFlow = autoplay, sourcesFinished = false)
            assertNull(waiting.singlePickerDetails(true, false))
            assertEquals(AppDeepLink.Meta("movie", "tt1234567"),
                waiting.copy(sourcesFinished = true).singlePickerDetails(true, false))
        }
        assertNull(result.copy(error = "sources unavailable").singlePickerDetails(true, false))
        assertNull(result.copy(allStreams = emptyList()).singlePickerDetails(true, false))
    }

    @Test fun aSecondResultEvenHiddenByAFilterOrIdenticalKeepsThePicker() {
        for (other in listOf(playable, link, link.copy(externalUrl = "https://example.invalid/info"))) {
            val filtered = result.copy(allStreams = listOf(link, other), filteredStreams = listOf(link))
            assertNull(filtered.singlePickerDetails(true, false))
        }
        assertNull(result.singlePickerDetails(userOpenedPicker = true, hasExtraResult = true))
        assertNull(result.copy(autoPlayStream = playable).singlePickerDetails(true, false))
    }

    @Test fun onlyPureExternalLinksParsedAsDetailsCanOpen() {
        for (other in listOf(playable, link.copy(url = playable.url), link.copy(ytId = "video"),
            link.copy(infoHash = "hash"), link.copy(externalUrl = "https://example.invalid/info"),
            link.copy(externalUrl = "nuvio://party/ABCDEF"), link.copy(externalUrl = "nuvio://addon.example/manifest.json"),
            link.copy(externalUrl = "nuvio://details/movie/"))) {
            assertNull(result.copy(allStreams = listOf(other)).singlePickerDetails(true, false))
        }
        assertEquals(AppDeepLink.Meta("series", "tmdb:42"), result.copy(allStreams = listOf(
            link.copy(externalUrl = "nuvio://meta?type=series&tmdb=42"))).singlePickerDetails(true, false))
    }

    @Test fun automaticRoutesCannotRedirectAndLinksNeverEnterAutoplayCompetition() {
        assertNull(result.singlePickerDetails(userOpenedPicker = false, hasExtraResult = false))
        for (mode in listOf(StreamAutoPlayMode.FIRST_STREAM, StreamAutoPlayMode.REGEX_MATCH)) {
            fun pick(streams: List<Stream>) = StreamAutoPlaySelector.selectAutoPlayStream(streams, mode, ".*",
                StreamAutoPlaySource.ALL_SOURCES, setOf(link.addonName), emptySet(), emptySet())
            assertNull(pick(listOf(link)))
            assertEquals(playable, pick(listOf(link, playable)))
        }
        assertFalse(Screen.Stream.createRoute("episode", "series", "Next").contains("userOpenedPicker=true"))
        assertTrue(Screen.Stream.createRoute("film", "movie", "Film", userOpenedPicker = true).contains("userOpenedPicker=true"))
    }
}
