package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tracking.RewatchRunPosition
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.displaySeason
import com.nuvio.tv.domain.model.displayEpisode
import com.nuvio.tv.domain.model.hasResolvedSource

/** A combined display episode needs all its canonical parts in the same viewing. */
internal fun RewatchRunPosition.selectedTvdbAnchor(videos: List<Video>): Video? {
    val newest = tvdbMarks.maxOfOrNull { it.watchedAtEpochMs ?: Long.MIN_VALUE } ?: return null
    val sessions = tvdbMarks.groupBy { it.sessionId }
    val latestSessions = sessions.values.filter { marks -> marks.any { (it.watchedAtEpochMs ?: Long.MIN_VALUE) == newest } }
    val candidates = latestSessions.flatMap { marks ->
        val watched = marks.mapTo(mutableSetOf()) { it.tvdbEpisodeId }
        val last = marks.filter { (it.watchedAtEpochMs ?: Long.MIN_VALUE) == newest }.mapTo(mutableSetOf()) { it.tvdbEpisodeId }
        videos.filter { video ->
            val ids = video.episodeIdentity?.trackingEpisodeIds.orEmpty()
            video.hasResolvedSource && video.available != false && (video.displaySeason ?: 0) > 0 &&
                ids.any(last::contains) && ids.all(watched::contains)
        }
    }
    return candidates.maxWithOrNull(compareBy({ it.displaySeason }, { it.displayEpisode }))
}

/**
 * Replaces the account runs with the optimistic ones a Continue Watching mark just advanced.
 *
 * The optimistic entry is keyed by the run's own content id, which is what the row matches. It is
 * kept until the account read reports the same or a later episode, so a stale read cannot pull the
 * row back below the mark the user just made.
 */
internal fun mergeOptimisticRewatchRuns(
    accountRuns: List<RewatchRunPosition>,
    optimisticRuns: Map<String, RewatchRunPosition>
): List<RewatchRunPosition> {
    if (optimisticRuns.isEmpty()) return accountRuns
    val accountIds = accountRuns.mapTo(mutableSetOf()) { run -> run.contentId }
    return (
        accountRuns.map { run -> optimisticRuns[run.contentId] ?: run } +
            optimisticRuns.values.filter { run -> run.contentId !in accountIds }
        ).sortedByDescending { run -> run.markedAtEpochMs }
}

/**
 * The id forms of the runs whose Continue Watching answers are stale.
 *
 * A run that appears, disappears or moves to another episode invalidates the row answers of its
 * series. A run whose mark time alone changes does not: the next-up resolution is keyed by the
 * position, so a mark that leaves the position in place leaves that key valid too. Returning every
 * id form the run matches keeps a catalogue id and the provider ids from missing the same series.
 */
internal fun changedRewatchRunKeys(
    previous: List<RewatchRunPosition>,
    current: List<RewatchRunPosition>,
): Set<String> {
    val previousByContentId = previous.associateBy(RewatchRunPosition::contentId)
    val currentByContentId = current.associateBy(RewatchRunPosition::contentId)
    val changed = mutableListOf<RewatchRunPosition>()
    previousByContentId.forEach { (contentId, before) ->
        val after = currentByContentId[contentId]
        when {
            after == null -> changed += before
            after.seasonNumber != before.seasonNumber ||
                after.episodeNumber != before.episodeNumber ||
                (after.tvdbMarks != before.tvdbMarks && after.tvdbAnchorKey() != before.tvdbAnchorKey()) -> {
                changed += before
                changed += after
            }
        }
    }
    currentByContentId.forEach { (contentId, after) ->
        if (contentId !in previousByContentId) changed += after
    }
    return changed
        .flatMapTo(mutableSetOf()) { run -> listOf(run.contentId) + run.matchKeys }
        .mapTo(mutableSetOf()) { key -> key.trim() }
        .apply { remove("") }
}

/**
 * Whether the account caught up with a run a Continue Watching mark advanced, so the optimistic
 * entry can go.
 *
 * The account's run of the series has reached the marked episode or moved past it, in the
 * catalogue's order across seasons, or the account runs the series no more. Both happen when the
 * mark completes a session: Simkl reports a session that covers every episode of its item as
 * completed, and the series then runs on another season's session or not at all. Waiting for the
 * same season only kept the finished season's card up until the hold timed out.
 */
internal fun accountCaughtUpWithOptimisticRun(
    accountRuns: List<RewatchRunPosition>,
    optimistic: RewatchRunPosition
): Boolean {
    val run = accountRuns.firstOrNull { candidate -> candidate.matches(optimistic.contentId) } ?: return true
    return run.isAtOrPast(optimistic)
}

/**
 * Whether this run stands at [other]'s episode or after it, in the catalogue's order across seasons.
 * An episode number alone says nothing once the runs sit in different seasons.
 */
internal fun RewatchRunPosition.isAtOrPast(other: RewatchRunPosition): Boolean =
    compareValuesBy(
        this,
        other,
        RewatchRunPosition::seasonNumber,
        RewatchRunPosition::episodeNumber
    ) >= 0

/**
 * The saved next up dismissals without the ones a running rewatch now overrides.
 *
 * A dismissal is kept per content id, and closing a run used to save one. A new run of the same
 * title opened on another device would then be filtered out of Continue Watching even though the
 * account reports it as running, while the detail screen still shows it. A run wins over the
 * dismissal of its title; the other dismissals are left alone.
 */
internal fun withoutLiveRewatchDismissals(
    dismissed: Set<String>,
    runs: List<RewatchRunPosition>
): Set<String> {
    if (dismissed.isEmpty() || runs.isEmpty()) return dismissed
    return dismissed.filterNotTo(mutableSetOf()) { key ->
        runs.any { run -> run.matches(key) }
    }
}

/**
 * The runs whose card is the one on screen: no completed seed of the series is newer than the run.
 *
 * Same comparison as [applyRewatchRunPositions]. A run older than the canonical watch leaves the
 * canonical card on screen, and a dismissal of that card has to hold.
 */
internal fun runsLeadingTheirSeries(
    seeds: List<WatchProgress>,
    runs: List<RewatchRunPosition>,
): List<RewatchRunPosition> = runs.filter { run ->
    seeds.none { seed -> run.matches(seed.contentId) && run.markedAtEpochMs < seed.lastWatched }
}

/**
 * Whether a Next Up card stands for the rewatch run of its series. The run moves the card's seed
 * onto its own position, so a card seeded anywhere else is the canonical card.
 */
internal fun isRewatchRunCard(
    runs: List<RewatchRunPosition>,
    contentId: String,
    seedSeason: Int?,
    seedEpisode: Int?,
): Boolean {
    val run = runs.firstOrNull { candidate -> candidate.matches(contentId) } ?: return false
    return run.seasonNumber == seedSeason && run.episodeNumber == seedEpisode
}

/** The pending marker only advances a confirmed Simkl seed for its own current run. */
internal fun WatchProgress.withPendingRewatchMark(pending: RewatchRunPosition): WatchProgress {
    val confirmed = rewatchRun ?: return this
    if (!pending.matches(contentId) || pending.contentId != confirmed.contentId || pending.markedAtEpochMs <= lastWatched ||
        !pending.isAtOrPast(confirmed) || pending.tvdbMarks != confirmed.tvdbMarks) return this
    return com.nuvio.tv.core.tracking.applyRewatchRunPositions(listOf(this), listOf(pending)).single()
}

/** A corrected canonical mark can move the selected TVDB episode even at the same native number. */
private fun RewatchRunPosition.tvdbAnchorKey(): Pair<Set<Pair<Long, Long>>, Set<Pair<Long, Long>>>? {
    if (tvdbMarks.isEmpty()) return null
    val newest = tvdbMarks.maxOf { it.watchedAtEpochMs ?: Long.MIN_VALUE }
    val all = tvdbMarks.mapTo(mutableSetOf()) { it.sessionId to it.tvdbEpisodeId }
    val latest = tvdbMarks.filter { (it.watchedAtEpochMs ?: Long.MIN_VALUE) == newest }
        .mapTo(mutableSetOf()) { it.sessionId to it.tvdbEpisodeId }
    return all to latest
}
