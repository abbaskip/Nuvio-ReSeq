package com.nuvio.tv.core.debrid

import com.nuvio.tv.data.mapper.toDomain
import com.nuvio.tv.data.remote.dto.StreamDto
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.StreamDebridCacheStatus
import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DebridStreamFormatterTest {
    private val formatter = DebridStreamFormatter(DebridStreamTemplateEngine())
    private val preset = DebridSettings(
        streamNameTemplate = DebridStreamFormatterDefaults.ADDON_NAME_TEMPLATE,
        streamDescriptionTemplate = DebridStreamFormatterDefaults.ADDON_DESCRIPTION_TEMPLATE
    )

    private fun local(dto: StreamDto, state: StreamDebridCacheState = StreamDebridCacheState.CACHED) =
        dto.toDomain("AIOStreams", null).copy(
            infoHash = "abc123",
            debridCacheStatus = StreamDebridCacheStatus(DebridProviders.TORBOX_ID, "TorBox", state)
        )

    @Test
    fun presetKeepsAddonDetailsAcrossRepeatFormatting() {
        val name = "⚠️P2P\n4K | Web-dl\n5.1 | DD+"
        val description = "🎬 Wicker (2026)\n⏱️ 105 min\n📡 16.29 Mbps\n🇬🇧 / 🇫🇷\nTorrentio | 🏷️ SUPPLY"
        val source = local(StreamDto(name = name, description = description))
        val minimal = formatter.format(source, preset.copy(streamNameTemplate = "TB", streamDescriptionTemplate = "Ready"))
        val result = formatter.format(minimal, preset)
        assertEquals("[TB] ⚡ Instant\n4K | WEB-DL\n5.1 | DD+", result.name)
        assertEquals(description, result.description)
        assertEquals(result, formatter.format(result, preset))
        assertEquals(name, formatter.format(result, preset.copy(streamNameTemplate = "{stream.originalName}")).name)
    }

    @Test
    fun instantRequiresCacheConfirmationAndMissingFieldsLeaveNoSeparators() {
        for (state in listOf(StreamDebridCacheState.UNKNOWN, StreamDebridCacheState.CHECKING, StreamDebridCacheState.NOT_CACHED)) {
            val result = formatter.format(local(StreamDto(name = "1080p", title = "Original {service.name}"), state), preset)
            assertEquals("[TB]\n1080p", result.name)
            assertEquals("Original {service.name}", result.description)
        }
        val result = formatter.format(local(StreamDto(name = "DD+ / DD")), preset)
        assertEquals("[TB] ⚡ Instant\nDD+ / DD", result.name)
    }

    @Test
    fun sharedPresetDoesNotMarkUsenetOrMediaServersInstant() {
        for (type in listOf("server", "usenet")) {
            val values = mapOf("service.shortName" to "Source", "service.cached" to true, "stream.type" to type)
            assertEquals("[Source]", formatter.render(preset, values).first)
        }
    }

    @Test
    fun optionalStreamDataSuppliesDisplayFieldsWithoutOverridingLocalServiceOrCache() {
        val dto = Moshi.Builder().build().adapter(StreamDto::class.java).fromJson("""
            {"streamData":{"addon":"Torrentio","indexer":"Index","filename":"Example.mkv","folderName":"Pack",
              "service":{"id":"premiumize","cached":true},
              "parsedFile":{"title":"Example","year":2026,"resolution":"2160p","quality":"WEB-DL",
                "audioTags":["DD+"],"audioChannels":["5.1"],"languages":["English","French"],"releaseGroup":"SUPPLY"}}}
        """.trimIndent())!!
        val result = formatter.format(local(dto, StreamDebridCacheState.UNKNOWN), preset.copy(
            streamDescriptionTemplate = "{stream.title} {stream.year} {stream.filename} {stream.folderName}\n" +
                "{addon.name} {addon.installedName} {stream.indexer} {stream.releaseGroup} {stream.languageEmojis::join(' / ')}"
        ))
        assertEquals("[TB]\n4K | WEB-DL\n5.1 | DD+", result.name)
        assertEquals("Example 2026 Example.mkv Pack\nTorrentio AIOStreams Index SUPPLY 🇬🇧 / 🇫🇷", result.description)
    }

    @Test
    fun filenameFillsMissingDetailsEvenWithMalformedStreamDataAndCrlfTemplates() {
        val dto = Moshi.Builder().build().adapter(StreamDto::class.java).fromJson("""
            {"behaviorHints":{"filename":"Wicker.2026.2160p.WEB-DL.H265-SUPPLY.mkv"},
             "streamData":{"parsedFile":"unexpected","filename":false,"size":"bad"}}
        """.trimIndent())!!
        val result = formatter.format(local(dto), preset.copy(
            streamNameTemplate = " {stream.title} \r\n{stream.indexer}\r\n{stream.year}\r\n{stream.releaseGroup}"
        ))
        assertEquals("Wicker\n2026\nSUPPLY", result.name)
    }

    @Test
    fun `formats cached local debrid torrents with tv default formatter`() {
        val stream = Stream(
            name = "Original torrent",
            title = "movie",
            description = null,
            url = null,
            ytId = null,
            infoHash = "abc123",
            fileIdx = null,
            externalUrl = null,
            behaviorHints = StreamBehaviorHints(
                notWebReady = null,
                bingeGroup = null,
                countryWhitelist = null,
                proxyHeaders = null,
                filename = "Movie.2026.1080p.mkv"
            ),
            addonName = "Addon",
            addonLogo = null,
            debridCacheStatus = StreamDebridCacheStatus(
                providerId = DebridProviders.TORBOX_ID,
                providerName = "Torbox",
                state = StreamDebridCacheState.CACHED,
                cachedName = "Movie.2026.1080p.mkv",
                cachedSize = 1_500_000_000L
            )
        )

        val formatted = formatter.format(stream, DebridSettings())

        assertEquals("FHD TB Instant", formatted.name)
        assertTrue(formatted.description.orEmpty().contains("Ready (TB)"))
        assertTrue(formatted.description.orEmpty().contains("Movie.2026.1080p.mkv"))
    }
}
