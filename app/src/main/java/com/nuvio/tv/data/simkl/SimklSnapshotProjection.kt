package com.nuvio.tv.data.simkl

import com.nuvio.tv.core.tracking.selectPreferredTrackingNextUpSeeds
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem

internal class SimklSnapshotProjection private constructor(
    val library: SimklLibraryProjection,
    val watched: SimklWatchedProjection,
    val progress: List<WatchProgress>,
    val watchedMovieIds: Set<String>,
    val watchedShowEpisodes: Map<String, Set<Pair<Int, Int>>>,
    val showIdSiblings: Map<String, Set<String>>,
    private val recentNextUp: List<WatchProgress>,
    private val furthestNextUp: List<WatchProgress>,
    private val summaryByContent: Map<String, WatchProgress>,
    private val canonicalIdByAlias: Map<String, String>,
    private val watchedItemsByContent: Map<String, List<WatchedItem>>,
    private val watchedKeys: Set<SimklProjectionItemKey>,
    private val indexedEpisodes: Map<String, Set<Pair<Int, Int>>>,
    private val hiddenContentIds: Set<String>,
    private val watchedAnimeEpisodes: Map<String, Set<Int>>,
    private val membershipByContent: Map<SimklProjectionMembershipKey, SimklProjectionMembership>,
    private val baseWatchedMovieIds: Set<String> = emptySet(),
    internal val entryIndex: SimklEntryIndex = SimklEntryIndex(emptyList())
) {
    fun withUpdatedPlayback(newSnapshot: SimklSyncSnapshot): SimklSnapshotProjection {
        val index = entryIndex.takeIf { it.matchesEntries(newSnapshot.entries) }
        val newProgress = newSnapshot.toSimklProgressEntries(index)
        return SimklSnapshotProjection(
            library = library,
            watched = watched,
            progress = newProgress,
            watchedMovieIds = baseWatchedMovieIds,
            watchedShowEpisodes = watchedShowEpisodes,
            showIdSiblings = showIdSiblings,
            recentNextUp = recentNextUp,
            furthestNextUp = furthestNextUp,
            summaryByContent = summaryByContent,
            canonicalIdByAlias = canonicalIdByAlias,
            watchedItemsByContent = watchedItemsByContent,
            watchedKeys = watchedKeys,
            indexedEpisodes = indexedEpisodes,
            hiddenContentIds = hiddenContentIds,
            watchedAnimeEpisodes = watchedAnimeEpisodes,
            membershipByContent = membershipByContent,
            baseWatchedMovieIds = baseWatchedMovieIds,
            entryIndex = index ?: SimklEntryIndex(newSnapshot.entries)
        )
    }

    fun nextUp(preferFurthestEpisode: Boolean): List<WatchProgress> =
        if (preferFurthestEpisode) furthestNextUp else recentNextUp

    fun completedNextUpHistory(contentId: String): List<WatchProgress> {
        val key = contentId.simklLookupKey()
        val resolved = canonicalIdByAlias[key]?.simklLookupKey()
        return setOfNotNull(key, resolved).filterNot { it in hiddenContentIds }.flatMap { watchedItemsByContent[it].orEmpty() }
            .filter { (it.season ?: 0) > 0 && (it.episode ?: 0) > 0 }.distinct().map { it.toSimklCompletedProgress() }
    }

    fun episodeProgress(contentId: String): Map<Pair<Int, Int>, WatchProgress> {
        val key = contentId.simklLookupKey()
        val resolvedKey = canonicalIdByAlias[key]?.simklLookupKey()
        val matchKeys = setOfNotNull(key, resolvedKey)
        val completed = linkedMapOf<Pair<Int, Int>, WatchProgress>()
        matchKeys.forEach { matchKey ->
            watchedItemsByContent[matchKey].orEmpty().forEach { item ->
                completed[requireNotNull(item.season) to requireNotNull(item.episode)] =
                    item.toSimklCompletedProgress()
            }
            // Home and Details project this same dated marker into the selected order.
            summaryByContent[matchKey]?.let { marker ->
                completed[requireNotNull(marker.season) to requireNotNull(marker.episode)] = marker
            }
        }
        progress.filter { item ->
            item.contentId.simklLookupKey() in matchKeys && item.season != null && item.episode != null
        }.forEach { item ->
            val slot = requireNotNull(item.season) to requireNotNull(item.episode)
            val prior = completed[slot]
            if (prior == null || item.lastWatched > prior.lastWatched ||
                item.lastWatched == prior.lastWatched && prior.isCompleted()) completed[slot] = item
        }
        return completed
    }

    fun isWatched(
        contentId: String,
        videoId: String?,
        season: Int?,
        episode: Int?
    ): Boolean {
        // A pause beside an existing watch is a repeat viewing.
        fun recorded(key: String): Boolean = if (season != null && episode != null) {
            (season to episode) in indexedEpisodes[key].orEmpty()
        } else SimklProjectionItemKey(key, season, episode) in watchedKeys

        val direct = contentId.simklLookupKey()
        if (recorded(direct)) return true
        val resolved = canonicalIdByAlias[direct]?.simklLookupKey()
        if (resolved != null && resolved != direct && recorded(resolved)) return true
        if (videoId != null && episode != null && isWatchedByVideoId(videoId, episode)) return true
        // No watch was recorded here, so the item is unwatched. A provider playback row below the
        // history is only a resume position; it cannot make a watched item read as unwatched.
        return false
    }

    fun isHidden(contentId: String): Boolean = contentId.simklLookupKey() in hiddenContentIds

    fun isWatchedByVideoId(videoId: String, episode: Int): Boolean {
        val parsed = parseSimklProjectionVideoId(videoId) ?: return false
        return (parsed.episode ?: episode) in watchedAnimeEpisodes[parsed.lookupKey].orEmpty()
    }

    fun membershipKey(contentId: String, contentType: String): String? =
        membershipByContent[
            SimklProjectionMembershipKey(contentId.simklLookupKey(), contentType.simklLookupKey())
        ]?.listKey

    companion object {
        private val recentOrder = compareBy<WatchedItem>({ it.watchedAt }, { it.season }, { it.episode })
        private val episodeOrder = compareBy<WatchedItem>({ it.season }, { it.episode }, { it.watchedAt })
        val Empty = create(SimklSyncSnapshot())

        fun create(
            snapshot: SimklSyncSnapshot,
            existingEntryIndex: SimklEntryIndex? = null
        ): SimklSnapshotProjection {
            val entryIndex = existingEntryIndex
                ?.takeIf { it.matchesEntries(snapshot.entries) }
                ?: SimklEntryIndex(snapshot.entries)
            val library = snapshot.toSimklLibraryProjection()
            val watched = snapshot.toSimklWatchedProjection()
            val progress = snapshot.toSimklProgressEntries(entryIndex)
            val canonicalIdByAlias = linkedMapOf<String, String>()
            val siblings = linkedMapOf<String, MutableSet<String>>()
            val hiddenContentIds = linkedSetOf<String>()
            val membershipByContent = linkedMapOf<SimklProjectionMembershipKey, SimklProjectionMembership>()
            val watchedAnimeEpisodes = linkedMapOf<String, Set<Int>>()

            snapshot.entries.forEach { entry ->
                val media = entry.media ?: return@forEach
                val ids = media.simklTrackingContentIds()
                val canonicalId = media.canonicalContentId()
                ids.forEach { id ->
                    canonicalId?.let { canonicalIdByAlias.putIfAbsent(id.simklLookupKey(), it) }
                    siblings.getOrPut(id) { linkedSetOf() }.addAll(ids - id)
                }
                if (entry.status.hidesContinueWatching()) {
                    ids.mapTo(hiddenContentIds, String::simklLookupKey)
                }
                val listKey = entry.status?.let { status ->
                    simklLibraryStatusDefinitions.firstOrNull { definition -> definition.status == status }?.key
                }
                val membershipType = if (entry.mediaType == SimklMediaType.MOVIES) "movie" else "series"
                ids.forEach { id ->
                    membershipByContent.putIfAbsent(
                        SimklProjectionMembershipKey(id.simklLookupKey(), membershipType),
                        SimklProjectionMembership(listKey)
                    )
                }
                if (entry.mediaType == SimklMediaType.ANIME) {
                    val watchedEpisodes = entry.seasons.asSequence()
                        .flatMap { season -> season.episodes.asSequence() }
                        .filter { episode -> episode.watchedAt != null }
                        .mapNotNull(SimklEpisode::number)
                        .toSet()
                    SIMKL_PROJECTION_ANIME_IDS.forEach { prefix ->
                        media.ids.idValue(prefix)?.toLongOrNull()?.let { id ->
                            watchedAnimeEpisodes.putIfAbsent("$prefix:$id", watchedEpisodes)
                        }
                    }
                }
            }

            // Reuse the badge episode sets for isWatched. Only unnumbered receipts
            // need their own index. Keep exact provider IDs for public badge lookups.
            val watchedKeys = linkedSetOf<SimklProjectionItemKey>()
            val byShow = linkedMapOf<String, MutableSet<Pair<Int, Int>>>()
            val watchedItemsByContent = linkedMapOf<String, MutableList<WatchedItem>>()
            for (item in watched.items) {
                val key = item.contentId.simklLookupKey()
                val season = item.season
                val episode = item.episode
                if (season == null || episode == null) {
                    watchedKeys.add(SimklProjectionItemKey(key, season, episode))
                } else {
                    byShow.getOrPut(item.contentId) { linkedSetOf() }.add(season to episode)
                    watchedItemsByContent.getOrPut(key) { mutableListOf() }.add(item)
                }
            }
            val indexedEpisodes = mutableMapOf<String, Set<Pair<Int, Int>>>()
            for ((id, episodes) in byShow) {
                val key = id.simklLookupKey()
                indexedEpisodes[key] = indexedEpisodes[key]?.plus(episodes) ?: episodes
            }
            val summarySeeds = if (com.nuvio.tv.BuildConfig.FLAVOR == "mobile") snapshot.entries.asSequence()
                .mapNotNull { it.summaryNextUpSeed() }
                .filter { marker ->
                    val key = marker.contentId.simklLookupKey()
                    key !in hiddenContentIds && marker.lastWatched >
                        (watchedItemsByContent[key]?.maxOfOrNull { it.watchedAt } ?: Long.MIN_VALUE)
                }
                .groupBy { it.contentId.simklLookupKey() }
                .mapValues { (_, markers) -> markers.maxBy(WatchProgress::lastWatched) }
                else emptyMap()
            // All Simkl receipts have the same source rank. Only the newest (including
            // replay ties) and furthest can win. Avoid a WatchProgress and video ID per episode.
            val nextUpCandidates = buildList {
                for ((key, episodes) in watchedItemsByContent) {
                    if (key in hiddenContentIds) continue
                    val eligible = episodes.filter { it.season != 0 }
                    if (eligible.isEmpty()) continue
                    val recent = eligible.maxWith(recentOrder)
                    val furthest = eligible.maxWith(episodeOrder)
                    val replay = eligible.firstOrNull { it.confirmedProviderReplay && it.watchedAt == recent.watchedAt }
                    if (replay != null) add(replay.toSimklCompletedProgress())
                    if (recent !== replay) add(recent.toSimklCompletedProgress())
                    if (furthest !== recent && furthest !== replay) add(furthest.toSimklCompletedProgress())
                }
                addAll(summarySeeds.values)
            }

            val baseWatchedMovieIds = snapshot.simklBaseWatchedMovieIds()
            return SimklSnapshotProjection(
                library = library,
                watched = watched,
                progress = progress,
                watchedMovieIds = baseWatchedMovieIds,
                watchedShowEpisodes = byShow,
                showIdSiblings = siblings.mapValues { (_, ids) -> ids.toSet() },
                recentNextUp = com.nuvio.tv.core.tracking.applyRewatchRunPositions(
                    selectPreferredTrackingNextUpSeeds(nextUpCandidates, false), snapshot.rewatchRuns),
                furthestNextUp = com.nuvio.tv.core.tracking.applyRewatchRunPositions(
                    selectPreferredTrackingNextUpSeeds(nextUpCandidates, true), snapshot.rewatchRuns),
                summaryByContent = summarySeeds,
                canonicalIdByAlias = canonicalIdByAlias,
                watchedItemsByContent = watchedItemsByContent,
                watchedKeys = watchedKeys,
                indexedEpisodes = indexedEpisodes,
                hiddenContentIds = hiddenContentIds,
                watchedAnimeEpisodes = watchedAnimeEpisodes,
                membershipByContent = membershipByContent,
                baseWatchedMovieIds = baseWatchedMovieIds,
                entryIndex = entryIndex
            )
        }
    }
}

internal fun SimklSyncSnapshot.toSimklNextUpSeeds(
    preferFurthestEpisode: Boolean
): List<WatchProgress> = SimklSnapshotProjection.create(this).nextUp(preferFurthestEpisode)

private fun SimklSyncSnapshot.simklBaseWatchedMovieIds(): Set<String> {
    val watched = linkedSetOf<String>()
    entries.forEach { entry ->
        if (!entry.isMovieEntry()) return@forEach
        if (entry.lastWatchedAt == null && entry.status != SimklListStatus.COMPLETED) return@forEach
        val media = entry.media ?: return@forEach
        media.canonicalContentId()?.let(watched::add)
        media.ids.idValue("imdb")?.takeIf(String::isNotBlank)?.let(watched::add)
        media.ids.idValue("tmdb")?.takeIf(String::isNotBlank)?.let { watched.add("tmdb:$it") }
        media.ids.idValue("tvdb")?.takeIf(String::isNotBlank)?.let { watched.add("tvdb:$it") }
        if (entry.mediaType == SimklMediaType.ANIME) {
            media.ids.idValue("mal")?.takeIf(String::isNotBlank)?.let { watched.add("mal:$it") }
            media.ids.idValue("anidb")?.takeIf(String::isNotBlank)?.let { watched.add("anidb:$it") }
            media.ids.idValue("anilist")?.takeIf(String::isNotBlank)?.let { watched.add("anilist:$it") }
            media.ids.idValue("kitsu")?.takeIf(String::isNotBlank)?.let { watched.add("kitsu:$it") }
        }
    }
    return watched
}

private fun Set<String>.filterInProgressMovies(progress: List<WatchProgress>): Set<String> {
    val inProgress = progress.filter { item ->
        item.contentType == "movie" && item.progressPercentage > 0f && !item.isCompleted()
    }
    if (inProgress.isEmpty()) return this
    val result = this.toMutableSet()
    inProgress.forEach { item -> result.remove(item.contentId) }
    return result
}

internal fun SimklMedia.simklTrackingContentIds(): Set<String> = buildSet {
    canonicalContentId()?.let(::add)
    ids.idValue("imdb")?.let(::add)
    ids.idValue("tmdb")?.let { add("tmdb:$it") }
    ids.idValue("tvdb")?.let { add("tvdb:$it") }
    ids.idValue("mal")?.let { add("mal:$it") }
    ids.idValue("anidb")?.let { add("anidb:$it") }
    ids.idValue("anilist")?.let { add("anilist:$it") }
    ids.idValue("kitsu")?.let { add("kitsu:$it") }
    ids.simklIdValue()?.let { add("simkl:$it") }
}

internal fun WatchedItem.toSimklCompletedProgress(): WatchProgress = WatchProgress(
    confirmedProviderReplay = confirmedProviderReplay,
    tvdbEpisodeId = tvdbEpisodeId,
    contentId = contentId,
    contentType = contentType,
    name = title,
    poster = poster,
    backdrop = null,
    logo = null,
    videoId = if (season != null && episode != null) "$contentId:$season:$episode" else contentId,
    season = season,
    episode = episode,
    episodeTitle = null,
    position = 1L,
    duration = 1L,
    lastWatched = watchedAt,
    progressPercent = 100f,
    source = if (com.nuvio.tv.BuildConfig.FLAVOR == "mobile") WatchProgress.SOURCE_REMOTE_HISTORY
        else WatchProgress.SOURCE_SIMKL_PLAYBACK,
    trackingProviderId = trackingProviderId,
    trackingProviderItemId = trackingProviderItemId,
    trackingSourceUrl = trackingSourceUrl
)

private fun parseSimklProjectionVideoId(videoId: String): SimklProjectionVideoId? {
    val trimmed = videoId.trim()
    val prefix = trimmed.substringBefore(':').lowercase()
    if (prefix !in SIMKL_PROJECTION_ANIME_IDS) return null
    val remainder = trimmed.substringAfter(':', "")
    val id = remainder.substringBefore(':').toLongOrNull() ?: return null
    val episode = remainder.substringAfter(':', "").substringBefore(':').toIntOrNull()
    return SimklProjectionVideoId("$prefix:$id", episode)
}

private fun String.simklLookupKey(): String = trim().lowercase()

private data class SimklProjectionItemKey(
    val contentId: String,
    val season: Int?,
    val episode: Int?
)

private data class SimklProjectionMembershipKey(val contentId: String, val contentType: String)

private data class SimklProjectionMembership(val listKey: String?)

private data class SimklProjectionVideoId(val lookupKey: String, val episode: Int?)

private val SIMKL_PROJECTION_ANIME_IDS = setOf("mal", "anidb", "anilist", "kitsu")
