package com.nuvio.tv.core.tracking

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

enum class ExternalMode(val label: String) {
    REPORT("Track on this TV"), IMPORT("Already synced elsewhere"), OFF("Off")
}

/** Scope one viewing only. Normal playback and imported history never inherit this selection. */
internal class ExternalDestinations(
    val reports: Set<TrackingProviderId>,
    val valid: suspend (TrackingProviderId) -> Boolean,
    val result: (TrackingProviderId, Boolean) -> Unit
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ExternalDestinations>
}

internal data class ExternalTitle(val id: String, val season: Int?, val episode: Int?) {
    val videoId get() = if (season == null) id else "$id:$season:$episode"
}

internal fun verifiedExternalTitle(mediaId: String?, label: String, duration: Long, ad: Boolean,
    intendedVideo: String?, videoService: Boolean): ExternalTitle? {
    if (!videoService || ad || label.isBlank() || duration < 300_000 ||
        Regex("""(?i)\b(trailer|preview|advertisement|teaser|live|music video|recap)\b""").containsMatchIn(label)) return null
    // Never infer an episode from a series id, free text, artwork or the launch request alone.
    val raw = mediaId ?: return null
    val prefix = raw.substringBefore(':')
    val value = if (prefix in setOf("movie", "series", "episode", "imdb")) raw.substringAfter(':') else raw
    val parts = Regex("""(tt[0-9]{7,10})(?::([0-9]{1,3}):([1-9][0-9]{0,4}))?""")
        .matchEntire(value)?.groupValues ?: return null
    val title = ExternalTitle(parts[1], parts[2].toIntOrNull(), parts[3].toIntOrNull())
    if (prefix == "movie" && title.episode != null) return null
    if (prefix in setOf("episode","series") && title.episode == null) return null
    if (intendedVideo != null && title.videoId != intendedVideo) return null
    return title
}

// Only for a recent Sources launch in the same app and profile. Provider IDs are
// often opaque. Never use a series name alone or override a conflicting IMDb ID.
private val episodeTag = Regex("""(?i)\bS(?:eason)?\s*0*(\d{1,3})[\s,:.\-]*E(?:pisode|p)?\s*0*(\d{1,5})\b""")
private val imdbToken = Regex("""(?i)tt\d{7,}""")

internal fun launchedExternalTitle(
    videoId: String, name: String, mediaId: String?, label: String, duration: Long, ad: Boolean
): ExternalTitle? {
    if (name.isBlank() || imdbToken.containsMatchIn(mediaId.orEmpty())) return null
    val id = verifiedExternalTitle(videoId, label, duration, ad, null, true) ?: return null
    val title = name.trim()
    val parts = label.split(" · ").map { it.trim() }
    if (id.episode == null) {
        return id.takeIf { parts.first().equals(title, true) && !episodeTag.containsMatchIn(label) }
    }
    val tag = episodeTag.findAll(label).singleOrNull() ?: return null
    if (tag.groupValues[1].toIntOrNull() != id.season || tag.groupValues[2].toIntOrNull() != id.episode) return null
    val show = label.take(tag.range.first).trimEnd(' ', '·', '-', '–', ':', '|')
    return id.takeIf { show.equals(title, true) || parts.last().equals(title, true) }
}

/** Only uninterrupted, observed progression may cross the watched threshold. */
internal class ViewingClock {
    private var last = -1L
    private var time = 0L
    private var running = false
    private var observed = 0L
    fun interrupt() {
        running = false
        observed = 0L
    }

    fun advance(position: Long, duration: Long, playing: Boolean, at: Long, threshold: Double): Boolean {
        val delta = position - last
        val elapsed = at - time
        val continuous = running && last >= 0 && elapsed in 1..15_000 && delta in 1..(elapsed * 2 + 500)
        val boundary = duration * threshold / 100.0
        observed = if (continuous) observed + delta else 0L
        val complete = continuous && observed >= 30_000 && last < boundary && position >= boundary
        last = position
        time = at
        running = playing
        return complete
    }
}
