package com.nuvio.tv.core.playbackqueue

import com.nuvio.tv.domain.model.TvdbPlaybackContext

internal fun portableTvdbContext(value: String): Boolean {
    if (value == "provider") return true
    if (value.length > 16_384) return false
    val context = TvdbPlaybackContext.decode(value) ?: return false
    return context.encode() == value && safeQueueId(context.requestVideoId) &&
        context.providerSources.orEmpty().all { safeQueueId(it.videoId) }
}

fun catalogQueueMedia(type: String?, contentId: String?, videoId: String?, title: String?,
    season: Int? = null, episode: Int? = null, episodeTitle: String? = null, tvdb: String? = null): QueueMedia? {
    if (type.isNullOrBlank() || contentId.isNullOrBlank() || videoId.isNullOrBlank()) return null
    return runCatching {
        QueueMedia(type, contentId, videoId, title.orEmpty().take(512), season, episode, episodeTitle?.take(512), tvdb)
    }.getOrNull()
}
