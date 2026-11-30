package com.nuvio.tv.ui.screens.tvmix

import com.nuvio.tv.data.cw.CwProjection
import com.nuvio.tv.domain.model.*

/** Use the same settled card and selected-order identity the Home action would open. */
internal fun orderedMixEpisode(show: TvMixShow, meta: Meta, projection: CwProjection,
    hasHistory: Boolean, historyReady: Boolean): TvMixSelection? {
    val watchable = meta.videos.watchableEpisodes().sortedWith(episodeSequenceComparator)
    val first = watchable.firstOrNull() ?: return null
    val aliases = setOfNotNull(meta.id, show.id, show.imdbId)
    val member = aliases.firstNotNullOfOrNull(projection.members::get)
    val restartAt = show.restartRequestedAt
    // A restart can be continued outside the mix before this show is drawn again.
    val pendingSince = restartAt?.takeUnless { requestedAt ->
        member?.progress?.let { it.isReplayAnchor && it.lastWatched >= requestedAt } == true
    }
    val current = member?.inProgress?.takeIf { pause ->
        !pause.chooseEpisode && (pendingSince == null || pause.lastWatched >= pendingSince)
    }
    val next = member?.nextUp
    val video = when {
        current != null -> watchable.resolvedEpisodeForPlayback(current.tvdbContext, current.videoId)
        pendingSince != null -> first
        member?.inProgress != null -> null
        next != null && !next.chooseEpisode && next.hasAired -> watchable.resolvedEpisodeForPlayback(next.tvdbContext, next.videoId)
        member != null || hasHistory || !historyReady || aliases.any { !projection.completed[it].isNullOrEmpty() } -> null
        else -> first
    } ?: return null
    // A later announced or currently unavailable episode still belongs to the show.
    val finale = meta.videos.filter { (it.displaySeason ?: 0) > 0 && it.displayEpisode != null }
        .maxWithOrNull(episodeSequenceComparator)
    return TvMixSelection(meta, video, orderedShowId = show.id, resume = current != null,
        finalEpisode = finale?.episodeListKey == video.episodeListKey, restarting = restartAt != null)
}
