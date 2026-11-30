package com.nuvio.tv.data.simkl

import com.nuvio.tv.core.tracking.TrackingMediaReference
import kotlinx.serialization.json.*
import kotlinx.serialization.Serializable

@Serializable
data class SimklDatedReplay(
    val season: Int?, val episode: Int, val tvdbId: Long?, val watchedAt: Long,
    val playbackSeason: Int? = null, val playbackEpisode: Int? = null
)

internal data class SimklReplayDateEdit(val titleKey: String, val receipt: SimklDatedReplay, val body: String)

/** The date endpoint takes Simkl's episode numbers. Resolve the original library row first. */
internal fun SimklSyncSnapshot.canonicalReplayDateEdit(media: TrackingMediaReference, at: Long): SimklReplayDateEdit? {
    val target = media.episode ?: return null
    val entry = entries.singleOrNull { candidate ->
        val ids = candidate.media?.toTrackingExternalIds() ?: return@singleOrNull false
        !candidate.isRewatch && !candidate.isMovieEntry() &&
            (media.ids.simkl == null || ids.simkl == null || media.ids.simkl == ids.simkl) &&
            ids.sharesIdentityWith(media.ids) &&
            // Simkl can split an anime into titles with the same series-level IMDb ID.
            // Only a verified TVDB episode can disambiguate those titles.
            (target.tvdbId == null || candidate.seasons.any { season ->
                season.episodes.any { it.ids?.tvdbId == target.tvdbId }
            })
    } ?: return null
    val ids = entry.media?.toTrackingExternalIds()?.toSimklJsonObjectOrNull() ?: return null
    val row = entry.seasons.asSequence().flatMap { season ->
        season.episodes.asSequence().map { season.number to it }
    }.singleOrNull { (season, episode) ->
        if (target.tvdbId != null) episode.ids?.tvdbId == target.tvdbId else
            (season ?: 1) == (target.season ?: 1) && episode.number == target.number
    } ?: return null
    val number = row.second.number ?: return null
    val previous = row.second.watchedAt?.let(::parseSimklUtcEpochMs) ?: return null
    // Simkl stores second precision and acknowledges an unchanged date as updated.
    val canonicalTime = at / 1_000 * 1_000
    if (canonicalTime <= previous) return null
    val episodes = buildJsonArray { add(buildJsonObject {
        put("number", number)
        put("watched_at", canonicalTime.watchHistoryUtcIso())
    }) }
    val title = buildJsonObject {
        put("ids", ids)
        val season = row.first
        if (season == null) put("episodes", episodes) else put("seasons", buildJsonArray {
            add(buildJsonObject { put("number", season); put("episodes", episodes) })
        })
    }
    val body = buildJsonObject {
        put(if (entry.mediaType == SimklMediaType.ANIME) "anime" else "shows", buildJsonArray { add(title) })
    }.toString()
    val flatAnime = row.first == null && entry.mediaType == SimklMediaType.ANIME
    return SimklReplayDateEdit(entry.stableKey() ?: return null,
        SimklDatedReplay(row.first, number, row.second.ids?.tvdbId, canonicalTime,
            if (flatAnime) target.season ?: 1 else null, if (flatAnime) target.number else null), body)
}

/** A 201 can report a refusal or a partial update. One request represents exactly one episode. */
internal fun SimklApiResponse.confirmedEpisodeDateEdit(requestBody: String): Boolean {
    if (status != 201) return false
    val response = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return false
    val updated = response["updated"] as? JsonObject ?: return false
    val missing = response["not_found"] as? JsonObject ?: return false
    val status = (updated["statuses"] as? JsonArray)?.singleOrNull() as? JsonObject ?: return false
    val echoedIds = (status["request"] as? JsonObject)?.get("ids") as? JsonObject ?: return false
    val sent = runCatching { Json.parseToJsonElement(requestBody).jsonObject }.getOrNull() ?: return false
    val titles = (sent["shows"] ?: sent["anime"]) as? JsonArray ?: return false
    val sentIds = (titles.singleOrNull() as? JsonObject)?.get("ids") as? JsonObject ?: return false
    val shared = sentIds.keys.intersect(echoedIds.keys) - "type"
    if (shared.isEmpty() || shared.any { key ->
            val id = (sentIds[key] as? JsonPrimitive)?.contentOrNull
            id.isNullOrBlank() || id != (echoedIds[key] as? JsonPrimitive)?.contentOrNull
        }) return false
    return (updated["episodes"] as? JsonPrimitive)?.intOrNull == 1 &&
        (response["errors"] as? JsonArray)?.isEmpty() == true &&
        listOf("movies", "shows", "episodes").all { (missing[it] as? JsonArray)?.isEmpty() == true } &&
        missing.values.all { (it as? JsonArray)?.isEmpty() == true }
}
