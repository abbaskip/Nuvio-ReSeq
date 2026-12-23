package com.nuvio.tv.data.repository

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.cache.LookupDisk
import com.nuvio.tv.data.cache.lookup
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.repository.MetaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Episode lists as the installed addons number them, for remapping episodes between the addon's
 * numbering and a tracking provider's own numbering.
 */
@Singleton
class AddonEpisodeListService @Inject constructor(
    @com.nuvio.tv.core.di.ProviderMetadata private val metaRepository: MetaRepository,
    private val profiles: com.nuvio.tv.core.profile.ProfileManager,
    private val addons: AddonRepository,
    disk: LookupDisk
) {
    private val cacheMutex = Mutex()
    // Keep only a few hundred episode descriptors hot. Reuse larger lists from the
    // existing bounded metadata cache without persisting full Meta or stream URLs.
    private val episodesCache = disk.lookup<List<EpisodeMappingEntry>>("addon.episodes.v1", 512, 300_000L) { it.size }
    private val publicVideoId = Regex("[A-Za-z0-9:._-]{1,160}")

    private suspend fun providerKey(): String? {
        val enabled = addons.getInstalledAddons().firstOrNull()?.filter { it.enabled }.orEmpty()
        if (enabled.isEmpty()) return null
        // Addon order, language and configuration can change episode numbering.
        return enabled.joinToString("\n") { "${it.baseUrl}|${it.version}|${it.configVersion}|${it.manifestLanguage}" }
            .encodeUtf8().sha256().hex()
    }

    // In-flight dedup: prevents multiple concurrent coroutines from fetching
    // the same show's addon episodes simultaneously.
    private val episodesInFlight = mutableMapOf<String, CompletableDeferred<List<EpisodeMappingEntry>>>()

    /**
     * Pre-fetches addon episode data for [contentIds] so that later lookups hit the cache.
     * Limits concurrency to [concurrency].
     */
    internal suspend fun prefetch(
        contentIds: List<String>,
        concurrency: Int = 2
    ) {
        val unique = contentIds.distinct()
        if (unique.isEmpty()) return
        val workers = minOf(concurrency.coerceIn(1, 2), unique.size)
        supervisorScope {
            repeat(workers) { worker ->
                launch {
                    for (index in worker until unique.size step workers) {
                        try {
                            episodes(unique[index], "series")
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // The mapping phase can retry a failed prefetch.
                        }
                    }
                }
            }
        }
    }

    internal suspend fun episodes(
        contentId: String,
        contentType: String
    ): List<EpisodeMappingEntry> {
        val profile = profiles.activeProfileId.value
        val providers = providerKey()
        val cacheKey = "$profile|$providers|${contentType.trim().lowercase()}|${contentId.trim()}"
        if (profiles.activeProfileId.value != profile) return emptyList()
        episodesCache.peek(cacheKey)?.let { return it }

        val deferred = CompletableDeferred<List<EpisodeMappingEntry>>()
        val active = cacheMutex.withLock { episodesInFlight.getOrPut(cacheKey) { deferred } }
        if (active !== deferred) {
            val result = active.await()
            return result.takeIf { profiles.activeProfileId.value == profile }.orEmpty()
        }

        return try {
            episodesCache.load(cacheKey)?.let { cached ->
                val current = cached.takeIf { profiles.activeProfileId.value == profile && providers == providerKey() }.orEmpty()
                deferred.complete(current)
                return current
            }
            val meta = fetchSeriesMeta(contentId, contentType)
            val episodes = meta?.takeIf { profiles.activeProfileId.value == profile }?.videos?.toEpisodeMappingEntries().orEmpty()
            if (episodes.isNotEmpty() && providers != null && episodes.size <= 4096 &&
                episodes.all { it.videoId?.matches(publicVideoId) != false && (it.title?.length ?: 0) <= 256 } &&
                providers == providerKey()) {
                episodesCache.save(cacheKey, episodes)
            }
            deferred.complete(episodes)
            episodes
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        } finally {
            // Release waiters even if the provider fails with a non-Exception throwable.
            deferred.complete(emptyList())
            withContext(NonCancellable) { cacheMutex.withLock { episodesInFlight.remove(cacheKey) } }
        }
    }

    private suspend fun fetchSeriesMeta(contentId: String, contentType: String): Meta? {
        val typeCandidates = buildList {
            val normalized = contentType.lowercase()
            if (normalized.isNotBlank()) add(normalized)
            if (normalized in listOf("series", "tv")) {
                add("series")
                add("tv")
            }
        }.distinct()
        if (typeCandidates.isEmpty()) return null

        val idCandidates = buildList {
            add(contentId)
            if (contentId.startsWith("tmdb:")) add(contentId.substringAfter(':'))
            if (contentId.startsWith("trakt:")) add(contentId.substringAfter(':'))
        }.distinct()

        for (type in typeCandidates) {
            for (candidateId in idCandidates) {
                val result = try {
                    withTimeoutOrNull(8000) {
                        metaRepository.getMetaFromAllAddons(type = type, id = candidateId)
                            .dropWhile { it is NetworkResult.Loading }
                            .firstOrNull()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } ?: continue
                val meta = (result as? NetworkResult.Success)?.data ?: continue
                if (meta.videos.any { it.season != null && it.episode != null }) {
                    return meta
                }
            }
        }
        return null
    }

    private fun List<Video>.toEpisodeMappingEntries(): List<EpisodeMappingEntry> {
        return asSequence()
            .mapNotNull { video ->
                val season = video.season ?: return@mapNotNull null
                val episode = video.episode ?: return@mapNotNull null
                if (season <= 0) return@mapNotNull null
                EpisodeMappingEntry(
                    season = season,
                    episode = episode,
                    title = video.title,
                    videoId = video.id.takeIf { it.isNotBlank() }
                )
            }
            .distinctBy { it.videoId ?: "${it.season}:${it.episode}" }
            .sortedWith(compareBy(EpisodeMappingEntry::season, EpisodeMappingEntry::episode))
            .toList()
    }
}
