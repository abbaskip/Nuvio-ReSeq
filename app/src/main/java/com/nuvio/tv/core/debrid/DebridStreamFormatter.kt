package com.nuvio.tv.core.debrid

import com.nuvio.tv.core.streams.CompiledStreamBadgeFilter
import com.nuvio.tv.core.streams.ReleaseNameValues
import com.nuvio.tv.core.streams.StreamBadgeMatcher
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.DebridStreamEncode
import com.nuvio.tv.domain.model.DebridStreamQuality
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.OriginalStreamText
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.domain.model.StreamClientResolve
import com.nuvio.tv.domain.model.StreamClientResolveParsed
import com.nuvio.tv.domain.model.StreamDebridCacheState
import javax.inject.Inject
import javax.inject.Singleton

private val horizontalSpace = Regex("[ \\t]+")

@Singleton
class DebridStreamFormatter @Inject constructor(
    private val engine: DebridStreamTemplateEngine
) {
    fun format(
        stream: Stream,
        settings: DebridSettings,
        compiledBadgeFilters: List<CompiledStreamBadgeFilter> = emptyList(),
        facts: DirectDebridStreamFilter.StreamFacts? = null
    ): Stream {
        if (!stream.isManagedDebridForFormatting()) return stream
        val source = stream.withOriginalText()
        val matchedBadges = StreamBadgeMatcher.matchedBadges(source, compiledBadgeFilters)
        val values = buildValues(source, matchedBadges, facts ?: DirectDebridStreamFilter.facts(source, settings))
        val (formattedName, formattedDescription) = render(settings, values)

        return stream.copy(
            originalText = source.originalText ?: OriginalStreamText(source.name, source.description),
            name = formattedName.ifBlank { source.name ?: DebridProviders.instantName(source.clientResolve?.service) },
            description = formattedDescription.ifBlank { source.description ?: source.title },
            badges = matchedBadges
        )
    }

    /**
     * The name and description that [settings]' templates draw from [values], keyed like the fields
     * of [buildValues]; either is blank when its template renders nothing. Sources with their own
     * fields, such as built-in Usenet results, show them with the same templates.
     */
    fun render(settings: DebridSettings, values: Map<String, Any?>): Pair<String, String> {
        fun lines(template: String) = engine.render(template, values)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n")
        val name = lines(settings.streamNameTemplate).replace(horizontalSpace, " ")
        return name to lines(settings.streamDescriptionTemplate)
    }

    private fun buildValues(
        stream: Stream,
        matchedBadges: List<StreamBadge>,
        facts: DirectDebridStreamFilter.StreamFacts
    ): Map<String, Any?> {
        val resolve = stream.clientResolve
        val raw = resolve?.stream?.raw
        val metadata = stream.addonMetadata
        val parsed = raw?.parsed ?: metadata?.parsed
        val filename = raw?.filename ?: resolve?.filename ?: stream.behaviorHints?.filename
            ?: metadata?.filename ?: stream.debridCacheStatus?.cachedName
        val inferred = filename?.takeIf { it.isNotBlank() && raw?.parsed == null }
            ?.let { ReleaseNameValues.of(it, ::streamLanguageEmoji) }.orEmpty()
        val season = resolve?.season ?: parsed?.seasons?.singleOrNull()
        val episode = resolve?.episode ?: parsed?.episodes?.singleOrNull()
        val seasons = parsed?.seasons.orEmpty()
        val episodes = parsed?.episodes.orEmpty()
        val visualTags = buildList {
            addAll(parsed?.hdr.orEmpty())
            parsed?.bitDepth?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.ifEmpty { facts.visualTags.labelsExcludingUnknown { it.label } }
        val audioTags = parsed?.audio.orEmpty().ifEmpty { facts.audioTags.labelsExcludingUnknown { it.label } }
        val audioChannels = parsed?.channels.orEmpty().ifEmpty { facts.audioChannels.labelsExcludingUnknown { it.label } }
        val languages = parsed?.languages.orEmpty().ifEmpty { facts.languages.map { it.code }.filterNot { it == "unknown" } }
        val edition = parsed?.edition ?: buildEdition(parsed)
        val matchedBadgeNames = matchedBadges.map { it.name }

        val values = linkedMapOf<String, Any?>(
            "stream.originalName" to stream.name,
            "stream.originalDescription" to (stream.description?.takeIf { it.isNotBlank() } ?: stream.title),
            "stream.originalTitle" to stream.title,
            "stream.title" to (parsed?.parsedTitle ?: resolve?.title ?: inferred["stream.title"] ?: stream.title),
            "stream.year" to parsed?.year,
            "stream.season" to season,
            "stream.episode" to episode,
            "stream.seasons" to seasons,
            "stream.episodes" to episodes,
            "stream.seasonEpisode" to buildSeasonEpisodeList(season, episode, seasons, episodes),
            "stream.formattedEpisodes" to formatEpisodes(episodes),
            "stream.formattedSeasons" to formatSeasons(seasons),
            "stream.resolution" to (parsed?.resolution ?: facts.resolution.labelUnlessUnknown()),
            "stream.library" to false,
            "stream.quality" to (parsed?.quality ?: facts.quality.labelUnlessUnknown()),
            "stream.visualTags" to visualTags,
            "stream.audioTags" to audioTags,
            "stream.audioChannels" to audioChannels,
            "stream.languages" to languages,
            "stream.languageEmojis" to languages.map(::streamLanguageEmoji),
            "stream.size" to StreamTextSizeParser.effectiveSizeBytes(stream)?.let(::DebridTemplateBytes),
            "stream.folderName" to metadata?.folderName,
            "stream.folderSize" to (raw?.folderSize ?: metadata?.folderSize)?.let(::DebridTemplateBytes),
            "stream.bitrate" to metadata?.bitrate,
            "stream.encode" to (parsed?.codec?.uppercase() ?: facts.encode.labelUnlessUnknown()),
            "stream.indexer" to (raw?.indexer ?: raw?.tracker ?: metadata?.indexer),
            "stream.network" to (parsed?.network ?: raw?.network),
            "stream.releaseGroup" to parsed?.group,
            "stream.duration" to parsed?.duration,
            "stream.edition" to edition,
            "stream.filename" to filename,
            "stream.regexMatched" to matchedBadgeNames,
            "stream.rseMatched" to matchedBadgeNames,
            "stream.type" to streamType(stream, resolve),
            "service.cached" to serviceCached(stream, resolve),
            "service.shortName" to serviceShortName(stream, resolve),
            "service.name" to serviceName(stream, resolve),
            "addon.name" to (metadata?.addon ?: stream.addonName),
            "addon.installedName" to stream.addonName
        )
        for ((field, fallback) in inferred) {
            val value = values[field]
            if (value == null || (value is List<*> && value.isEmpty())) values[field] = fallback
        }
        return values
    }

    private fun streamType(stream: Stream, resolve: StreamClientResolve?): String {
        return when {
            stream.debridCacheStatus != null -> "Debrid"
            resolve?.type.equals("debrid", ignoreCase = true) -> "Debrid"
            resolve?.type.equals("torrent", ignoreCase = true) -> "p2p"
            else -> resolve?.type.orEmpty()
        }
    }

    private fun serviceCached(stream: Stream, resolve: StreamClientResolve?): Boolean? {
        return when (stream.debridCacheStatus?.state) {
            StreamDebridCacheState.CACHED -> true
            StreamDebridCacheState.NOT_CACHED -> false
            StreamDebridCacheState.CHECKING,
            StreamDebridCacheState.UNKNOWN,
            null -> resolve?.isCached
        }
    }

    private fun serviceShortName(stream: Stream, resolve: StreamClientResolve?): String {
        val extension = resolve?.serviceExtension?.takeIf { it.isNotBlank() }
        if (extension != null) return extension
        return DebridProviders.shortName(serviceId(stream, resolve))
    }

    private fun serviceName(stream: Stream, resolve: StreamClientResolve?): String {
        return DebridProviders.displayName(serviceId(stream, resolve))
    }

    private fun serviceId(stream: Stream, resolve: StreamClientResolve?): String? =
        stream.debridCacheStatus?.providerId ?: resolve?.service

    private fun Stream.isManagedDebridForFormatting(): Boolean =
        isDirectDebrid() || debridCacheStatus != null

    private fun buildEdition(parsed: StreamClientResolveParsed?): String? {
        if (parsed == null) return null
        return buildList {
            if (parsed.extended == true) add("extended")
            if (parsed.theatrical == true) add("theatrical")
            if (parsed.remastered == true) add("remastered")
            if (parsed.unrated == true) add("unrated")
        }.joinToString(" ").takeIf { it.isNotBlank() }
    }

    private fun buildSeasonEpisodeList(
        season: Int?,
        episode: Int?,
        seasons: List<Int>,
        episodes: List<Int>
    ): List<String> {
        if (season != null && episode != null) return listOf("S${season.twoDigits()}E${episode.twoDigits()}")
        if (seasons.isEmpty() || episodes.isEmpty()) return emptyList()
        return seasons.flatMap { s -> episodes.map { e -> "S${s.twoDigits()}E${e.twoDigits()}" } }
    }

    private fun formatEpisodes(episodes: List<Int>): String {
        return episodes.joinToString(" • ") { "E${it.twoDigits()}" }
    }

    private fun formatSeasons(seasons: List<Int>): String {
        return seasons.joinToString(" • ") { "S${it.twoDigits()}" }
    }

    private fun Int.twoDigits(): String = toString().padStart(2, '0')

    private fun DebridStreamResolution.labelUnlessUnknown(): String? =
        label.takeUnless { this == DebridStreamResolution.UNKNOWN }

    private fun DebridStreamQuality.labelUnlessUnknown(): String? =
        label.takeUnless { this == DebridStreamQuality.UNKNOWN }

    private fun DebridStreamEncode.labelUnlessUnknown(): String? =
        label.takeUnless { this == DebridStreamEncode.UNKNOWN }

    private fun <T> List<T>.labelsExcludingUnknown(label: (T) -> String): List<String> =
        map(label).filterNot { it.equals("Unknown", ignoreCase = true) }
}

/** A cache refresh can present the same row again. Always match against the add-on's text. */
internal fun Stream.withOriginalText(): Stream {
    val original = originalText ?: return this
    if (name == original.name && description == original.description) return this
    return copy(name = original.name, description = original.description)
}

internal fun streamLanguageEmoji(language: String): String {
    return when (language.lowercase()) {
        "en", "eng", "english" -> "🇬🇧"
        "hi", "hin", "hindi" -> "🇮🇳"
        "ml", "mal", "malayalam" -> "🇮🇳"
        "ta", "tam", "tamil" -> "🇮🇳"
        "te", "tel", "telugu" -> "🇮🇳"
        "ja", "jpn", "japanese" -> "🇯🇵"
        "ko", "kor", "korean" -> "🇰🇷"
        "fr", "fre", "fra", "french" -> "🇫🇷"
        "es", "spa", "spn", "esp", "spanish" -> "🇪🇸"
        "de", "ger", "deu", "german" -> "🇩🇪"
        "it", "ita", "italian" -> "🇮🇹"
        "he", "heb", "hbo", "iw", "hebrew" -> "🇮🇱"
        "multi" -> "Multi"
        else -> language
    }
}
