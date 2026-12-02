package com.nuvio.tv.core.gemini

import com.nuvio.tv.domain.model.DiscoveryQuery
import kotlinx.serialization.json.*
import java.time.Year

// Gemini returns concepts as separate terms. DiscoveryQuery stores the editable comma-separated form.
internal val discoveryFilterSchema = buildJsonObject {
    put("type", "OBJECT")
    put("properties", buildJsonObject {
        fun scalar(name: String, type: String) = put(name, buildJsonObject { put("type", type) })
        fun array(name: String, type: String) = put(name, buildJsonObject {
            put("type", "ARRAY")
            put("items", buildJsonObject { put("type", type) })
        })
        for (name in listOf("television", "hideWatched", "matchAllGenres", "matchAllKeywords", "matchAllTitles")) scalar(name, "BOOLEAN")
        for (name in listOf("dateFrom", "dateTo", "originalLanguage", "certification", "certificationCountry", "seriesStatus", "sort")) scalar(name, "STRING")
        for (name in listOf("releaseDecade", "minimumVotes", "runtimeFrom", "runtimeTo")) scalar(name, "INTEGER")
        scalar("minimumRating", "NUMBER")
        array("genres", "INTEGER")
        array("excludedGenres", "INTEGER")
        array("keywords", "STRING")
        array("titleContains", "STRING")
    })
}

internal fun decodeFilters(json: String, television: Boolean = false): DiscoveryQuery {
    val fields = Json.parseToJsonElement(json).jsonObject.toMutableMap()
    require(fields.isNotEmpty())
    val decade = fields.remove("releaseDecade")?.jsonPrimitive?.int
    if (decade != null) {
        require(decade in 1800..2100 && decade % 10 == 0)
        fields.putIfAbsent("dateFrom", JsonPrimitive("$decade-01-01"))
        fields.putIfAbsent("dateTo", JsonPrimitive("${decade + 9}-12-31"))
    }
    for (name in listOf("keywords", "titleContains")) {
        val terms = fields[name] as? JsonArray ?: continue
        val names = terms.map { require(it.jsonPrimitive.isString); it.jsonPrimitive.content.trim() }
        fields[name] = JsonPrimitive(names.filter(String::isNotBlank).distinct().joinToString(", "))
    }
    for (name in listOf("minimumRating", "minimumVotes", "runtimeFrom", "runtimeTo", "seriesStatus")) {
        fields[name]?.let { fields[name] = JsonPrimitive(it.jsonPrimitive.content) }
    }
    for (name in listOf("dateFrom", "dateTo")) {
        val value = fields[name]?.jsonPrimitive?.content ?: continue
        if (value.matches(Regex("""\d{4}"""))) fields[name] = JsonPrimitive(value + if (name == "dateFrom") "-01-01" else "-12-31")
    }
    val decoded = Json.decodeFromJsonElement<DiscoveryQuery>(JsonObject(fields))
    val query = if ("television" in fields) decoded else decoded.copy(television = television)
    require(query.validationError() == null)
    require(query.genres.size + query.excludedGenres.size <= 24)
    require(query.titleContains.length <= 200 && query.keywords.length <= 200)
    require(if (query.television) query.certification.isBlank() else query.seriesStatus.isBlank())
    return query
}

// An unqualified holiday + release decade translates exactly. Keep this narrow so that a
// setting ("set in the 90s"), a title, or an added constraint still goes through interpretation.
private val decades = listOf("twenties", "thirties", "forties", "fifties", "sixties", "seventies", "eighties", "nineties")
private val decadePattern = """(?:(?:19|20)?[0-9]0['’]?s|${decades.joinToString("|")})"""
private const val holidayPattern = "(?:christmas|xmas|halloween|thanksgiving|easter|valentine['’]?s day)"
private const val mediaPattern = "(?:movies?|films?|tv shows?|shows?|series)"
private val decadeFirst = Regex("""['’]?($decadePattern)\s+($holidayPattern)\s+($mediaPattern)""", RegexOption.IGNORE_CASE)
private val decadeLast = Regex("""($holidayPattern)\s+($mediaPattern)\s+(?:from|released in|made in|of)\s+(?:the\s+)?['’]?($decadePattern)""", RegexOption.IGNORE_CASE)

private val placeAndDecade = Regex("""(?:['’]?($decadePattern)\s+)?($holidayPattern)(?:\s+($mediaPattern))?\s+(?:set\s+)?(?:in|at)\s+([a-z][a-z .'-]{0,48}?)(?:\s+(?:in|from|during)\s+(?:the\s+)?['’]?($decadePattern))?""", RegexOption.IGNORE_CASE)

internal fun holidayReleaseQuery(question: String, currentYear: Int = Year.now().value): DiscoveryQuery? {
    val phrase = question.trim().trimEnd('.', '?').trim().lowercase()
        .removePrefix("give me a list of ").removePrefix("show me ")
    val setting = placeAndDecade.matchEntire(phrase)
    val (decade, holiday, media) = decadeFirst.matchEntire(phrase)?.destructured?.let { (whenReleased, theme, type) ->
        Triple(whenReleased, theme, type)
    } ?: decadeLast.matchEntire(phrase)?.destructured?.let { (theme, type, whenReleased) ->
        Triple(whenReleased, theme, type)
    } ?: setting?.destructured?.let { (prefix, theme, type, place, suffix) ->
        if ((prefix.isNotBlank() && suffix.isNotBlank()) || place.removePrefix("the ") in decades) return null
        if (place.split(' ').any { it in setOf("with", "without", "about", "under", "over", "and", "or", "during", "from", "in") }) return null
        Triple(prefix.ifEmpty { suffix }, theme, type.ifEmpty { "movie" })
    } ?: return null
    val place = setting?.groupValues?.get(4)?.trim()?.let { if (it in setOf("nyc", "n.y.c.", "new york")) "new york city" else it }
    val digits = decade.takeWhile(Char::isDigit)
    val shortYear = digits.toIntOrNull() ?: (decades.indexOf(decade) + 2) * 10
    val thisCentury = currentYear / 100 * 100
    val firstYear = if (digits.length == 4) shortYear else (thisCentury + shortYear).let { if (it > currentYear) it - 100 else it }
    return DiscoveryQuery(television = media !in setOf("movie", "movies", "film", "films"),
        dateFrom = if (decade.isEmpty()) "" else "$firstYear-01-01", dateTo = if (decade.isEmpty()) "" else "${firstYear + 9}-12-31",
        keywords = listOfNotNull(if (holiday == "xmas") "christmas" else holiday.replace('’', '\''), place).joinToString(", "),
        matchAllKeywords = place != null)
}
