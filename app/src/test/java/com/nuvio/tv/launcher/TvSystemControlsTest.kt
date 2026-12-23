package com.nuvio.tv.launcher

import android.accessibilityservice.AccessibilityService
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class TvSystemControlsTest {
    private fun tile(id: String, name: String, pkg: String = "com.swm.live") =
        TvTile(id, name, pkg, io.mockk.mockk<android.content.Intent>())

    @Test fun recommendationDoesNotGuessAnEpisodeOrTrustAProviderId() {
        val base = tile("p:1:1", "Movie").copy(imdb = "tt0133093", kind = "movie")
        assertEquals(RecommendationTarget.Movie("tt0133093","Movie"), base.recommendationTarget())
        assertEquals(RecommendationTarget.Series("tt0133093"), base.copy(kind = "series").recommendationTarget())
        for (tile in listOf(base.copy(kind = null), base.copy(imdb = "12345"), base.copy(imdb = null))) {
            assertEquals(RecommendationTarget.Search("Movie"), tile.recommendationTarget())
        }
    }

    @Test fun nativeOffersRespectExistingAddonsAndOnlyUseValidImdbTargets() {
        val installed = com.nuvio.tv.domain.model.Addon(id = "org.stremio.watchhub", name = "WatchHub",
            version = "1", description = null, logo = null, baseUrl = WatchHub.URL, catalogs = emptyList(),
            types = emptyList(), resources = emptyList(), enabled = false)
        assertTrue(WatchHub.configured(listOf(installed)))
        assertFalse(WatchHub.configured(emptyList()))
        assertEquals("tt0903747:1:2",WatchHub.lookupId("series","imdb:tt0903747",1,2))
        assertNull(WatchHub.lookupId("series","tt0903747",1,null))
        assertTrue(WatchHub.accepts("movie", "tt0133093"))
        assertTrue(WatchHub.accepts("series", "tt0903747:1:1"))
        assertFalse(WatchHub.accepts("series", "tt0903747"))
        assertFalse(WatchHub.accepts("movie", "tt0133093?bad"))
    }

    @Test fun watchHubRebuildsExternalOnlyOffersWithoutIntentExtras() {
        val dto = com.nuvio.tv.data.remote.dto.StreamDto(name = "Netflix", title = "Subscription, Rent, Buy",
            externalUrl = "https://www.netflix.com/title/80057281", url = "https://untrusted.invalid",
            androidTvUrl = "intent://www.netflix.com/watch/80057281#Intent;launchFlags=1;scheme=https;package=com.netflix.ninja;S.source=30;end")
        val offer = requireNotNull(WatchHub.offer(dto))
        assertTrue(offer.isExternal())
        assertEquals("https://www.netflix.com/watch/80057281", offer.getStreamUrl())
        assertEquals("Watch on Netflix · Subscription · Rental · Purchase", providerLabel(offer))
        assertEquals(dto.externalUrl, WatchHub.offer(dto.copy(androidTvUrl = "https://netflix.com.invalid/x"))?.externalUrl)
        assertNull(WatchHub.offer(dto.copy(externalUrl = "intent://other")))
        assertNull(WatchHub.offer(dto.copy(externalUrl = "https://other@www.netflix.com/")))
    }

    @Test fun prefersIncludedAndFreeOffersBeforeMixedUnknownAndTransactional() {
        val source = com.nuvio.tv.data.remote.dto.StreamDto(name = "Netflix", externalUrl = "https://www.netflix.com/title/42")
        val prices = listOf("Rent", "Subscription, Buy", "Free", "Buy", "PPV", "Unknown", "Subscription", "Pay-per-view")
        val offers = prices.map { requireNotNull(WatchHub.offer(source.copy(title = it))) }.sortedBy(::offerRank)
        assertEquals(listOf("Free","Subscription","Subscription, Buy","Unknown","Rent","Buy","PPV","Pay-per-view"),offers.map { it.title })
    }

    @Test fun seriesLaunchDoesNotAutoplayAnUnverifiedEpisode() {
        val episode = "tt0903747:1:2"
        val dto = com.nuvio.tv.data.remote.dto.StreamDto(name = "Netflix", title = "Subscription",
            externalUrl = "https://www.netflix.com/title/42", androidTvUrl = "https://www.netflix.com/watch/42")
        val fallback = requireNotNull(WatchHub.offer(dto,episode))
        assertEquals("Choose S1 E2 in the app",fallback.description)
        assertEquals(dto.externalUrl,fallback.externalUrl)
        assertEquals(dto.externalUrl,WatchHub.offer(dto,episode,"https://www.amazon.com/other")?.externalUrl)
        val exact = "https://www.netflix.com/watch/1234"
        assertEquals(exact,WatchHub.offer(dto,episode,exact)?.externalUrl)
        assertEquals(dto.externalUrl,WatchHub.offer(dto,tvDevice = false)?.externalUrl)
        assertTrue(matchesEpisode(episode,"tt0903747","01","02"))
        assertTrue(matchesEpisode(episode,"imdb:$episode",null,null))
        assertFalse(matchesEpisode(episode,episode,"1","3"))
        assertFalse(matchesEpisode(episode,"tt0903747","1",null))
        assertFalse(matchesEpisode(episode,"tt0903748","1","2"))
    }

    @Test fun episodeCorrectionDropsStaleIdsAndProgress() {
        val row = com.nuvio.tv.domain.model.WatchProgress("tt0903747","series","Show",null,null,null,
            "tt0903747:1:2",1,2,"Title",800,900,1,traktEpisodeId = 11)
        assertSame(row,row.reviewEpisode(0,0))
        val changed = row.reviewEpisode(2,1)
        assertEquals("tt0903747:2:1",changed.videoId)
        assertEquals(0L,changed.position)
        assertNull(changed.traktEpisodeId)
        assertNull(changed.episodeTitle)
        val mapped = row.copy(tvdbEpisodeId = 23)
        assertSame(mapped,mapped.reviewEpisode(1,3))
    }

    @Test fun everyVisibleAppCanBeShownIncludingMoreThanTen() {
        val tiles = List(53) { tile("id$it","App $it") }
        assertEquals(tiles, visibleApps(tiles, selectedApps(null, emptyList())))
        val selection = tiles.fold(emptyList<String>()) { ids, tile -> updateSelection(ids, tiles, tile, true) }
        assertEquals(tiles, visibleApps(tiles, selection))
        assertEquals(tiles.drop(1), visibleApps(tiles, updateSelection(null, tiles, tiles.first(), false)))
    }

    @Test fun existingChoicesSurviveMigrationAndAnEmptySelectionStaysEmpty() {
        val tv = tile("tv","7plus").copy(aliases = setOf("old"))
        val apps = listOf(tv, tile("new","New"))
        val favourites = listOf("old","tv","removed")
        assertEquals(listOf(tv), visibleApps(apps, selectedApps(null, favourites)))
        assertTrue(visibleApps(apps, selectedApps("", favourites)).isEmpty())
        assertEquals(listOf("removed"), updateSelection(favourites, apps, tv, false))
        assertEquals(listOf("old"), updateSelection(listOf("old"), apps, tv, true))
    }

    @Test fun eachRecommendationLimitRespectsPublishedCountWithoutCappingApps() {
        val sample = tile("one","Episode")
        val list = List(123) { sample.copy(id = it.toString()) }
        val row = TvFeed("feed.1", "Picks", list)
        assertSame(row, row.forHome(0))
        assertEquals(list.take(10), row.forHome(10).tiles)
        assertEquals(list.take(75), row.forHome(75).tiles)
        assertEquals(list, row.copy(key = "apps").forHome(10).tiles)
        assertEquals(4, row.copy(tiles = list.take(4)).forHome(50).tiles.size)
        assertEquals(123, row.tiles.size)
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test fun scrollingReturnsToOffscreenRowsInEitherDirection() {
        assertEquals(-96f, DialogScroll.calculateScrollDistance(-96f, 96f, 480f), 0f)
        assertEquals(96f, DialogScroll.calculateScrollDistance(480f, 96f, 480f), 0f)
        assertEquals(0f, DialogScroll.calculateScrollDistance(0f, 96f, 480f), 0f)
    }

    @Test fun sizingUsesContinueWatchingAndKeepsCirclesRound() {
        val cw = DpSize(224.dp, 126.dp)
        assertEquals(cw, tileSize(cw, 100, false))
        assertEquals(DpSize(87.dp, 43.5.dp), tileSize(DpSize(100.dp, 50.dp), 87, false))
        assertEquals(DpSize(168.dp, 94.5.dp), tileSize(cw, 75, false))
        assertEquals(DpSize(126.dp, 126.dp), tileSize(cw, 100, true))
        assertEquals(DpSize(280.dp, 157.5.dp), tileSize(cw, 200, false))
    }

    @Test fun shortcutOrderAcceptsOldIdsAndPreservesNewApps() {
        val all = tile("all", "All apps", "")
        val tv = tile("tv", "7plus").copy(aliases = setOf("phone"))
        val other = tile("other", "Other")
        val sorted = orderedShortcuts(listOf(all,tv,other), listOf("gone","phone","all"))
        assertEquals(listOf(tv, all, other), sorted)
        assertEquals(listOf(all, other, tv), moveShortcut(sorted, "tv", 2))
        assertEquals(listOf(other, tv, all), moveShortcut(sorted, "other", -1))
    }

    @Test fun packExpandsShortActivityNamesAndMatchesAliases() {
        val key = fullComponent("ComponentInfo{com.swm.live/.Setup}")
        assertEquals("com.swm.live/com.swm.live.Setup", key)
        val app = tile("tv","7plus").copy(aliases = setOf("com.swm.live/.Setup"))
        val pack = PackIndex("pack", listOf("seven"), mapOf(key to "seven"))
        assertEquals("seven", pack.match(app))
        assertNull(pack.match(tile("all","All apps","")))
    }

    @Test fun prefersTvEntryAndRecognisesAnExistingPhoneFavourite() {
        val tv = tile("SetupTvActivity", "7plus")
        val phone = tile("SetupActivity", "7plus")
        val result = mergeLaunchTargets(listOf(tv), listOf(phone, tv))
        assertEquals(tv.id, result.single().id)
        assertTrue(result.single().matches(phone.id))
    }

    @Test fun preservesMusicDistinctPackagesAndOrdinaryOnlyApps() {
        val video = tile("watch", "YouTube", "media")
        val music = tile("listen", "YouTube Music", "media")
        val other = tile("other", "YouTube", "other.package")
        val result = mergeLaunchTargets(listOf(video), listOf(video, music, other))
        assertEquals(setOf(video.id, music.id, other.id), result.map { it.id }.toSet())
    }

    @Test fun opensOnlyOnePanelWhenTheGoogleTvDashboardIsAvailable() {
        val calls = mutableListOf<Int>()
        assertTrue(openTvDashboard { calls.add(it) })
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), calls)
    }

    @Test fun fallsBackToQuickSettingsAndReportsUnavailableActions() {
        val calls = mutableListOf<Int>()
        assertTrue(openTvDashboard { calls.add(it); it == AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS })
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
            AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS), calls)
        assertFalse(openTvDashboard { false })
    }
}
