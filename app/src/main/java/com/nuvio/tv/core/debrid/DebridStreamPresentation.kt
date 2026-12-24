package com.nuvio.tv.core.debrid

import com.nuvio.tv.core.streams.CompiledStreamBadgeFilter
import com.nuvio.tv.core.streams.StreamBadgeMatcher
import com.nuvio.tv.core.streams.StreamBadgeRules
import com.nuvio.tv.data.local.StreamBadgeSettingsDataStore
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.StreamDebridCacheStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DebridStreamPresentation @Inject constructor(
    private val dataStore: DebridSettingsDataStore,
    private val streamBadgeSettingsDataStore: StreamBadgeSettingsDataStore,
    private val formatter: DebridStreamFormatter
) {
    private val badgeFilterCache = AtomicReference<Pair<StreamBadgeRules, List<CompiledStreamBadgeFilter>>?>()

    suspend fun apply(
        groups: List<AddonStreams>,
        includeBadgeMatches: Boolean = true
    ): List<AddonStreams> {
        return withContext(Dispatchers.Default) {
            apply(
                groups = groups,
                settings = dataStore.settings.first(),
                streamBadgeRules = streamBadgeSettingsDataStore.settings.first().rules,
                includeBadgeMatches = includeBadgeMatches
            )
        }
    }

    fun apply(
        groups: List<AddonStreams>,
        settings: DebridSettings,
        streamBadgeRules: StreamBadgeRules = StreamBadgeRules(),
        includeBadgeMatches: Boolean = true
    ): List<AddonStreams> {
        if (!settings.canResolvePlayableLinks) return groups
        val badgeFilters by lazy {
            if (includeBadgeMatches) getBadgeFilters(streamBadgeRules) else emptyList()
        }
        val priority = settings.activeResolverServices.map { it.provider.id }
        return groups.map { group ->
            val visibleStreams = group.streams
                .filterNot { it.isDirectDebrid() && DebridProviders.byId(it.clientResolve?.service)?.id !in priority }
                .filterNot { stream -> stream.isUncachedDebridStream() }
            val debridStreams = visibleStreams.filter { stream -> stream.isManagedDebridStream() }
                .let { if (priority.size > 1) it.mergeProviderHits(priority) else it }
                .map { it.withOriginalText() }
            if (debridStreams.isEmpty()) return@map group.copy(streams = visibleStreams)

            val presentedDebridStreams = DirectDebridStreamFilter.applyPreferencesWithFacts(debridStreams, settings)
                .map { (stream, facts) -> formatter.format(stream, settings, badgeFilters, facts) }
            val passthroughStreams = visibleStreams.filterNot { stream -> stream.isManagedDebridStream() }

            group.copy(streams = presentedDebridStreams + passthroughStreams)
        }
    }

    private fun getBadgeFilters(rules: StreamBadgeRules): List<CompiledStreamBadgeFilter> {
        val cached = badgeFilterCache.get()
        if (cached?.first == rules) return cached.second
        val compiled = StreamBadgeMatcher.compile(rules)
        badgeFilterCache.set(rules to compiled)
        return compiled
    }

    private fun Stream.isManagedDebridStream(): Boolean {
        val status = debridCacheStatus
        return isDirectDebrid() || (
            needsLocalDebridResolve() &&
                status != null &&
                DebridProviders.byId(status.providerId)?.supports(DebridProviderCapability.LocalTorrentCacheCheck) == true &&
                status.state != StreamDebridCacheState.CHECKING
            )
    }

    private fun Stream.isUncachedDebridStream(): Boolean =
        needsLocalDebridResolve() &&
            DebridProviders.byId(debridCacheStatus?.providerId)?.supports(DebridProviderCapability.LocalTorrentCacheCheck) == true &&
            debridCacheStatus?.state == StreamDebridCacheState.NOT_CACHED

    /** Keep the first position for each release. A season pack may have several distinct files. */
    private fun List<Stream>.mergeProviderHits(priority: List<String>): List<Stream> {
        val rows = mutableListOf<Stream>()
        val positions = mutableMapOf<Pair<String, Int?>, Int>()
        for (stream in this) {
            val hash = stream.getEffectiveInfoHash()?.trim()?.lowercase()
            val position = if (hash.isNullOrEmpty() || stream.getStreamUrl() != null) null
                else positions.putIfAbsent(hash to stream.getEffectiveFileIdx(), rows.size)
            if (position == null) {
                rows += stream
                continue
            }
            val previous = rows[position]
            val hits = listOf(previous, stream)
            val provider = priority.firstOrNull { id -> hits.any { it.cacheStateFor(id) == StreamDebridCacheState.CACHED } }
                ?: continue
            val best = hits.first { it.cacheStateFor(provider) == StreamDebridCacheState.CACHED }
            val status = best.debridCacheStatus ?: StreamDebridCacheStatus(
                provider, DebridProviders.displayName(provider), StreamDebridCacheState.CACHED
            )
            val states = priority.mapNotNull { id ->
                val candidates = hits.mapNotNull { it.cacheStateFor(id) }
                val state = candidates.firstOrNull { it == StreamDebridCacheState.CACHED } ?: candidates.firstOrNull()
                state?.let { id to it }
            }.toMap()
            rows[position] = best.copy(debridCacheStatus = status.copy(providerStates = states))
        }
        return rows
    }
}
