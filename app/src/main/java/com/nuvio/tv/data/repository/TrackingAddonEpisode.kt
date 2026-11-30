package com.nuvio.tv.data.repository

import com.nuvio.tv.data.tvdb.activeProgressPart
import com.nuvio.tv.data.tvdb.progressWeights
import com.nuvio.tv.data.tvdb.projectTvdbFraction
import com.nuvio.tv.domain.model.TvdbPlaybackContext
import kotlin.math.roundToLong

internal data class TrackingAddonPosition(val videoId: String, val positionMs: Long, val durationMs: Long)

/** Project onto the verified provider video timeline. Alternate TVDB display numbers are never provider IDs. */
internal fun trackingAddonPosition(
    originalVideoId: String, positionMs: Long, durationMs: Long, context: TvdbPlaybackContext?
): TrackingAddonPosition? {
    if (context == null) return TrackingAddonPosition(originalVideoId, positionMs, durationMs)
    if (durationMs <= 0 || !context.permitsTracking(durationMs) || context.episodeIds.isEmpty()) return null
    val fraction = (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0)
    val weights = context.progressWeights()
    val active = context.activeProgressPart(fraction * 100, weights) ?: return null
    val ref = context.providerSources.orEmpty().filter { active in it.episodeIds && it.videoId.isNotBlank() }
        .distinctBy { it.videoId to it.episodeIds }.singleOrNull() ?: return null
    val progress = projectTvdbFraction(context.episodeIds, ref.episodeIds, weights, fraction) ?: return null
    val sourceWeight = context.episodeIds.sumOf { weights.getValue(it) }
    val targetWeight = ref.episodeIds.sumOf { weights.getValue(it) }
    val runtime = (durationMs * targetWeight / sourceWeight).roundToLong().coerceAtLeast(1L)
    return TrackingAddonPosition(ref.videoId, (runtime * progress).roundToLong().coerceIn(0L, runtime), runtime)
}
