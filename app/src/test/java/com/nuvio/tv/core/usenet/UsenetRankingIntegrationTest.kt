package com.nuvio.tv.core.usenet

import com.nuvio.tv.core.streams.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class UsenetRankingIntegrationTest {
    private val gb = 1L shl 30
    private val ranking = StreamRankingSettings(StreamRankingPreset.BALANCED)

    private fun film(tags: String, gib: Int = 4) =
        UsenetRelease("Film.2026.2160p.WEB-DL.$tags", tags, size = gib * gb)

    @Test fun `dynamic range leads audio and codec within resolution or preset tier`() {
        val releases = listOf(film("Dolby.Vision.H264", 2), film("HDR10+.Atmos.x265-FLUX", 3),
            film("HDR10.TrueHD.Atmos.HEVC", 5), film("HDR.DTS-X.HEVC", 6), film("SDR.Atmos.HEVC", 7))
        for (preset in listOf(StreamRankingPreset.ORIGINAL, StreamRankingPreset.BALANCED,
            StreamRankingPreset.BEST_QUALITY, StreamRankingPreset.SMALLER_FILES)) {
            val config = UsenetSourceConfiguration(ranking = StreamRankingSettings(preset))
            assertEquals(preset.name, releases, NewznabProtocol.arrange(releases.reversed(), config))
        }
    }

    @Test fun `audio aliases and attached channels rank by the best track without stacking`() {
        val releases = listOf("E-AC-3.Atmos5.1", "DTS:X7.1", "DTS-HD.MA.7.1", "DTSHD5.1", "DTS5.1",
            "DD+5.1", "AC3.5.1", "AAC2.0", "Unknown").mapIndexed { i, tag -> film(tag, i + 1) }
        assertEquals(releases, NewznabProtocol.arrange(releases.reversed(), UsenetSourceConfiguration()))
        fun score(tags: String) = film(tags).formatRanking.score
        assertEquals(score("DTS:X"), score("DTS-X.DTS-HD.MA.DTS.DDP5.1"))
        assertEquals(score("DTSHDMA7.1"), score("TrueHD7.1"))
        assertEquals(score("DoVi.DolbyAtmos"), score("DV.HDR10+.HDR.TrueHD.7.1.Atmos.AAC2.0"))
        assertEquals(0, score("Atmosphere.HDRip.DVDRip.DTSomething"))
        assertEquals("DTS:X 7.1", film("DDP5.1.DTS:X7.1").labels.audio)
        assertEquals("DD+ 5.1 Atmos", film("DD+.Atmos5.1").labels.audio)
    }

    @Test fun `UHD and 4K compete with 2160p while resolution remains first`() {
        val uhd = UsenetRelease("Movie_UHD_DV_H265", "uhd")
        val fourK = UsenetRelease("Movie_4K_HDR10", "4k")
        val hd = UsenetRelease("Movie.1080p.DV.Atmos.HEVC", "hd")
        val releases = listOf(uhd, fourK, film("SDR"), hd)
        assertEquals(releases, NewznabProtocol.arrange(releases.reversed(), UsenetSourceConfiguration()))
    }

    @Test fun `a scarce upscale or heavily compressed copy stays below a clean release despite its tags`() {
        val clean = film("H264")
        val copies = listOf(film("DV.HDR10Plus.Atmos.x265-YTS"), film("Upscaled.DV.Atmos.HEVC-FLUX"))
        val ranked = NewznabProtocol.arrange(copies + clean, UsenetSourceConfiguration(ranking = ranking))
        assertEquals(clean, ranked.first())
        assertEquals(3, ranked.size)
    }

    @Test fun `codec beats size before the limit while explicit sorting and playback outcomes take precedence`() {
        val big = film("HDR10.DTS.H.264", 10)
        val small = film("HDR10.DTS.H.265", 3)
        val pair = listOf(big, small)
        val config = UsenetSourceConfiguration(maxResults = 1)
        assertEquals(small, NewznabProtocol.arrange(pair, config).single())
        assertEquals(big, NewznabProtocol.arrange(pair, config.copy(sort = UsenetSort.LARGEST)).single())
        assertEquals(big, NewznabProtocol.arrange(pair, config.withRules(UsenetCriterion.ENCODE,
            UsenetFilterRules(preferred = listOf("AVC")))).single())
        assertEquals(big, NewznabProtocol.arrange(pair, config) { if (it == small) 2 else 1 }.single())
        assertEquals(big, NewznabProtocol.arrange(pair, config.copy(ranking = StreamRankingSettings(
            StreamRankingPreset.CUSTOM, StreamRankingProfile(sort = listOf(StreamRankingSort(StreamRankingKey.SIZE)))))).single())
        for (tag in listOf("HEVC", "x265", "H265")) {
            val efficient = film("HDR10.DTS.$tag", 3)
            assertEquals(efficient, NewznabProtocol.arrange(listOf(big, efficient),
                config.copy(ranking = StreamRankingSettings(StreamRankingPreset.BEST_QUALITY))).single())
        }
    }

    @Test fun `duplicate detection keeps HDR10 plus and Dolby Digital Plus distinct`() {
        val releases = listOf(film("HDR10.DD"), film("HDR10+.DD"), film("HDR10.DD+"))
        val config = UsenetSourceConfiguration(hideDuplicates = true)
        val kept = NewznabProtocol.withoutDuplicates(releases + film("hdr10plus DD"), config)
        assertEquals(releases, kept)
        assertEquals(releases[1], NewznabProtocol.arrange(kept, config).first())
        for (alias in listOf("HDR10P", "HDR10Plus", "HDR10+", "HDR10 Plus")) {
            val release = film(alias)
            assertEquals("HDR10+", UsenetReleaseLabels.visual(release.rankingFacts.visual))
            assertTrue("HDR10+" in UsenetCriterion.VISUAL.tags(release))
            assertFalse("HDR10" in UsenetCriterion.VISUAL.tags(release))
        }
    }

    @Test fun `existing saved configuration retains its original order`() {
        val old = Json.decodeFromString<UsenetSourceConfiguration>("""{"sort":"SMALLEST","maxResults":10}""")
        assertEquals(StreamRankingPreset.ORIGINAL, old.ranking.preset)
        val big = UsenetRelease("Film.2160p.BluRay.REMUX-G", "https://a/big", size = 60 * gb)
        val small = UsenetRelease("Film.1080p.WEB-DL-G", "https://a/small", size = 2 * gb)
        assertEquals(listOf(small, big), NewznabProtocol.arrange(listOf(big, small), old))
    }

    @Test fun `profile ranks before the result limit and hard search filters still apply`() {
        val big = UsenetRelease("Film.2160p.BluRay.REMUX-FraMeSToR", "https://a/big", size = 60 * gb)
        val web = UsenetRelease("Film.2160p.WEB-DL-FLUX", "https://a/web", size = 12 * gb)
        val cam = UsenetRelease("Film.1080p.HDCAM-G", "https://a/cam", size = gb)
        val passworded = web.copy(nzbUrl = "https://a/password", passworded = true)
        val config = UsenetSourceConfiguration(ranking = ranking, maxResults = 1, maxSizeGb = 20)
        assertEquals(listOf(web), NewznabProtocol.arrange(listOf(big, cam, passworded, web), config))
        assertEquals(listOf(big), NewznabProtocol.arrange(listOf(web, big), config.copy(maxSizeGb = 0)) { if (it == big) 0 else 1 })
    }

    @Test fun `custom regex filters and track preferences both apply before the display limit`() {
        val profile = StreamRankingProfile(rules = listOf(StreamRankingRule("Skip samples", action = StreamRankingAction.EXCLUDE,
            conditions = listOf(StreamRankingCondition(StreamRankingField.TITLE, StreamRankingOperator.MATCHES, "sample")))))
        val config = UsenetSourceConfiguration(ranking = StreamRankingSettings(StreamRankingPreset.CUSTOM, custom = profile),
            audioLanguageFilters = UsenetFilterRules(preferred = listOf("nl", "en")),
            subtitleLanguageFilters = UsenetFilterRules(included = listOf("en")), maxResults = 1)
        val english = UsenetRelease("Movie.2160p", "en", audioLanguages = setOf("en"))
        val dutch = UsenetRelease("Movie.720p", "nl", audioLanguages = setOf("nl"), subtitleLanguages = setOf("en"))
        val sample = dutch.copy(title = "Movie.2160p.Sample", nzbUrl = "sample")
        assertEquals(listOf(dutch), NewznabProtocol.arrange(listOf(english, sample, dutch), config))
        assertEquals(listOf(english), NewznabProtocol.arrange(listOf(english, sample, dutch), config) {
            if (it == dutch) 2 else 1
        })
    }

    @Test fun `episode size preferences use the complete pack episode count when available`() {
        val pack = UsenetRelease("Show.S01-S02.2160p.BluRay.REMUX-FraMeSToR", "https://a/pack", size = 80 * gb)
        val episode = UsenetRelease("Show.S01E01.1080p.WEB-DL-NTb", "https://a/episode", size = gb)
        val config = UsenetSourceConfiguration(ranking = ranking)
        // 4 GB per episode is preferred; the whole 80 GB is not used as an episode size.
        assertEquals(pack, NewznabProtocol.arrange(listOf(episode, pack), config, seasonEpisodes = mapOf(1 to 10, 2 to 10), series = true).first())
        // Known 8 GB per episode exceeds the soft 5 GB preference, so a smaller alternative leads.
        assertEquals(episode, NewznabProtocol.arrange(listOf(episode, pack), config, seasonEpisodes = mapOf(1 to 5, 2 to 5), series = true).first())
        // Missing counts are unknown, rather than an invented 80 GB episode that loses its quality tier.
        assertEquals(pack, NewznabProtocol.arrange(listOf(episode, pack), config, series = true).first())
    }

    @Test fun `duplicate selection evaluates series rules with the right context`() {
        val high = UsenetIndexer(id = "high", name = "High", apiUrl = "https://high.test/api")
        val low = UsenetIndexer(id = "low", name = "Low", apiUrl = "https://low.test/api", priority = 2)
        val profile = StreamRankingProfile(rules = listOf(StreamRankingRule("Only episodes", action = StreamRankingAction.REQUIRE,
            conditions = listOf(StreamRankingCondition(StreamRankingField.MEDIA_TYPE, StreamRankingOperator.IS, "series")))))
        val config = UsenetSourceConfiguration(indexers = listOf(high, low), ranking = StreamRankingSettings(StreamRankingPreset.CUSTOM, profile))
        val release = UsenetRelease("Show.S01E02.1080p.WEB-DL-NTb", "https://a/high", indexerId = "high")
        val repeat = release.copy(nzbUrl = "https://a/low", indexerId = "low")
        assertEquals(listOf(release), NewznabProtocol.withoutDuplicates(listOf(repeat, release), config, series = true))
        assertEquals(listOf(release), NewznabProtocol.arrange(listOf(release), config, series = true))
        assertTrue(NewznabProtocol.arrange(listOf(release), config, series = false).isEmpty())
    }
}
