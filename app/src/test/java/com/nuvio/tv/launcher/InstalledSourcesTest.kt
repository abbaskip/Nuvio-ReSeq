package com.nuvio.tv.launcher

import com.google.gson.JsonParser
import com.nuvio.tv.data.remote.dto.StreamDto
import org.junit.Assert.*
import org.junit.Test

class InstalledSourcesTest {
    private val tubi = AppTarget(SearchService.TUBI, "com.tubitv")
    private val apps = InstalledSources("AU", installedSourceApps(setOf(tubi.pkg)), listOf(tubi))
    private val bean = "tt0096657:1:2"
    private val hit = AppMatch(tubi, "The Return of Mr. Bean", "https://tubitv.com/tv-shows/443846",
        null, "tt0096657", "series", "Free with ads")
    private val movie = hit.copy(title = "Point Break", kind = "movie",
        imdb = "tt0102685", url = "https://tubitv.com/movies/100066409")

    @Test fun eachSupportedSourceUsesTheSamePackageForTrackingAndResume() {
        for (service in SearchService.entries) {
            for (pkg in service.packages) {
                val app = requireNotNull(sourceApp(pkg))
                assertEquals(service, app.service)
                assertEquals(pkg, app.pkg)
                assertEquals(app, installedSourceApps(setOf(pkg)).single())
            }
            assertEquals(service.packages.first(), installedSourceApps(service.packages.toSet()).single().pkg)
        }
        assertEquals("YouTube", sourceApp(VideoApp.YOUTUBE.pkg)?.label)
        assertNull(sourceApp("com.tubitv.fake"))
    }

    @Test fun onlyInstalledServicesAndHostChannelsAreOffered() {
        val installed = installedSourceApps(setOf("com.tubitv","com.tubitv.ott.tubi","com.cbs.ott","unrelated"))
        assertEquals(listOf("Paramount+", "Tubi"), installed.map { it.label })
        assertEquals("offers.3.com.cbs.ca", installed.first().key(3))
        val known = listOf("Netflix", "Tubi", "BritBox Amazon Channel", "Starz Apple TV Channel")
        assertTrue(installedSubscriptions(emptyList(), known).isEmpty())
        val prime = installedSourceApps(setOf("com.amazon.amazonvideo.livingroom"))
        assertEquals(listOf("BritBox Amazon Channel", "Prime Video"), installedSubscriptions(prime, known))
    }

    @Test fun sourceAndSearchSwitchesAreProfileScopedAndInvalidateCachedSelections() {
        val visible = installedSourceApps(setOf("com.tubitv", "com.netflix.ninja"))
        val sourceDisabled = selectSources("AU", visible, 1, OfferFilters()) { it != "offers.1.com.tubitv" }
        assertEquals(listOf("Netflix"), sourceDisabled.apps.map { it.label })
        val other = selectSources("AU", visible, 2, OfferFilters()) { it != "offers.1.com.tubitv" }
        assertTrue(tubi in other.catalogue)
        val searchDisabled = selectSources("AU", visible, 2, OfferFilters()) { it != "appSearch.2.TUBI" }
        assertEquals(visible, searchDisabled.apps)
        assertFalse(tubi in searchDisabled.catalogue)
        assertNotEquals(other, searchDisabled)
        val subscribed = selectSources("AU", visible, 2,
            OfferFilters(onlyMine = true, subscriptions = setOf("Netflix"))) { true }
        assertEquals(SearchService.NETFLIX, subscribed.catalogue.single().service)
    }

    @Test fun moviesMustMatchImdbTypeAndDomain() {
        val root = JsonParser.parseString("""
            {"data":{"popularTitles":{"edges":[{"node":{"objectType":"MOVIE",
              "content":{"title":"Point Break","externalIds":{"imdbId":"tt0102685"}},
              "offers":[{"package":{"shortName":"tbv"},"standardWebURL":"${movie.url}","monetizationType":"ADS"}]}}]}}}
        """).asJsonObject
        assertEquals(listOf(movie), AppCatalogue.movieSources(root, listOf(tubi), "tt0102685"))
        assertTrue(AppCatalogue.movieSources(root, listOf(tubi), "tt2058673").isEmpty())
        assertTrue(AppCatalogue.movieSources(root, emptyList(), "tt0102685").isEmpty())
        val invalid = listOf(movie.copy(kind = "series"), movie.copy(url = "https://tubitv.com.invalid/1"),
            movie.copy(imdb = null), movie.copy(imdb = "tt2058673"))
        assertTrue(mergeAppOffers(apps, emptyList(), invalid, "movie", "tt0102685").isEmpty())
    }

    @Test fun verifiesExactSeasonAndEpisodeBeforeReturningLink() {
        val root = JsonParser.parseString("""
            {"data":{"popularTitles":{"edges":[{"node":{"objectType":"SHOW",
            "content":{"externalIds":{"imdbId":"tt0096657"}},
            "seasons":[{"id":"tss24553","content":{"seasonNumber":1}}]}}]}}}
        """).asJsonObject
        assertEquals("tss24553", AppCatalogue.seasonId(root, "tt0096657", 1))
        assertNull(AppCatalogue.seasonId(root, "tt0096657", 2))
        assertNull(AppCatalogue.seasonId(root, "tt0000001", 1))
        val episode = JsonParser.parseString("""
            {"data":{"node":{"episodes":[{"content":{"title":"${hit.title}","seasonNumber":1,"episodeNumber":2},
            "offers":[{"package":{"shortName":"tbv"},"standardWebURL":"${hit.url}","monetizationType":"ADS"}]}]}}}
        """).asJsonObject
        assertEquals(listOf(hit), AppCatalogue.episodeSources(episode, listOf(tubi), "tt0096657", 1, 2))
        assertTrue(AppCatalogue.episodeSources(episode, listOf(tubi), "tt0096657", 1, 1).isEmpty())
        assertTrue(AppCatalogue.episodeSources(episode, listOf(tubi), "tt0096657", 2, 2).isEmpty())
    }

    @Test fun fillsMissingSourcesWithoutDuplicatesOrAutoplay() {
        val source = mergeAppOffers(apps, emptyList(), listOf(movie), "movie", "tt0102685").single()
        assertEquals("com.tubitv", source.sourceAppPackage)
        assertEquals(WatchHub.GROUP, source.addonName)
        assertTrue(source.isExternal())
        assertNull(source.url)
        assertTrue(OfferFilters(hidePaid = true).accepts(source))
        assertFalse(OfferFilters(onlyMine = true, subscriptions = setOf("Tubi")).accepts(source))
        val watch = requireNotNull(WatchHub.offer(StreamDto(name = "Tubi TV", title = "ADS",
            externalUrl = "https://tubitv.com/movies/100004590")))
        val result = mergeAppOffers(apps, listOf(watch), listOf(movie), "movie", "tt0102685")
        assertEquals(watch.externalUrl, result.single().externalUrl)
        assertEquals("com.tubitv", result.single().sourceAppPackage)
        val disabled = apps.copy(apps = emptyList(), catalogue = emptyList())
        assertTrue(mergeAppOffers(disabled, listOf(watch), listOf(movie), "movie", "tt0102685").isEmpty())
    }

    @Test fun verifiedEpisodeReplacesFirstEpisodeFallback() {
        val fallback = requireNotNull(WatchHub.offer(StreamDto(name = "Tubi TV", title = "ADS",
            externalUrl = "https://tubitv.com/tv-shows/443847"), bean))
        val result = mergeAppOffers(apps, listOf(fallback), listOf(hit), "series", bean).single()
        assertEquals(hit.url, result.externalUrl)
        assertTrue(result.description.orEmpty().contains("S1 E2"))
    }
}
