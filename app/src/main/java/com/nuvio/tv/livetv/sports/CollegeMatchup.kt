package com.nuvio.tv.livetv.sports

/** Only accept an inferred school name when the listing identifies both complete opponents. */
internal class CollegeMatchup private constructor(
    private val away: School,
    private val home: School,
    val shortened: Set<String>
) {
    fun matches(listing: String, normalized: String = SportsCatalog.norm(listing)): Boolean {
        if (!SportsCatalog.hasWord(normalized, "university") && shortened.none { SportsCatalog.hasWord(normalized, it) }) return false
        if (!opponents.containsMatchIn(listing)) return false
        for (part in listing.split(fields)) {
            for (separator in opponents.findAll(part)) {
                val left = SportsCatalog.norm(part.substring(0, separator.range.first)).trim()
                val right = SportsCatalog.norm(part.substring(separator.range.last + 1)).trim()
                if (left == right) continue
                if ((away.matches(left) && home.matches(right)) || (home.matches(left) && away.matches(right))) return true
            }
        }
        return false
    }

    private class School(names: List<String>) {
        private val official = names.toSet()
        val shortened = official.mapNotNull(::shortName).toSet()

        fun matches(label: String): Boolean =
            label in official || label in shortened || shortName(label) in official
    }

    companion object {
        private val opponents = Regex("""\s+(?:vs\.?|v\.?|versus|at|@|[-–—])\s+""", RegexOption.IGNORE_CASE)
        // Provider prefixes, a repeated parenthesised matchup, and a trailing broadcast date.
        private val fields = Regex("""[:|\n]|\s+\((?=[^()]*\s(?:vs\.?|v\.?|versus|at|@)\s)|\s+@\s+(?=\d)""", RegexOption.IGNORE_CASE)
        private val generic = setOf("the", "state", "college", "university", "national", "tech")

        private fun shortName(name: String): String? {
            val short = when {
                name.startsWith("the university of ") -> name.removePrefix("the university of ")
                name.startsWith("university of ") -> name.removePrefix("university of ")
                name.endsWith(" university") -> name.removeSuffix(" university")
                " university " in name -> name.replaceFirst(" university ", " ")
                else -> return null
            }
            return short.takeIf { it.length >= 3 && it !in generic && !SportsCatalog.hasWord(" $it ", "university") }
        }

        fun from(league: League, awayNames: List<String>, homeNames: List<String>): CollegeMatchup? {
            if (!league.schoolNames) return null
            val away = School(awayNames)
            val home = School(homeNames)
            val shortened = away.shortened + home.shortened
            return CollegeMatchup(away, home, shortened)
        }
    }
}
