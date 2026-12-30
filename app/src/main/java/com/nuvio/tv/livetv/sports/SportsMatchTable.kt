package com.nuvio.tv.livetv.sports

// Leave room for at least one neighbour on each side, unless the table ends first.
private const val TABLE_ROWS = 10

private fun sharedWindow(ranks: List<Int>, indices: List<Int>): IntRange? {
    if (indices.size != 2) return null
    val first = indices.min()
    val last = indices.max()
    if (first == last || last - first + 1 > TABLE_ROWS - 2) return null
    // A partial feed can put distant teams side by side. Never bridge missing ranks.
    if ((first until last).any { ranks[it + 1] != ranks[it] + 1 }) return null
    var start = first
    var end = last
    while (end - start + 1 < TABLE_ROWS) {
        val above = start > 0 && ranks[start - 1] == ranks[start] - 1
        val below = end < ranks.lastIndex && ranks[end + 1] == ranks[end] + 1
        when {
            above && (!below || first - start <= end - last) -> start--
            below -> end++
            else -> break
        }
    }
    return start..end
}

private fun StandingsRow.matchesSide(team: TeamInfo): Boolean =
    if (id.isNotBlank()) id == team.id
    else name.equals(team.name, true) || name.equals(team.fullName, true)

private fun matchColumns(sport: Sport, rows: List<StandingsRow>): List<StandingsColumn> {
    fun has(key: String) = rows.any { key in it.values }
    fun column(label: String, vararg keys: String): StandingsColumn? =
        keys.firstOrNull(::has)?.let { StandingsColumn(it, label) }

    val wins = column("W", "wins", "gamesWon")
    val losses = column("L", "losses", "gamesLost")
    val points = column("Pts", "points")
    return when {
        sport == Sport.AUSSIE_RULES && points != null -> listOfNotNull(points, column("%", "percentage"))
        sport == Sport.HOCKEY && has("otLosses") -> listOfNotNull(wins, losses, column("OTL", "otLosses"), points)
        points != null -> {
            val diff = if (sport == Sport.RUGBY || sport == Sport.RUGBY_LEAGUE) "PD" else "GD"
            listOfNotNull(column("P", "gamesPlayed"), column(diff, "pointDifferential", "pointsDifference", "differential"), points)
        }
        wins == null && has("overall") -> listOfNotNull(column("Conf", "vsconf", "vs. Conf."), column("Overall", "overall"))
        else -> listOfNotNull(wins, losses, column("PCT", "winPercent", "leagueWinPercent"))
    }
}

/** Some pre-game summaries (notably the NRL) omit the ladder already loaded for the team cards. */
internal fun cachedMatchTable(ev: SportsEvent, sport: Sport, table: Standings?): List<TeamTableSection> {
    if (table == null || table.leagueId != ev.leagueId || ev.state != GameState.PRE ||
        sport == Sport.CRICKET || table.kind == StandingsKind.RACING || ev.sides.size != 2) return emptyList()
    return matchTableSections(ev.ordered(sport), sport, table.groups)
}

/** Keep each side in its smallest division, even when a larger conference contains both. */
internal fun matchTableSections(sides: List<Side>, sport: Sport, groups: List<StandingsGroup>): List<TeamTableSection> {
    val byGroup = sides.groupBy { side ->
        groups.filter { group -> group.rows.any { it.matchesSide(side.team) } }.minByOrNull { it.rows.size }
    }
    return byGroup.flatMap { (group, participants) ->
        if (group == null) return@flatMap emptyList()
        val ranked = group.rows
        val indices = participants.map { side -> ranked.indexOfFirst { it.matchesSide(side.team) } }
        val columns = matchColumns(sport, ranked)
        fun section(title: String, window: IntRange, highlights: List<Int>): TeamTableSection {
            val rows = window.map { i ->
                val row = ranked[i]
                TableRow(row.pos.toString(), row.name, columns.map { row.values[it.key] ?: "–" }, i in highlights)
            }
            return TeamTableSection(title, columns.map { it.label }, rows)
        }

        val shared = sharedWindow(ranked.map { it.pos }, indices)
        if (shared != null) {
            val title = group.name.ifBlank { participants.joinToString(" / ") { it.team.name } }
            listOf(section(title, shared, indices))
        } else indices.mapIndexed { i, index ->
            val rank = ranked[index].pos
            val start = if (ranked.getOrNull(index - 1)?.pos == rank - 1) index - 1 else index
            val end = if (ranked.getOrNull(index + 1)?.pos == rank + 1) index + 1 else index
            section(group.name.ifBlank { participants[i].team.name }, start..end, listOf(index))
        }
    }
}
