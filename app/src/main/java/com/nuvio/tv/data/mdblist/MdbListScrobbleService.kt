package com.nuvio.tv.data.mdblist

import com.nuvio.tv.core.tracking.TrackingScrobbleAction
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import com.nuvio.tv.BuildConfig
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MdbListScrobbleService @Inject constructor(
    private val api: MdbListApiClient,
    private val sync: MdbListSyncRepository
) {
    suspend fun clearDatedEpisodePause(scope: MdbListAuthScope, media: com.nuvio.tv.core.tracking.TrackingMediaReference,
        event: com.nuvio.tv.core.tracking.TrackingWatchEvent): Boolean {
        val episode = requireNotNull(media.episode)
        val contentId = requireNotNull(media.catalog).contentId
        val rows = decodeMdbListPlayback(api.get("/sync/playback", scope = scope).body)
        val matching = rows.filter { it.type == MdbListItemType.EPISODE && contentId in it.media.ids.aliases() &&
            (if (episode.tmdbId != null && it.episodeTmdbId != null) it.episodeTmdbId == episode.tmdbId
             else if (episode.tvdbId != null && it.episodeTvdbId != null) it.episodeTvdbId == episode.tvdbId
             else !episode.usesTvdbSeasonMapping && it.season == episode.season && it.episode == episode.number) &&
            event.contains(mdbListTimestamp(it.updatedAt)) }
        if (matching.isEmpty()) return false
        val row = matching.single()
        val target = MdbListMutationTarget(row.type, row.media, row.season, row.episode)
        check(rows.count(target::matches) == 1)
        sync.write(scope, setOf(MdbListSyncBucket.PLAYBACK)) { snapshot ->
            val body = mdbListResponseElement(api.post("/scrobble/clear", "{\"id\":${requireNotNull(row.id)}}", scope).body).objectValue()
            check(body.text("action") == "clear" && body.flag("deleted") != null)
            snapshot.copy(playback = snapshot.playback.filterNot(target::matches)) to Unit
        }
        return true
    }

    /** True only when the receipt confirms a watch, so a later stop may complete a server pause. */
    suspend fun scrobble(
        scope: MdbListAuthScope,
        action: TrackingScrobbleAction,
        event: TrackingScrobbleEvent,
        completionThresholdPercent: Int = MdbListProgressProjection.COMPLETION_PERCENT.toInt()
    ): Boolean {
        if (!event.progressPercent.isFinite() || event.media.ids.toMdbListIds() == null) return false
        return sync.write(scope, setOf(MdbListSyncBucket.WATCHED, MdbListSyncBucket.PLAYBACK)) { snapshot ->
            val projection = sync.currentProjection().takeIf { it !== MdbListProgressProjection.Empty }
            val target = snapshot.mutationTarget(event.media, projection) ?: return@write snapshot to false
            if (target.type == MdbListItemType.SHOW || !target.scrobbleCoordinatesResolved) return@write snapshot to false
            val body = JsonObject(target.scrobbleBody(event.progressPercent.coerceIn(0.0, 100.0)) + mapOf(
                "app_name" to JsonPrimitive("Nuvio ReSeq"),
                "app_version" to JsonPrimitive(BuildConfig.VERSION_NAME)
            ))
            val response = api.post(
                "/v2/scrobble/${action.wireValue}",
                body.toString(),
                scope,
                query = mapOf(MDBLIST_MIN_PROGRESS_QUERY_KEY to completionThresholdPercent.toString())
            )
            val receipt = decodeMdbListScrobbleReceipt(
                response, target, action, System.currentTimeMillis(), completionThresholdPercent.toFloat()
            )
            snapshot.applyScrobble(receipt, projection?.mediaIndex) to receipt.isWatched
        }
    }

    suspend fun clearEpisodePause(scope: MdbListAuthScope, contentId: String, season: Int, episode: Int,
                                 identity: com.nuvio.tv.core.tracking.TrackingEpisode,
                                 guard: com.nuvio.tv.core.tracking.EpisodePauseGuard? = null) {
        fun matchesPause(row: MdbListPlayback) =
            row.type == MdbListItemType.EPISODE && contentId in row.media.ids.aliases() &&
            guard?.accepts(mdbListTimestamp(row.updatedAt), row.progress) != false &&
            when {
                identity.tmdbId != null && row.episodeTmdbId != null -> row.episodeTmdbId == identity.tmdbId
                identity.tvdbId != null && row.episodeTvdbId != null -> row.episodeTvdbId == identity.tvdbId
                else -> !identity.usesTvdbSeasonMapping && row.season == season && row.episode == episode
            }
        sync.write(scope, setOf(MdbListSyncBucket.PLAYBACK)) { snapshot ->
            val rows = decodeMdbListPlayback(api.get("/sync/playback", scope = scope).body)
            val matches = rows.filter(::matchesPause)
            val liveIds = rows.mapTo(hashSetOf()) { it.id }
            val sessionId = if (matches.isEmpty()) null else requireNotNull(matches.single().id)
            check(snapshot.playback.none { matchesPause(it) && it.id in liveIds && it.id != sessionId })
            if (sessionId != null) {
                try {
                    val response = api.post("/scrobble/clear", "{\"id\":$sessionId}", scope)
                    val body = mdbListResponseElement(response.body).objectValue()
                    check(body.text("action") == "clear" && body.flag("deleted") != null)
                } catch (error: MdbListApiException) {
                    if (error.status != 404) throw error
                }
            }
            val remaining = snapshot.playback.filterNot { cached ->
                matchesPause(cached) && (cached.id == sessionId || cached.id !in liveIds)
            }
            snapshot.copy(playback = remaining) to Unit
        }
    }

    suspend fun clear(scope: MdbListAuthScope, contentId: String, season: Int?, episode: Int?) {
        sync.ensureLoaded()
        val sessions = sync.currentSnapshot()?.playback.orEmpty().filter { session ->
            contentId in session.media.ids.aliases() &&
                (season == null || episode == null || session.season == season && session.episode == episode)
        }
        for (session in sessions) {
            sync.write(scope, setOf(MdbListSyncBucket.PLAYBACK)) { snapshot ->
                val target = MdbListMutationTarget(session.type, session.media, session.season, session.episode)
                try {
                    val response = api.post("/scrobble/clear", target.scrobbleBody().toString(), scope)
                    val body = mdbListResponseElement(response.body).objectValue()
                    if (body.text("action") != "clear" || body.flag("deleted") == null) throw MdbListDecodingException()
                } catch (error: MdbListApiException) {
                    if (error.status != 404) throw error
                }
                snapshot.copy(playback = snapshot.playback.filterNot(target::matches)) to Unit
            }
        }
    }
}

internal const val MDBLIST_MIN_PROGRESS_QUERY_KEY = "min_progress"
