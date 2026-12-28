package com.nuvio.tv.livetv.calendar

import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.sports.*
import java.time.ZoneId

/** Test match coverage moves between channels and sessions during a local calendar day. */
internal object CalendarTestMatches {
    data class Match(val teams: List<String>, val squad: String, val number: Int?) {
        fun compatible(other: Match) = teams == other.teams && squad == other.squad &&
            (number == null || other.number == null || number == other.number)

        fun title(): String {
            val ordinal = number?.let { listOf("", "1st ", "2nd ", "3rd ", "4th ", "5th ", "6th ")[it] }.orEmpty()
            val division = if (squad == "women") "Women’s " else ""
            return teams.joinToString(" v ") + " · " + division + ordinal + "Test"
        }
    }

    private val countries = InternationalCricket.teams.associate { it.name.lowercase() to it.name } + mapOf(
        "nz" to "New Zealand", "nzl" to "New Zealand", "ind" to "India", "aus" to "Australia",
        "eng" to "England", "sa" to "South Africa", "rsa" to "South Africa", "wi" to "West Indies",
        "sl" to "Sri Lanka", "pak" to "Pakistan", "ban" to "Bangladesh", "afg" to "Afghanistan",
        "ire" to "Ireland", "zim" to "Zimbabwe",
        "blackcaps" to "New Zealand", "black caps" to "New Zealand", "kiwis" to "New Zealand",
        "proteas" to "South Africa", "aussies" to "Australia", "windies" to "West Indies")
    private val team = countries.keys.joinToString("|", "(?:", ")")
    private val pairing = Regex("""\b($team)(?: (?:women|men)(?: s)?)? (?:v|vs|versus|against|at|and|take on|takes on|host|hosts|face|faces|tour of) (?:the )?($team)\b""")
    private val test = Regex("""\btests?\b""")
    private val otherFormat = Regex("""\b(?:odis?|t20i?s?|t10|one day|twenty20)\b""")
    private val otherSquad = Regex("""\b(?:under ?\d+|u ?\d+|youth|xi|legends)\b|\b$team a\b""")
    private val women = Regex("""\b(?:women s|women|womens|ladies)\b""")
    private val ordinal = Regex("""\b(1st|2nd|3rd|4th|5th|6th|first|second|third|fourth|fifth|sixth) test\b""")
    private val numbers = listOf("first", "second", "third", "fourth", "fifth", "sixth")
    private val generic = Regex("""(?:live )?(?:test cricket|cricket test|test match)(?: live)?""")
    private val dayNumber = Regex("""\bday ([1-6])\b""")
    private val mappedDay = Regex("""~d([1-6])$""")

    fun dayOffset(event: SportsEvent): Long {
        if (event.source != EventSource.MAPPED) return 0
        val day = mappedDay.find(event.id) ?: dayNumber.find(SportsTaxonomy.normalize(event.subtitle.orEmpty()))
        return (day?.groupValues?.get(1)?.toLong() ?: 1L) - 1
    }

    fun anonymousTest(air: SportsEvent, league: League?) = league?.sport == Sport.CRICKET &&
        generic.matches(SportsTaxonomy.normalize(air.title))

    private fun number(text: String) = ordinal.find(text)?.groupValues?.get(1)?.let {
        it.first().digitToIntOrNull() ?: (numbers.indexOf(it) + 1)
    }

    private fun identify(title: String, description: String?, league: League, sides: List<Side> = emptyList(),
        requireTest: Boolean = true): Match? {
        val headline = SportsTaxonomy.normalize(title)
        val context = SportsTaxonomy.normalize(description.orEmpty())
        val competition = SportsTaxonomy.normalize(league.name)
        val labels = sides.map { it.team.fullName.ifBlank { it.team.name } }
        val text = "$headline $context $competition " + SportsTaxonomy.normalize(labels.joinToString(" "))
        if ((requireTest && !test.containsMatchIn(text)) || otherFormat.containsMatchIn(text) ||
            otherSquad.containsMatchIn(text)) return null
        fun pairs(s: String) = pairing.findAll(s).map { m ->
            listOf(countries.getValue(m.groupValues[1]), countries.getValue(m.groupValues[2])).sorted()
        }.distinct().toList()
        val names = if (labels.size == 2) labels.map { label ->
            val plain = SportsTaxonomy.normalize(label).replace(women, "").trim()
            countries[plain] ?: InternationalCricket.country(plain)?.let { countries[it.replace('-', ' ')] }
                ?: return null
        }.sorted() else pairs(headline).ifEmpty { pairs(context) }.singleOrNull() ?: return null
        if (names[0] == names[1]) return null
        return Match(names, if (league.women || women.containsMatchIn(text)) "women" else "open", number(text))
    }

    fun fixture(event: SportsEvent, league: League?): Match? {
        if (league?.sport != Sport.CRICKET) return null
        return identify(event.title, event.subtitle, league, event.sides)
    }

    private data class Broadcast(val event: SportsEvent, val hit: Pair<String, EpgProgram>, val match: Match)
    private data class Day(val teams: List<String>, val squad: String, val date: Long)

    class Fixtures(events: List<SportsEvent>, val zone: ZoneId, leagueOf: (SportsEvent) -> League?) {
        private data class Entry(val event: SportsEvent, val match: Match, val first: Long, val last: Long) {
            fun covers(day: Long, zone: ZoneId) = if (event.source == EventSource.MAPPED)
                day == event.startMs.calendarDay(zone) else day in first..last
        }
        private val entries = mutableListOf<Entry>()
        private val sources = mutableMapOf<String, MutableList<SportsEvent>>()
        val canonical: List<SportsEvent>
        val otherFixtures: List<SportsEvent>

        init {
            val other = mutableListOf<SportsEvent>()
            val candidates = events.distinctBy { it.id }.mapNotNull { event ->
                val match = fixture(event, leagueOf(event)) ?: run { other += event; return@mapNotNull null }
                val first = event.startMs.calendarDay(zone) - dayOffset(event)
                val last = event.endMs?.minus(1)?.calendarDay(zone)
                Entry(event, match, first, if (last != null && last > first) last else first + 4)
            }.sortedWith(compareByDescending<Entry> { it.event.source == EventSource.CRICKET_AUSTRALIA }
                .thenBy { it.event.source == EventSource.MAPPED }
                .thenByDescending { it.event.hasTime && it.event.endMs != null }
                .thenByDescending { it.event.source == EventSource.ESPN }
                .thenByDescending { it.event.sides.size }.thenBy { it.event.id })
            for (candidate in candidates) {
                val known = entries.singleOrNull { it.match.compatible(candidate.match) &&
                    if (it.event.source == EventSource.MAPPED)
                        it.event.startMs.calendarDay(zone) == candidate.event.startMs.calendarDay(zone)
                    else kotlin.math.abs(it.first - candidate.first) <= 1 }
                if (known == null) entries += candidate
                val owner = known ?: candidate
                sources.getOrPut(owner.event.id) { mutableListOf() }.add(candidate.event)
            }
            canonical = entries.map { it.event }
            otherFixtures = other
        }

        fun sources(event: SportsEvent): List<SportsEvent> = sources[event.id] ?: listOf(event)

        fun sourcesOn(event: SportsEvent, day: Long) = sources[event.id]?.filter {
            it.source != EventSource.MAPPED || it.startMs.calendarDay(zone) == day
        } ?: listOf(event)

        fun liveSession(p: EpgProgram, event: SportsEvent): Boolean {
            val label = dayNumber.find(SportsTaxonomy.normalize(p.title + " " + p.description.orEmpty()))
                ?.groupValues?.get(1)?.toLong()
            val opening = java.time.Instant.ofEpochMilli(event.startMs).atZone(zone)
            val firstDay = opening.toLocalDate().toEpochDay() - dayOffset(event)
            val date = p.startMs.calendarDay(zone)
            if (!event.hasTime) return label == null || label == date - firstDay + 1
            // A late session can cross midnight in the viewer's zone. Apply the same local
            // opening time on each match day, allowing for early starts and coverage.
            return (date - 1..date + 1).any { day ->
                val offset = day - firstDay
                val start = opening.plusDays(day - opening.toLocalDate().toEpochDay()).toInstant().toEpochMilli()
                offset in 0..5 && (label == null || label == offset + 1) &&
                    p.startMs in (start - 90 * 60_000L) until (start + 10 * 3_600_000L) &&
                    p.stopMs > start - 30 * 60_000L
            }
        }

        fun named(air: SportsEvent, league: League?): SportsEvent? {
            if (entries.isEmpty() || league?.sport != Sport.CRICKET) return null
            // The schedule establishes the format even when TV lists only the opponents.
            val match = identify(air.title, air.subtitle, league, requireTest = false) ?: return null
            val day = air.startMs.calendarDay(zone)
            return entries.singleOrNull { it.covers(day, zone) && it.match.compatible(match) }?.event
        }

        /** A title such as "Test Cricket" needs an independently corroborated fixture and match day. */
        fun unnamed(air: SportsEvent, league: League?, corroborated: Set<String>): SportsEvent? {
            if (league == null || !anonymousTest(air, league)) return null
            val day = air.startMs.calendarDay(zone)
            val hits = air.guideHits.map { (_, p) ->
                val text = SportsTaxonomy.normalize(p.title + " " + p.description.orEmpty())
                val dayOfTest = dayNumber.find(text)?.groupValues?.get(1)?.toInt() ?: return null
                // A generic title can still name the opponents in its description. Only the
                // named matcher may assign that programme, even when another Test fits its day.
                if (pairing.containsMatchIn(text) || otherFormat.containsMatchIn(text) || otherSquad.containsMatchIn(text)) return null
                val squad = if (league.women || women.containsMatchIn(text)) "women" else "open"
                val n = number(text)
                val possible = entries.filter { it.covers(day, zone) && it.match.squad == squad &&
                    (n == null || it.match.number == null || n == it.match.number) }
                (possible.singleOrNull() ?: possible.singleOrNull { day - it.first + 1 == dayOfTest.toLong() })?.event ?: return null
            }
            return hits.distinctBy { it.id }.singleOrNull()?.takeIf { it.id in corroborated }
        }
    }

    fun merge(airings: List<SportsEvent>, zone: ZoneId, leagueOf: (SportsEvent) -> League?): List<SportsEvent> {
        val result = mutableListOf<SportsEvent>()
        val groups = mutableMapOf<Day, MutableList<Broadcast>>()
        for (air in airings) {
            val league = leagueOf(air)
            if (league?.sport != Sport.CRICKET) { result += air; continue }
            val unknown = mutableListOf<Pair<String, EpgProgram>>()
            for (hit in air.guideHits) {
                val p = hit.second
                val match = identify(p.title, p.description, league)
                if (match == null) { unknown += hit; continue }
                val day = Day(match.teams, match.squad, p.startMs.calendarDay(zone))
                groups.getOrPut(day) { mutableListOf() }.add(Broadcast(air, hit, match))
            }
            if (unknown.isNotEmpty()) result += if (unknown.size == air.guideHits.size) air else air.copy(guideHits = unknown)
        }
        for ((day, parts) in groups) {
            val singleNumber = parts.mapNotNull { it.match.number }.distinct().singleOrNull()
            for ((number, slots) in parts.groupBy { it.match.number ?: singleNumber }) {
                val first = slots.minBy { it.hit.second.startMs }
                val match = first.match.copy(number = number)
                val hits = slots.map { it.hit }.distinctBy { it.first to it.second.startMs }.sortedBy { it.second.startMs }
                val id = listOf("guide:test", day.teams.joinToString("-"), day.squad, number ?: "test", day.date).joinToString(":")
                result += first.event.copy(id = id, title = match.title(), startMs = hits.first().second.startMs,
                    endMs = hits.maxOf { it.second.stopMs }, guideHits = hits,
                    state = if (slots.any { it.event.state == GameState.LIVE }) GameState.LIVE else first.event.state)
            }
        }
        return result
    }
}
