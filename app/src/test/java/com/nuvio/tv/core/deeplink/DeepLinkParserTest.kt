package com.nuvio.tv.core.deeplink

import com.nuvio.tv.domain.deeplink.AppDeepLink
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.navigation.screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkParserTest {
    @Test
    fun sectionLinksTargetTheTvNavigationRoots() {
        val destinations = mapOf(
            "livetv" to Screen.LiveTv,
            "sports" to Screen.Sports,
            "calendar" to Screen.Calendar,
            "search" to Screen.Search,
            "movies" to Screen.Movies,
            "shows" to Screen.Shows,
            "apps" to Screen.Apps
        )
        destinations.forEach { (host, destination) ->
            val section = DeepLinkParser.parse("nuvio://$host") as AppDeepLink.Section
            assertEquals(destination, section.screen)
            assertEquals(section, DeepLinkParser.parse("NUVIO://${host.uppercase()}/"))
        }
    }

    @Test
    fun sectionLinksDoNotShadowTitlesOrAcceptArbitraryCommands() {
        assertEquals(AppDeepLink.Meta("movie", "tt123"), DeepLinkParser.parse("nuvio://movies/tt123"))
        assertEquals(AppDeepLink.Meta("series", "tt456"), DeepLinkParser.parse("nuvio://shows/tt456"))
        for (url in listOf("nuvio://livetv/channel/abc", "nuvio://apps/other", "nuvio://apps?package=other",
            "nuvio://user@search", "nuvio://sports:80", "nuvio://settings", "https://calendar", "stremio://apps")) {
            assertNull(url, DeepLinkParser.parse(url))
        }
    }

    @Test
    fun parsesMetaQueryDeepLink() {
        assertEquals(
            AppDeepLink.Meta(type = "series", id = "tt0944947"),
            DeepLinkParser.parse("nuvio://meta?type=series&id=tt0944947")
        )
    }

    @Test
    fun parsesPartyInviteDeepLink() {
        assertEquals(AppDeepLink.Party("ABC234"), DeepLinkParser.parse("nuvio://party/abc234"))
        assertEquals(AppDeepLink.Party("ABC234"), DeepLinkParser.parse("nuvio://party?code=ABC-234"))
        assertNull(DeepLinkParser.parse("nuvio://party/ABC10"))
    }

    @Test
    fun parsesAddonInstallDeepLink() {
        assertEquals(
            AppDeepLink.AddonInstall("https://free.nebulapro.xyz/sports/i/free/manifest.json"),
            DeepLinkParser.parse("nuvio://free.nebulapro.xyz/sports/i/free/manifest.json")
        )
    }

    @Test
    fun parsesStremioAddonInstallDeepLink() {
        assertEquals(
            AppDeepLink.AddonInstall("https://free.nebulapro.xyz/sports/i/free/manifest.json"),
            DeepLinkParser.parse("stremio://free.nebulapro.xyz/sports/i/free/manifest.json")
        )
    }

    @Test
    fun parsesDirectImdbDetailDeepLink() {
        assertEquals(
            AppDeepLink.Meta(type = "series", id = "tt0944947"),
            DeepLinkParser.parse("nuvio://series/tt0944947")
        )
    }

    @Test
    fun parsesProviderImdbDetailDeepLink() {
        assertEquals(
            AppDeepLink.Meta(type = "series", id = "tt0944947"),
            DeepLinkParser.parse("nuvio://imdb/series/tt0944947")
        )
    }

    @Test
    fun parsesProviderTmdbDetailDeepLink() {
        assertEquals(
            AppDeepLink.Meta(type = "series", id = "tmdb:1399"),
            DeepLinkParser.parse("nuvio://tmdb/tv/1399")
        )
    }

    @Test
    fun doesNotTreatAuthLinkAsAddonInstall() {
        assertNull(DeepLinkParser.parse("nuvio://auth/trakt?code=abc"))
    }

    @Test
    fun doesNotTreatNonHostStremioLinkAsAddonInstall() {
        assertNull(DeepLinkParser.parse("stremio://detail/series/tt0944947"))
    }
}
