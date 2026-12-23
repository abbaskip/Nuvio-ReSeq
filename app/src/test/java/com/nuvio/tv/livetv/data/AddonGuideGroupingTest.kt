package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.tv.livetv.multiview.buildMultiviewGuide
import com.nuvio.tv.livetv.parental.ParentalControls
import com.nuvio.tv.livetv.ui.buildUi
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test

class AddonGuideGroupingTest {
    private val source = PlaylistSource(
        id = "source", name = "PenguPlay · Channels", url = "", addonId = "pengu",
        addonCatalogId = "channels", addonCatalogType = "tv", addonInstallKey = "one"
    )

    private fun entry(genre: String) = M3uEntry(
        genre, null, null, null, genre, null, "reseq-addon://tv/$genre", emptyMap(), null
    )

    @Test
    fun fourCataloguesFromOneInstallationFormOnePlaylistWithFourGroups() {
        val titles = listOf("Channels", "American Football", "Soccer", "Basketball")
        val list = M3uChannelList(true)
        titles.forEachIndexed { i, title ->
            val add = list.appendFrom(source.copy(id = "source$i", name = "PenguPlay · $title", addonCatalogId = "cat$i"))
            add(entry("News"))
            add(entry("Sport"))
        }
        val channels = list.channels
        val user = LiveUserState(favorites = listOf(channels.first().key))
        val settings = LiveTvSettings()
        val groupId = channels.first().groupId
        val guide = mockk<LiveTvRepository>().buildUi(channels, user, settings, groupId, "", true, providerRanks = emptyMap())
        val multiview = buildMultiviewGuide(channels, user, settings, groupId, "", true)
        val groups = guide.groups.filter { !it.special }
        assertEquals(groups, multiview.groups.filter { !it.special })
        assertEquals(guide.channels, multiview.channels)
        assertEquals(titles.toSet(), groups.map { it.title }.toSet())
        assertEquals(4, groups.size)
        assertTrue(groups.all { it.count == 2 && it.sourceId == source.guidePlaylistId })
        assertEquals(setOf("PenguPlay"), channels.map { it.sourceName }.toSet())
        assertEquals(listOf("News", "Sport"), guide.channels.map { it.name })
        assertEquals("source0|reseq-addon://tv/News", channels.first().key)
        assertEquals("source0", channels.first().sourceId)
    }

    @Test
    fun separateInstallationsAndOrdinaryPlaylistsStayDistinct() {
        val list = M3uChannelList(true)
        list.appendFrom(source)(entry("Sport"))
        list.appendFrom(source.copy(id = "other", addonInstallKey = "two"))(entry("Sport"))
        list.appendFrom(PlaylistSource("m3u", "Cable · Home", "https://example.test"))(entry("Sport"))
        val (first, second, ordinary) = list.channels
        assertNotEquals(first.guidePlaylistId, second.guidePlaylistId)
        assertNotEquals(first.groupId, second.groupId)
        assertEquals("m3u", ordinary.guidePlaylistId)
        assertEquals("Cable · Home", ordinary.sourceName)
        assertEquals("m3u::Sport", ordinary.groupId)
        assertEquals("Sport", ordinary.group)
    }

    @Test
    fun renameKeepsGroupKeyAndOriginalGenreProtections() {
        val list = M3uChannelList(false)
        list.appendFrom(source)(entry("Sport"))
        val renamed = M3uChannelList(true)
        renamed.appendFrom(source.copy(name = "PenguPlay · Local"))(entry("Sport"))
        val channel = renamed.channels.single()
        assertEquals(list.channels.single().groupId, channel.groupId)
        assertEquals("Local", channel.group)
        assertTrue(LiveUserState(hiddenGroups = setOf("source::Sport")).isHiddenFromGuide(channel))
        assertTrue(ParentalControls.isLocked(channel, LiveTvSettings(parentalPin = "1234"), setOf("Sport")))
    }
}
