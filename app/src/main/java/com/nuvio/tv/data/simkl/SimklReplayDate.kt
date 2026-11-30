package com.nuvio.tv.data.simkl

import com.nuvio.tv.core.tracking.TrackingMediaReference
import kotlinx.serialization.json.*

/** The date endpoint takes Simkl's episode numbers. Resolve the original library row first. */
internal fun SimklSyncSnapshot.canonicalReplayDateBody(media: TrackingMediaReference, at: Long): String? {
    val target = media.episode ?: return null
    val entry = entries.singleOrNull {
        !it.isRewatch && !it.isMovieEntry() && it.media?.toTrackingExternalIds()?.sharesIdentityWith(media.ids) == true
    } ?: return null
    val ids = entry.media?.toTrackingExternalIds()?.toSimklJsonObjectOrNull() ?: return null
    val row = entry.seasons.flatMap { season -> season.episodes.map { season.number to it } }.singleOrNull { (season, episode) ->
        if (target.tvdbId != null) episode.ids?.tvdbId == target.tvdbId else
            (season ?: 1) == (target.season ?: 1) && episode.number == target.number
    } ?: return null
    val number = row.second.number ?: return null
    val previous = row.second.watchedAt?.let(::parseSimklUtcEpochMs) ?: return null
    if (at <= previous) return null
    val episodes = buildJsonArray { add(buildJsonObject {
        put("number", number)
        put("watched_at", at.watchHistoryUtcIso())
    }) }
    val title = buildJsonObject {
        put("ids", ids)
        val season = row.first
        if (season == null) put("episodes", episodes) else put("seasons", buildJsonArray {
            add(buildJsonObject { put("number", season); put("episodes", episodes) })
        })
    }
    return buildJsonObject {
        put(if (entry.mediaType == SimklMediaType.ANIME) "anime" else "shows", buildJsonArray { add(title) })
    }.toString()
}

/** A 201 can report a refusal or a partial update. One request represents exactly one episode. */
internal fun SimklApiResponse.confirmedEpisodeDateEdit(): Boolean {
    if (status != 201) return false
    val response = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return false
    val updated = response["updated"] as? JsonObject ?: return false
    val missing = response["not_found"] as? JsonObject ?: return false
    return (updated["episodes"] as? JsonPrimitive)?.intOrNull == 1 &&
        (updated["statuses"] as? JsonArray)?.size == 1 &&
        (response["errors"] as? JsonArray)?.isEmpty() == true &&
        listOf("movies", "shows", "episodes").all { (missing[it] as? JsonArray)?.isEmpty() == true } &&
        missing.values.all { (it as? JsonArray)?.isEmpty() == true }
}
