package com.nuvio.tv.data.privatehome

import com.nuvio.tv.core.usenet.NewznabProtocol
import com.nuvio.tv.data.remote.dto.MetaDto
import com.nuvio.tv.data.remote.dto.MetaPreviewDto
import com.nuvio.tv.data.remote.dto.VideoDto
import java.time.LocalDate
import java.util.Locale

private val datePattern = Regex("""(?<!\d)((?:19|20)?\d\d)[ ._/-]?(\d\d)[ ._/-]?(\d\d)(?!\d)""")
private val episodePattern = Regex("""(?i)\bS(\d{1,3})[ ._-]*E(\d{1,4})\b""")
private val partPattern = Regex("""(?i)\b(?:part|pt|scene)[ ._-]*(\d{1,3})\b""")
private val technical = Regex("""(?i)\b(?:\d{3,4}p|[48]k|web[ .-]?(?:dl|rip)|blu[ .-]?ray|x26[45]|h[ .]?26[45]|hevc|avc|aac|mp4|mkv|mov|wmv|avi|xxx|uhd|fhd|hd|vr)\b.*""")
private val unsafe = Regex("""[\\/@?&=#%]|://|(?i:\b(?:token|password|apikey|bearer)\b)|[a-zA-Z0-9]{24,}""")
private val punctuation = Regex("""[^\p{L}\p{N}]+""")

private fun dateIn(text: String): LocalDate? = datePattern.findAll(text).firstNotNullOfOrNull {
    val (year, month, day) = it.destructured
    val y = year.toInt()
    runCatching { LocalDate.of(if (year.length == 4) y else if (y >= 80) 1900 + y else 2000 + y,
        month.toInt(), day.toInt()) }.getOrNull()
}

private fun safe(value: String?): String = value?.trim()?.replace(datePattern) { it.value.replace('/', '-') }?.takeIf {
    it.length <= 240 && !unsafe.containsMatchIn(it) && it.none(Char::isISOControl)
}.orEmpty()

private fun words(value: String) = NewznabProtocol.releaseSpelling(value)
    .replace(punctuation, " ").trim()

private fun names(value: Any?): List<String> = when (value) {
    is String -> listOf(safe(value))
    is Map<*, *> -> listOf(safe(value["name"] as? String))
    is List<*> -> value.take(6).flatMap { if (it is List<*>) emptyList() else names(it) }
    else -> emptyList()
}.filter(String::isNotBlank)

private fun clean(value: String): String = words(value.replace('_', ' ').replace(datePattern, " ")
    .replace(technical, " ").replace(Regex("""(?i)\.(com|net|tv)\b"""), " "))

private fun String.compact() = lowercase(Locale.ROOT).replace(" ", "")

/** Only the selected item's public labels and optional basename. Never use IDs, URLs or descriptions. */
internal class PrivateScene(item: MetaPreviewDto, meta: MetaDto?, video: VideoDto?, filename: String? = null) {
    private val season = video?.season
    private val number = video?.episode ?: video?.number
    private val series = season != null && number != null
    private val parent = safe(meta?.name).ifBlank { safe(item.name) }
    private val videoName = safe(video?.title).ifBlank { safe(video?.name) }
    private val label = when {
        series -> parent
        partPattern.matches(videoName) -> "$parent $videoName"
        else -> videoName
            .takeUnless { it.isBlank() || it.matches(Regex("""(?i)(?:video|episode|scene|part|play|full video)\s*\d*""")) }
            ?: parent
    }
    private val file = safe(filename)
    private val date = listOf(label, file, video?.released, meta?.date, item.date, parent, meta?.released,
        item.released, meta?.releaseInfo, item.releaseInfo).filterIsInstance<String>().firstNotNullOfOrNull(::dateIn)
    private val segments = label.split(Regex("""\s+[-–—|]\s+"""))
    private val prefix = Regex("""^\[([^]]+)]""").find(label)?.groupValues?.get(1)
        ?: segments.first().takeIf { segments.size >= 3 || (segments.size == 2 && date != null) }
        ?: datePattern.find(label)?.let { label.take(it.range.first).trim(' ', '.', '_', '-') }
            ?.takeIf { it.isNotBlank() && it.none(Char::isWhitespace) }
    private val studio = clean(listOf(meta?.studio, meta?.site, item.studio, item.site, prefix)
        .firstNotNullOfOrNull { names(it).firstOrNull() }.orEmpty())
    private val cast = listOf(meta?.performers, item.performers, meta?.cast, item.cast,
        meta?.appExtras?.cast?.map { it.name }, segments.getOrNull(1)?.takeIf { segments.size >= 3 })
        .firstNotNullOfOrNull { names(it).firstOrNull() }?.substringBefore(',')?.let(::clean).orEmpty()
    private val title = clean(if (series) parent else if (segments.size >= 2 && prefix != null) segments.last()
        else label.removePrefix("[$prefix]").removePrefix(prefix.orEmpty()))
    private val part = partPattern.find(words(label))?.groupValues?.get(1)?.toInt()
    private val fileTitle = clean(file)
    private val episode = if (series) "S%02dE%02d".format(Locale.ROOT, season, number) else ""
    private val shortDate = date?.toString()?.drop(2)?.replace('-', '.').orEmpty()

    val queries: List<String> = buildList {
        if (series) {
            if (title.isNotBlank()) add("$title $episode")
        } else {
            if (studio.isNotBlank() && shortDate.isNotBlank()) add("${studio.replace(" ", "")} $shortDate")
            if (fileTitle.isNotBlank()) add(fileTitle)
            if (title.isNotBlank()) add(if (title.length < 7 && studio.isNotBlank()) "$studio $title" else title)
            if (cast.isNotBlank() && (studio.isNotBlank() || date != null)) add("${studio.ifBlank { shortDate }} $cast")
            if (parent != label) add(clean(parent))
        }
    }.map { it.take(100).trim() }.filter { it.length >= 3 && it.any(Char::isLetter) }
        .distinctBy { it.compact() }

    /** Lower ranks win. A date, studio or performer alone cannot establish a match. */
    fun rank(release: String): Int? {
        val candidate = words(release.take(512))
        val normalized = " " + candidate.lowercase(Locale.ROOT) + " "
        val foundDate = dateIn(release.take(512))
        if (date != null && foundDate != null && date != foundDate) return null
        val foundPart = partPattern.find(candidate)?.groupValues?.get(1)?.toInt()
        if (part != null && foundPart != null && part != foundPart) return null
        if (series) {
            val match = episodePattern.find(candidate) ?: return null
            if (match.groupValues[1].toInt() != season || match.groupValues[2].toInt() != number) return null
        }
        fun matches(term: String): Boolean {
            if (term.length < 2) return false
            val exact = term.lowercase(Locale.ROOT)
            if (" $exact " in normalized || " ${term.compact()} " in normalized) return true
            // Sites often join the words in their name. Respect both boundaries (Night != Midnight).
            if (term != studio) return false
            val target = term.compact()
            return normalized.trim().split(' ').let { parts ->
                parts.indices.any { i ->
                    var value = parts[i]
                    var j = i + 1
                    while (value.length < target.length && j < parts.size && target.startsWith(value)) value += parts[j++]
                    value == target
                }
            }
        }
        val sameDay = date != null && date == foundDate
        val sameStudio = matches(studio)
        val sameCast = matches(cast)
        val sameTitle = matches(title)
        if (series) return if (sameTitle) 0 else null
        val tokens = title.split(' ').filter { it.length >= 3 }.distinct()
        return when {
            sameTitle && (sameDay || sameStudio || sameCast) -> 0
            sameDay && sameStudio && sameCast -> 0
            fileTitle.length >= 8 && matches(fileTitle) -> 1
            sameTitle && title.length >= 3 -> 2
            sameDay && (sameStudio || sameCast) -> 3
            (sameStudio || sameCast) && tokens.size >= 2 && tokens.count(::matches) * 4 >= tokens.size * 3 -> 4
            else -> null
        }
    }
}
