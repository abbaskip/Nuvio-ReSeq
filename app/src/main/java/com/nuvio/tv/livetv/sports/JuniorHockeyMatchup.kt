package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.sports.SportsCatalog.hasWord
import com.nuvio.tv.livetv.sports.SportsCatalog.norm

/** The provider can label Sweden U20 Ice Hockey "SUI" (Switzerland). Derive both
 * countries from the names and only use short forms as a pair in this fixture. */
internal data class JuniorHockeyMatchup(
    private val away: Set<String>,
    private val home: Set<String>,
    private val age: String?,
    private val women: Boolean
) {
    val searchWords = (away + home).filter { it.length >= 3 && !it.startsWith("u ") }

    private fun side(names: Set<String>) = "(?:(?:team|the) )?(?:" + names.joinToString("|", transform = Regex::escape) + ")"
    private val pairing by lazy(LazyThreadSafetyMode.NONE) {
        val a = side(away)
        val b = side(home)
        val separator = " (?:v|vs|versus|at|against|takes? on|faces?|meets?|plays?) "
        Regex(" (?:$a$separator$b|$b$separator$a) ")
    }

    /** Preserve @ and dash matchups which ordinary title normalization drops. */
    fun score(title: String, description: String?, nt: String = norm(title), nd: String = norm(description.orEmpty())): Int {
        fun mentioned(country: Set<String>) = country.any { hasWord(nt, it) || hasWord(nd, it) }
        if (!mentioned(away) || !mentioned(home)) return 0
        val text = nt + nd
        if (age != null && ages.findAll(text).any { it.groupValues[1] != age }) return 0
        if (age != null && age != "20" && worldJuniors.containsMatchIn(text) && !ages.containsMatchIn(text)) return 0
        if ((!women && female.containsMatchIn(text)) || (women && male.containsMatchIn(text))) return 0
        if (otherCompetition.containsMatchIn(text)) return 0
        val juniorListing = juniors.containsMatchIn(text) || ages.containsMatchIn(text)
        fun matches(raw: String): Boolean {
            val opponents = norm(raw.replace(separators, " vs "))
            val clean = opponents.replace(qualifiers, " ").replace(spaces, " ")
            return pairing.containsMatchIn(clean) ||
                (juniorListing && pairing.containsMatchIn(clean.replace(" and ", " vs ")))
        }
        return when {
            matches(title) -> 100
            description != null && matches(description) -> 82
            else -> 0
        }
    }

    companion object {
        private val ages = Regex("""\b(?:u|under) ?([12]\d)s?\b""")
        private val juniors = Regex("""\b(?:juniors?|jr|wjc)\b""")
        private val worldJuniors = Regex("""\b(?:world juniors?|wjc)\b""")
        private val female = Regex("""\b(?:women(?: ?s)?|girls?)\b""")
        private val male = Regex("""\b(?:men(?: ?s)?|boys?)\b""")
        private val otherCompetition = Regex("""\b(?:seniors?|olympics?|soccer|football|basketball|baseball|volleyball|curling|field hockey)\b""")
        private val qualifiers = Regex("""${ages.pattern}|${juniors.pattern}|${female.pattern}|${male.pattern}|\b(?:ice )?hockey\b""")
        private val separators = Regex("""[@/–—]|\s+-\s+|(?<=[a-zA-Z])-(?=[a-zA-Z])""")
        private val spaces = Regex(" +")

        // Hockey country codes differ from ISO codes for several national teams.
        private val countries = listOf(
            setOf("usa", "united states", "united states of america", "u s a", "u s", "us"),
            setOf("sweden", "swe"), setOf("canada", "can"), setOf("finland", "fin"),
            setOf("czechia", "czech republic", "cze"), setOf("slovakia", "svk"),
            setOf("switzerland", "sui"), setOf("germany", "ger"), setOf("latvia", "lat"),
            setOf("norway", "nor"), setOf("denmark", "den"), setOf("austria", "aut"),
            setOf("kazakhstan", "kaz"), setOf("slovenia", "slo"), setOf("france", "fra"),
            setOf("great britain", "gbr"), setOf("poland", "pol"), setOf("ukraine", "ukr"),
            setOf("italy", "ita"), setOf("hungary", "hun"), setOf("japan", "jpn"),
            setOf("australia", "aus"), setOf("russia", "rus"), setOf("belarus", "blr")
        ).flatMap { names -> names.map { it to names } }.toMap()

        fun from(league: League, away: TeamInfo, home: TeamInfo): JuniorHockeyMatchup? {
            if (league.sport != Sport.HOCKEY || league.schoolNames) return null
            val context = norm(league.name + " " + away.fullName + " " + home.fullName)
            val agesFound = ages.findAll(context).map { it.groupValues[1] }.distinct().toList()
            if (agesFound.size > 1 || (agesFound.isEmpty() && !juniors.containsMatchIn(context))) return null
            fun country(team: TeamInfo): Set<String>? {
                val name = norm(team.fullName).replace(qualifiers, " ").replace(spaces, " ").trim().removePrefix("team ")
                return countries[name]
            }
            val a = country(away) ?: return null
            val b = country(home) ?: return null
            if (a == b) return null
            return JuniorHockeyMatchup(a, b, agesFound.firstOrNull() ?: "20".takeIf {
                worldJuniors.containsMatchIn(context) || " junior ice hockey world " in context
            },
                league.women || female.containsMatchIn(context))
        }
    }
}
