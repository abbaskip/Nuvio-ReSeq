package com.nuvio.tv.livetv.calendar

import com.nuvio.tv.R
import com.nuvio.tv.livetv.sports.*

internal enum class CalendarSportsSource(val label: Int) {
    MINE(R.string.calendar_my_sports),
    CUSTOM(R.string.calendar_custom),
    ALL(R.string.calendar_all_enabled)
}

internal data class CalendarSports(
    val source: CalendarSportsSource = CalendarSportsSource.MINE,
    val picks: SportsFollows = SportsFollows()
)

internal data class CalendarSportsEditor(val picks: SportsFollows, val editor: SportsFollowEditor)

// Include intermediate categories as well as entire sports and individual competitions.
// A category includes its tournaments and any matching guide feed.
internal fun calendarCatalogue(settings: SportsSettings): List<League> {
    val categories = SportsTaxonomy.leagues.filter { league ->
        val node = SportsTaxonomy.byId[league.id.removePrefix("taxonomy/")]
        node?.parentId != null && node.children.isNotEmpty()
    }
    val whole = SportsTaxonomy.wholeSportLeagues.map { it.copy(id = SportsCompetitions.canonicalId(it.id)) }
    val competitions = SportsCatalog.browseOrdered(settings).filterNot { league ->
        league.id.startsWith("guide/") && categories.any {
            it.short.equals(league.name, true) && SportsTaxonomy.includesLeague(it.id, league.id)
        }
    }
    return (whole + categories + competitions).distinctBy { it.id }
        .filter { SportsTaxonomy.accepts(it, settings.excludedSportsNodes) }
}
