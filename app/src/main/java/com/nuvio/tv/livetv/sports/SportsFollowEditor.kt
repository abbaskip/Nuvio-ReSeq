package com.nuvio.tv.livetv.sports

/** The picker edits either My Sports or a profile’s separate Calendar list. */
fun interface SportsFollowEditor {
    fun updateFollows(transform: (SportsFollows) -> SportsFollows)

    fun toggleTeam(team: TeamInfo) = updateFollows { f ->
        val had = f.followedTeam(team)
        if (had != null) f.copy(teams = f.teams - had)
        // Just the team (its league isn't followed with it: following the NFL is a separate choice).
        else f.copy(teams = f.teams + FollowedTeam(team.leagueId, team.id, team.name, team.abbr, team.color, team.logo), setUp = true)
    }

    fun togglePin(leagueId: String) = updateFollows { f ->
        val id = SportsCompetitions.canonicalId(leagueId)
        if (id in f.pins) f.copy(pins = f.pins - id, unpinned = f.unpinned + id)
        else f.copy(pins = f.pins + id, unpinned = f.unpinned - id, setUp = true)
    }

    fun addWord(word: String) {
        val w = word.trim()
        if (w.length < 3) return
        updateFollows { f -> if (f.words.any { it.equals(w, true) }) f else f.copy(words = f.words + w, setUp = true) }
    }

    fun removeWord(word: String) = updateFollows { f -> f.copy(words = f.words.filterNot { it.equals(word, true) }) }
}
