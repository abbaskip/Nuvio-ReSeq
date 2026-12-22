package com.nuvio.tv.launcher

import com.google.gson.JsonParser
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class AppCatalogueTest {
    private val bbc = AppTarget(SearchService.BBC, "bbc.iplayer.android")
    private val itv = AppTarget(SearchService.ITV, "air.ITVMobilePlayer")
    private val nine = AppTarget(SearchService.NINE, "au.com.ninenow.ctv")

    @Test fun ignoresUnrelatedTitlesReturnedForCommonWords() {
        val block = TvTile("block", "The Block", nine.pkg, android.content.Intent())
        val results = mergeAppTitles(listOf(block.copy(id = "flash", label = "The Flash"),
            block.copy(id = "extra", label = "The Block Podcast"), block), "The Block")
        assertEquals(listOf("block", "extra"), results.map { it.id })
    }

    @Test fun combinesLocalAndRemoteMatchesWithoutLosingNativeLinksOrRemakes() {
        val local = TvTile("local", "Vera", itv.pkg, android.content.Intent())
        val match = local.copy(id = "match", imdb = "tt1693592", kind = "series", art = "art")
        val cards = mergeAppTitles(listOf(local.copy(id = "other", label = "Veracruz"), local, match,
            match.copy(id = "remake", imdb = "tt1234567"), match.copy(id = "bbc", pkg = bbc.pkg)), "vera")
        assertEquals(listOf("local", "remake", "bbc", "other"), cards.map { it.id })
        assertSame(local.target, cards.first().target)
        assertEquals(match.imdb, cards.first().imdb)
        assertEquals("art", cards.first().art)
    }

    @Test fun onlyAcceptsNineLinksThatResolveToTheBroadcaster() {
        val url = "https://9now.app.link/?\$canonical_url=https%3A%2F%2Fwww.9now.com.au%2Fthe-block"
        val entries = offers(offer("nnw", url.replace("www.9now.com.au", "example.org")), offer("nnw", url))
        assertEquals("https://www.9now.com.au/the-block", AppCatalogue.parseOffers(entries, listOf(nine)).single().url)
    }

    @Test fun onlyEnabledLaunchablePackagesParticipate() {
        val packages = setOf(nine.pkg, "au.com.mi9.jumpin.app", "com.netflix.ninja", "unrelated.app")
        assertEquals(listOf(nine), appTargets(packages) { it != SearchService.NETFLIX })
        assertTrue(appTargets(emptySet()) { true }.isEmpty())
        assertTrue(appTargets(packages) { false }.isEmpty())
        assertEquals("AU", SearchService.STAN.country)
        assertEquals("GB", SearchService.ITV.country)
        assertEquals("US", SearchService.PBS.country)
        assertNull(SearchService.NETFLIX.country)
    }

    @Test fun searchTextIsDataAndOnlySelectedCodesAreRequested() {
        val query = "Vera \"special\" & more"
        val request = AppCatalogue.justWatchRequest(query, "GB", listOf(itv, bbc))
        val buffer = Buffer()
        requireNotNull(request.body).writeTo(buffer)
        val json = JsonParser.parseString(buffer.readUtf8()).asJsonObject
        val variables = json["variables"].asJsonObject
        assertFalse(json["query"].asString.contains("Vera"))
        assertEquals(query, variables["q"].asString)
        assertEquals("GB", variables["country"].asString)
        assertEquals(listOf("itv", "itp", "bbc"), variables["apps"].asJsonArray.map { it.asString })
    }

    private fun offers(vararg entries: String) = JsonParser.parseString("""
        {"data":{"popularTitles":{"edges":[null,{"node":{"objectType":"SHOW",
          "content":{"title":"Vera","externalIds":{"imdbId":"tt1693592"},
            "backdrops":[{"backdropUrl":"/backdrop/123/{profile}/vera.{format}"}]},
          "offers":[${entries.joinToString()}]}}]}}}
    """).asJsonObject

    private fun offer(code: String, url: String, type: String = "ADS") =
        """{"package":{"shortName":"$code"},"standardWebURL":"$url","monetizationType":"$type"}"""

    @Test fun sameTitleRemainsSeparateAcrossServicesButNotPlansOrResolutions() {
        val response = offers(offer("itv", "https://www.itv.com/watch/vera"),
            offer("itp", "https://www.itv.com/watch/vera", "FLATRATE"),
            offer("bbc", "https://www.bbc.co.uk/iplayer/episode/123", "FREE"),
            offer("nfx", "https://www.netflix.com/title/1", "FLATRATE"))
        val hits = AppCatalogue.parseOffers(response, listOf(bbc, itv))
        assertEquals(listOf(itv, bbc), hits.map { it.target })
        assertEquals("https://images.justwatch.com/backdrop/123/s640/vera.webp", hits.first().image)
        assertTrue(hits.all { it.imdb == "tt1693592" && it.title == "Vera" })
        assertEquals(listOf(itv), AppCatalogue.parseOffers(response, listOf(itv)).map { it.target })
    }

    @Test fun skipsUnexpectedOffersAndMalformedHosts() {
        val response = offers("null", "{}", offer("bbc", "https://bbc.co.uk.example.org/iplayer"),
            offer("itv", "intent://www.itv.com/watch"), offer("itv", "https://user@itv.com/watch"),
            offer("itv", "https://itv.com/watch", "RENT"), offer("itv", "https://notitv.com/watch"),
            offer("bbc", "https://www.itv.com/watch"))
        assertTrue(AppCatalogue.parseOffers(response, listOf(bbc, itv)).isEmpty())
    }

    @Test fun nineOnlyBuildsSeriesLinksFromValidSlugs() {
        val response = JsonParser.parseString("""
            {"results":[{"items":[
                {"name":"The Block","type":"tv-series","slug":"the-block",
                 "image":{"sizes":{"w480":"https://imageresizer.static9.net.au/test"}}},
                {"name":"Other","type":"tv-series","slug":"../test"},
                {"name":"Extra","type":"clip","slug":"foo"}
            ]}]}
        """).asJsonObject
        val hit = AppCatalogue.parseNine(response, nine).single()
        assertEquals("The Block", hit.title)
        assertEquals("https://www.9now.com.au/the-block", hit.url)
        assertEquals("https://imageresizer.static9.net.au/test", hit.image)
    }
}
