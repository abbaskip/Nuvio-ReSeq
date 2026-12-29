package com.nuvio.tv.livetv.ondemand

import com.nuvio.tv.domain.model.*
import com.nuvio.tv.core.streams.streamSourceKey
import com.nuvio.tv.core.usenet.BuiltInUsenetService
import com.nuvio.tv.data.local.validateStreamSourceSelections
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.ui.screens.stream.prepareStreamEmission
import io.mockk.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IptvStreamSourcesTest {
    private fun addon(name: String) = Addon(name, name, version = "1", description = null, logo = null,
        baseUrl = "https://$name.example.test", catalogs = emptyList(), types = emptyList(), resources = emptyList())
    private fun playlist(id: String, name: String = id) = PlaylistSource(id, name, "", xtreamServer = "https://portal.example.test",
        xtreamUsername = "synthetic-user", xtreamPassword = "synthetic-password", importVod = true)
    @Test fun metadataOnlyProviderKeepsFirstPlaceWhenItReturnsAfterUpdate() {
        val bingecat = addon("Bingecat").copy(resources = listOf(AddonResource("meta", listOf("series"), null)))
        val stream = addon("stream")
        val extra = addon("new-stream").copy(resources = listOf(AddonResource("stream", listOf("series"), null)))
        val iptv = playlist("main")
        val saved = listOf(stream.baseUrl, "iptv-playlist:main").map(::streamSourceKey)
        fun rows(installed: List<Addon>) =
            IptvStreamSources.mixedSources(installed, listOf(iptv), saved, emptySet()).map { it.baseUrl }
        assertEquals(listOf(stream.baseUrl, "iptv-playlist:main"), rows(listOf(stream)))
        assertEquals(listOf(bingecat.baseUrl, stream.baseUrl, "iptv-playlist:main", extra.baseUrl),
            rows(listOf(bingecat, extra, stream)))
    }

    @Test fun `each playlist is independently interleaved with normal addons`() {
        val a = addon("one"); val b = addon("two")
        val sources = IptvStreamSources.mixedSources(listOf(a, b), listOf(playlist("p1"), playlist("p2")),
            listOf(a.baseUrl, "iptv-playlist:p1", b.baseUrl, "iptv-playlist:p2"), emptySet())
        assertEquals(listOf(a.baseUrl, "iptv-playlist:p1", b.baseUrl, "iptv-playlist:p2"), sources.map { it.baseUrl })
        assertTrue(sources.filter { IptvStreamSources.isPlaylist(it.baseUrl) }.all { it.catalogs.isEmpty() && it.resources.single().name == "stream" })
        assertFalse(sources.toString().contains("synthetic-password"))
    }
    @Test fun `Direct Usenet keeps its order beside IPTV and real addons`() {
        val real = addon("one")
        val direct = addon(BuiltInUsenetService.GROUP_NAME).copy(baseUrl = BuiltInUsenetService.SOURCE_KEY)
        val saved = listOf("iptv-playlist:p1", direct.baseUrl, com.nuvio.tv.core.streams.streamSourceKey(real.baseUrl))
        validateStreamSourceSelections(mapOf("order" to org.json.JSONArray(saved).toString()))

        val enabled = IptvStreamSources.mixedSources(listOf(real), listOf(playlist("p1")), saved, emptySet(), direct = direct)
        assertEquals(listOf("iptv-playlist:p1", direct.baseUrl, real.baseUrl), enabled.map { it.baseUrl })
        val absent = IptvStreamSources.mixedSources(listOf(real), listOf(playlist("p1")), saved, emptySet())
        assertEquals(listOf("iptv-playlist:p1", real.baseUrl), absent.map { it.baseUrl })
    }

    @Test fun `app priority is shared by the manual picker and manager only`() = runBlocking {
        val first = addon("one")
        val last = addon("two")
        val key = com.nuvio.tv.launcher.WatchHub.KEY
        val order = listOf(first.baseUrl,key,"iptv-playlist:p1",last.baseUrl)
        fun rows(include: Boolean) = IptvStreamSources.mixedSources(listOf(last,first),listOf(playlist("p1")),
            order.map(::streamSourceKey),emptySet(),includeApps = include)
        assertEquals(order,rows(true).map { it.baseUrl })
        assertEquals(order - key,rows(false).map { it.baseUrl })
        assertTrue(rows(true)[1].resources.isEmpty())
        val names = rows(true).map { it.displayName }
        assertEquals("Streaming apps",names[1])
        val results = names.reversed().map { AddonStreams(it,null,emptyList()) }
        assertEquals(names,prepareStreamEmission(results,names,emptySet(),emptyList(),null).groups.map { it.addonName })
        val addons = mockk<AddonRepository>(relaxed = true)
        val prefs = mockk<AddonPreferences>(relaxed = true)
        val facade = IptvStreamSources(addons,prefs,mockk(relaxed = true))
        facade.setOrder(rows(true))
        facade.setEnabled(key,false)
        coVerify { addons.setStreamSourceOrder(order) }
        coVerify { prefs.setPlaylistStreamEnabled(key,false) }
        coVerify(exactly = 0) { addons.setAddonOrder(any()) }
        coVerify(exactly = 0) { addons.setAddonEnabled(key,any()) }
    }

    @Test fun `cold refresh and replaced addon keys keep real slots above IPTV and Usenet`() {
        val a = addon("first")
        val b = addon("second")
        val c = addon("third")
        val direct = addon("usenet").copy(baseUrl = BuiltInUsenetService.SOURCE_KEY)
        val virtual = listOf(direct.baseUrl, "iptv-playlist:p1")
        fun rows(installed: List<Addon>, saved: List<String>) = IptvStreamSources.mixedSources(
            installed, listOf(playlist("p1")), saved.map(::streamSourceKey), emptySet(), direct = direct
        ).map { it.baseUrl }
        val old = listOf("https://old.test/one", "https://old.test/two") + virtual + "https://old.test/three"
        assertEquals(virtual, rows(emptyList(), old))
        assertEquals(listOf(a.baseUrl, b.baseUrl) + virtual + c.baseUrl, rows(listOf(a,b,c), old))
        assertEquals(listOf(a.baseUrl, b.baseUrl) + virtual, rows(listOf(a,b), virtual))
        val saved = listOf(a.baseUrl, b.baseUrl) + virtual + c.baseUrl
        assertEquals(virtual + c.baseUrl, rows(listOf(c), saved))
        assertEquals(saved, rows(listOf(c,b,a), saved))
    }

    @Test fun `duplicate playlist names remain distinct sources`() {
        val sources = IptvStreamSources.mixedSources(emptyList(), listOf(playlist("p1", "Same"), playlist("p2", "Same")), emptyList(), emptySet())
        assertEquals(2, sources.map { it.displayName }.distinct().size)
        assertEquals(2, sources.map { it.baseUrl }.distinct().size)
    }
    @Test fun `settings and manual picker keep two AIOStreams instances above Usenet and IPTV after refresh`() {
        val first = addon("AIOStreams").copy(baseUrl = "https://aio.example.test/first", displayName = "AIO 1")
        val second = first.copy(baseUrl = "https://aio.example.test/second", displayName = "AIO 2")
        val direct = addon(BuiltInUsenetService.GROUP_NAME).copy(baseUrl = BuiltInUsenetService.SOURCE_KEY)
        val lower = first.copy(baseUrl = "https://aio.example.test/third", displayName = "AIO 3")
        val new = addon("new")
        val playlists = listOf(playlist("p1"), playlist("p2"))
        val saved = listOf(first.baseUrl, second.baseUrl, "iptv-playlist:p1", direct.baseUrl,
            lower.baseUrl, "iptv-playlist:p2").map(::streamSourceKey)

        fun reload(vararg installed: Addon) = IptvStreamSources.mixedSources(
            installed.toList(), playlists, saved, emptySet(), direct = direct
        ).map { it.displayName }

        val expected = listOf("AIO 1", "AIO 2", "IPTV · p1", "Direct Usenet", "AIO 3", "IPTV · p2")
        assertEquals(expected, reload(lower, first, second))
        assertEquals(expected - "AIO 2" + "new", reload(new, lower, first))
        val refreshed = reload(new, lower, first, second)
        assertEquals(expected + "new", refreshed)
        val results = expected.reversed().map { AddonStreams(it, null, emptyList()) }
        val manual = prepareStreamEmission(results, refreshed, emptySet(), emptyList(), null)
        assertEquals(expected, manual.groups.map { it.addonName })
    }
    @Test fun `source disable does not remove a playlist or another provider`() {
        val sources = IptvStreamSources.mixedSources(emptyList(), listOf(playlist("p1"), playlist("p2")), emptyList(), setOf("iptv-playlist:p1"))
        assertFalse(sources.first().enabled); assertTrue(sources.last().enabled)
    }
    @Test fun `refresh cannot reorder addons on the same side of a saved playlist`() {
        val a = addon("one"); val b = addon("two"); val c = addon("new")
        val sources = IptvStreamSources.mixedSources(listOf(b, a, c), listOf(playlist("p1"), playlist("p2")),
            listOf(a.baseUrl, b.baseUrl, "iptv-playlist:p1", "iptv-playlist:p2"), emptySet())
        assertEquals(listOf(a.baseUrl, b.baseUrl, "iptv-playlist:p1", "iptv-playlist:p2", c.baseUrl), sources.map { it.baseUrl })
    }
    @Test fun `temporarily missing playlists do not duplicate or drop real addons`() {
        val a = addon("one"); val b = addon("two")
        val sources = IptvStreamSources.mixedSources(listOf(a, b), listOf(playlist("p2")), listOf("iptv-playlist:missing", a.baseUrl, b.baseUrl), emptySet())
        assertEquals(setOf(a.baseUrl, b.baseUrl, "iptv-playlist:p2"), sources.map { it.baseUrl }.toSet())
    }
    @Test fun `legacy placement is retained until the user sets an individual order`() {
        val a = addon("one"); val b = addon("two")
        assertEquals(listOf(a.baseUrl, "iptv-playlist:p1", b.baseUrl), IptvStreamSources.mixedSources(listOf(a, b), listOf(playlist("p1")), emptyList(), emptySet(), "AFTER_FIRST").map { it.baseUrl })
    }
    @Test fun `mixed ordering never sends a virtual playlist to addon sync`() = runBlocking {
        val addons = mockk<AddonRepository>(relaxed = true); val prefs = mockk<AddonPreferences>(relaxed = true)
        val facade = IptvStreamSources(addons, prefs, mockk(relaxed = true))
        val real = addon("one")
        val all = IptvStreamSources.mixedSources(listOf(real), listOf(playlist("p1")), emptyList(), emptySet())
        facade.setOrder(all)
        coVerify(exactly = 0) { addons.setAddonOrder(any()) }
        coVerify { addons.setStreamSourceOrder(listOf(real.baseUrl, "iptv-playlist:p1")) }
        facade.setEnabled("iptv-playlist:p1", false)
        coVerify { prefs.setPlaylistStreamEnabled("iptv-playlist:p1", false) }
        coVerify(exactly = 0) { addons.setAddonEnabled("iptv-playlist:p1", any()) }
    }
}
