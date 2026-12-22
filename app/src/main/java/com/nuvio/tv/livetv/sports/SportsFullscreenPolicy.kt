package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.player.LivePlaybackState

/** Maximizing the selected live channel changes presentation, without tuning it again. */
internal fun canExpandSportsPreview(playback: LivePlaybackState, selectedChannelKey: String): Boolean =
    playback.channelKey == selectedChannelKey && playback.catchupTitle == null && playback.error == null

/** A guide refresh can remove the airing while the viewer is still watching it. */
internal fun SportsPageLists?.eventForDetails(
    openId: String?,
    calendarFixture: SportsEvent?,
    playback: LivePlaybackState
): SportsEvent? {
    if (openId == null) return null
    val fixture = calendarFixture?.takeIf { it.id == openId }
    return fixture?.takeIf { it.source == EventSource.GUIDE }
        ?: this?.opened?.takeIf { it.id == openId }
        ?: this?.known?.firstOrNull { it.id == openId && it.source != EventSource.GUIDE }
        ?: fixture
        ?: playback.sportsEvent?.takeIf { playback.hasPreviewContent && it.id == openId }
}
