package com.nuvio.tv.livetv.sports

internal val cricketDelays = setOf("Rain Delay", "RainDelay", "Delayed", "Suspended", "BadLight", "Bad Light")
private val cricketPauses = cricketDelays + setOf("Stumps", "Awaiting update", "In progress")

internal fun SportsEvent.hasCricketDelay(): Boolean =
    state == GameState.OFF && source != EventSource.GUIDE &&
        status in cricketDelays && SportsCatalog.league(leagueId)?.sport == Sport.CRICKET

/** Keep an announced delay on the schedule without treating it as play or a later session. */
internal fun SportsEvent.isDelayedCricketStart(now: Long): Boolean = now < startMs && hasCricketDelay()

/** A break in an unfinished match, bounded even when a provider omits its end date. */
internal fun SportsEvent.isPausedOngoingCricket(now: Long): Boolean =
    source != EventSource.GUIDE && state == GameState.OFF &&
        hasCricketPauseStatus() &&
        now >= startMs && now < cricketEndMs()

internal fun SportsEvent.hasCricketPauseStatus(): Boolean =
    status in cricketPauses && SportsCatalog.league(leagueId)?.sport == Sport.CRICKET

internal fun SportsEvent.cricketEndMs(): Long = endMs ?: (startMs + 5 * 86_400_000L)
