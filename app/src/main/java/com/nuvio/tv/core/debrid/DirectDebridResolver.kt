package com.nuvio.tv.core.debrid

import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.StreamDebridCacheStatus
import kotlinx.coroutines.CancellationException
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamClientResolve
import com.nuvio.tv.domain.model.StreamDebridCacheState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DirectDebridResolver @Inject constructor(
    private val dataStore: DebridSettingsDataStore,
    private val torboxResolver: TorboxDirectDebridResolver,
    private val realDebridResolver: RealDebridDirectDebridResolver,
    private val premiumizeResolver: PremiumizeDirectDebridResolver,
    private val localDebridService: LocalDebridService,
    private val formatter: DebridStreamFormatter = DebridStreamFormatter(DebridStreamTemplateEngine())
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val resolvedCache = mutableMapOf<String, CachedDirectDebridResolve>()
    private val inFlightResolves = mutableMapOf<String, Deferred<DirectDebridResolveResult>>()

    /** [forceRefresh] drops the in-memory resolved link first, so a new one is requested from the provider. */
    suspend fun resolve(
        stream: Stream,
        season: Int?,
        episode: Int?,
        forceRefresh: Boolean = false
    ): DirectDebridResolveResult {
        val accounts = stream.resolveAccounts(dataStore.settings.first())
        if (accounts.isEmpty()) return DirectDebridResolveResult.Stale
        val cacheKey = stream.directDebridResolveCacheKey(season, episode, accounts)
        if (cacheKey == null) {
            return resolveUncached(stream, season, episode, accounts)
        }
        if (forceRefresh) {
            mutex.withLock { resolvedCache.remove(cacheKey) }
        }
        getCachedResult(cacheKey)?.let {
            return it
        }

        var ownsResolve = false
        val newResolve = scope.async(start = CoroutineStart.LAZY) {
            resolveUncached(stream, season, episode, accounts)
        }
        val activeResolve = mutex.withLock {
            getCachedResultLocked(cacheKey)?.let { cached ->
                return@withLock null to cached
            }
            val existing = inFlightResolves[cacheKey]
            if (existing != null) {
                existing to null
            } else {
                inFlightResolves[cacheKey] = newResolve
                ownsResolve = true
                newResolve to null
            }
        }
        activeResolve.second?.let {
            newResolve.cancel()
            return it
        }
        val deferred = activeResolve.first ?: return DirectDebridResolveResult.Error
        if (!ownsResolve) newResolve.cancel()
        if (ownsResolve) deferred.start()

        return try {
            val result = deferred.await()
            if (ownsResolve && result is DirectDebridResolveResult.Success) {
                mutex.withLock {
                    resolvedCache[cacheKey] = CachedDirectDebridResolve(
                        result = result,
                        cachedAtMs = System.currentTimeMillis()
                    )
                }
            }
            result
        } finally {
            if (ownsResolve) {
                mutex.withLock {
                    if (inFlightResolves[cacheKey] === deferred) {
                        inFlightResolves.remove(cacheKey)
                    }
                }
            }
        }
    }

    suspend fun cachedPlayableStream(stream: Stream, season: Int?, episode: Int?): Stream? {
        val accounts = stream.resolveAccounts(dataStore.settings.first())
        if (accounts.isEmpty()) return null
        val cacheKey = stream.directDebridResolveCacheKey(season, episode, accounts) ?: return null
        return getCachedResult(cacheKey)?.let { result -> resolvedStream(stream, result) }
    }

    suspend fun resolveToPlayableStream(
        stream: Stream,
        season: Int?,
        episode: Int?,
        forceRefresh: Boolean = false
    ): DirectDebridPlayableResult {
        if (!shouldResolveToPlayableStream(stream)) {
            return DirectDebridPlayableResult.Success(stream)
        }
        return when (val result = resolve(stream, season, episode, forceRefresh)) {
            is DirectDebridResolveResult.Success -> DirectDebridPlayableResult.Success(resolvedStream(stream, result))
            DirectDebridResolveResult.MissingApiKey -> DirectDebridPlayableResult.MissingApiKey
            DirectDebridResolveResult.NotCached -> DirectDebridPlayableResult.NotCached
            DirectDebridResolveResult.Stale -> DirectDebridPlayableResult.Stale
            DirectDebridResolveResult.Error -> DirectDebridPlayableResult.Error
        }
    }

    suspend fun shouldResolveToPlayableStream(stream: Stream): Boolean =
        stream.resolveAccounts(dataStore.settings.first()).isNotEmpty()

    private fun Stream.resolveAccounts(settings: DebridSettings): List<DebridServiceCredential> {
        if (!settings.enabled || getStreamUrl() != null) return emptyList()
        val accounts = settings.activeResolverServices
        if (needsLocalDebridResolve()) return accounts.filter {
            it.provider.supports(DebridProviderCapability.LocalTorrentResolve)
        }
        val service = DebridProviders.byId(clientResolve?.service)?.id
        if (!isDirectDebrid() || accounts.none { it.provider.id == service }) return emptyList()
        return accounts.filter { it.provider.id == service || !getEffectiveInfoHash().isNullOrBlank() }
    }

    private suspend fun getCachedResult(cacheKey: String): DirectDebridResolveResult.Success? =
        mutex.withLock { getCachedResultLocked(cacheKey) }

    private fun getCachedResultLocked(cacheKey: String): DirectDebridResolveResult.Success? {
        val cached = resolvedCache[cacheKey] ?: return null
        val age = System.currentTimeMillis() - cached.cachedAtMs
        return if (age in 0..DIRECT_DEBRID_RESOLVE_CACHE_TTL_MS) {
            cached.result
        } else {
            resolvedCache.remove(cacheKey)
            null
        }
    }

    private suspend fun resolveUncached(
        stream: Stream,
        season: Int?,
        episode: Int?,
        accounts: List<DebridServiceCredential>
    ): DirectDebridResolveResult {
        val hash = stream.getEffectiveInfoHash()?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val direct = stream.isDirectDebrid()
        val states = accounts.associate { it.provider.id to stream.cacheStateFor(it.provider.id) }
        val confirmed = accounts.filter { states[it.provider.id] == StreamDebridCacheState.CACHED }
        val unverified = accounts.filter { states[it.provider.id] != StreamDebridCacheState.NOT_CACHED && it !in confirmed }
        var failure: DirectDebridResolveResult = DirectDebridResolveResult.NotCached

        suspend fun attempt(account: DebridServiceCredential, cached: Boolean): DirectDebridResolveResult.Success? {
            // Do not start another request if the user switched accounts while the first was resolving.
            if (account !in stream.resolveAccounts(dataStore.settings.first())) return null
            val id = account.provider.id
            val source = if (direct) {
                val original = requireNotNull(stream.clientResolve)
                if (original.service.equals(id, true)) stream else {
                    // Only the content identity and file selection cross providers.
                    stream.copy(clientResolve = original.copy(service = id, serviceExtension = null,
                        serviceIndex = null, infoHash = hash, magnetUri = null, sources = null, isCached = cached))
                }
            } else {
                val magnet = DebridMagnetBuilder.fromStream(stream)
                if (magnet == null) {
                    failure = DirectDebridResolveResult.Stale
                    return null
                }
                stream.copy(clientResolve = StreamClientResolve(
                    type = "torrent", infoHash = hash, fileIdx = stream.getEffectiveFileIdx(),
                    magnetUri = magnet, sources = stream.sources, torrentName = null,
                    filename = stream.behaviorHints?.filename, mediaType = null, mediaId = null,
                    mediaOnlyId = null, title = stream.title ?: stream.name, season = season, episode = episode,
                    service = id, serviceIndex = null, serviceExtension = null, isCached = cached
                ))
            }
            val result = try {
                when (id) {
                    DebridProviders.TORBOX_ID -> torboxResolver.resolve(source, season, episode)
                    DebridProviders.PREMIUMIZE_ID -> premiumizeResolver.resolve(source, season, episode)
                    DebridProviders.REAL_DEBRID_ID -> realDebridResolver.resolve(source, season, episode)
                    else -> DirectDebridResolveResult.Error
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                DirectDebridResolveResult.Error
            }
            if (result is DirectDebridResolveResult.Success) return result.copy(providerId = id)
            if (result != DirectDebridResolveResult.NotCached) failure = result
            return null
        }

        for (account in confirmed) attempt(account, true)?.let { return it }
        if (unverified.isEmpty()) return failure
        // Unannotated streams (including restored links) need fresh cache checks. Never
        // treat a provider outage as a miss or make it outrank a confirmed hit.
        val checks = unverified.parallelChecks { account ->
            hash?.let { localDebridService.isCached(account, it) }
        }
        for (account in unverified) {
            if (checks[account.provider.id] == true) attempt(account, true)?.let { return it }
        }
        if (checks.values.any { it == null }) {
            // Preserve the original single-service resolve when its cache API is unavailable.
            if (!direct && accounts.size == 1) attempt(accounts.first(), false)?.let { return it }
            if (failure == DirectDebridResolveResult.NotCached) return DirectDebridResolveResult.Error
        }
        return failure
    }

    private fun Stream.directDebridResolveCacheKey(
        season: Int?,
        episode: Int?,
        accounts: List<DebridServiceCredential>
    ): String? {
        val resolve = clientResolve
        val identity = getEffectiveInfoHash() ?: torrentMagnetUri() ?: resolve?.magnetUri
            ?: resolve?.torrentName ?: resolve?.filename ?: behaviorHints?.filename ?: return null
        val priority = accounts.joinToString(",") { account ->
            val id = account.provider.id
            "$id:${account.apiKey.stableFingerprint()}:${cacheStateFor(id)}"
        }
        return listOf(
            priority, resolve?.service.orEmpty(), identity.trim().lowercase(),
            getEffectiveFileIdx()?.toString().orEmpty(),
            (resolve?.filename ?: behaviorHints?.filename).orEmpty().trim().lowercase(),
            (season ?: resolve?.season)?.toString().orEmpty(),
            (episode ?: resolve?.episode)?.toString().orEmpty()
        ).joinToString("|")
    }

    internal suspend fun resolvedStream(stream: Stream, result: DirectDebridResolveResult.Success): Stream {
        val id = result.providerId
        val previous = stream.debridCacheStatus
        val selected = if (id == null || (id == (previous?.providerId ?: stream.clientResolve?.service) &&
                previous?.state != StreamDebridCacheState.UNKNOWN)) stream else {
            val status = StreamDebridCacheStatus(id, DebridProviders.displayName(id), StreamDebridCacheState.CACHED,
                result.filename, result.videoSize, previous?.providerStates.orEmpty() + (id to StreamDebridCacheState.CACHED))
            val updated = stream.copy(debridCacheStatus = status, clientResolve = stream.clientResolve?.copy(
                service = id, serviceExtension = null, serviceIndex = null, isCached = true
            ))
            formatter.format(updated, dataStore.settings.first()).copy(badges = stream.badges)
        }
        return selected.withResolvedDebridUrl(result)
    }
}

private const val DIRECT_DEBRID_RESOLVE_CACHE_TTL_MS = 15L * 60L * 1000L

private data class CachedDirectDebridResolve(
    val result: DirectDebridResolveResult.Success,
    val cachedAtMs: Long
)

sealed class DirectDebridPlayableResult {
    data class Success(val stream: Stream) : DirectDebridPlayableResult()
    data object MissingApiKey : DirectDebridPlayableResult()
    data object NotCached : DirectDebridPlayableResult()
    data object Stale : DirectDebridPlayableResult()
    data object Error : DirectDebridPlayableResult()
}

private fun String.stableFingerprint(): String {
    val hash = fold(1125899906842597L) { acc, char -> (acc * 31L) + char.code }
    return hash.toULong().toString(16)
}

private fun Stream.withResolvedDebridUrl(result: DirectDebridResolveResult.Success): Stream =
    copy(
        url = result.url,
        externalUrl = null,
        behaviorHints = behaviorHints.mergeResolvedDebridHints(result),
        debridResolved = true
    )

private fun StreamBehaviorHints?.mergeResolvedDebridHints(
    result: DirectDebridResolveResult.Success
): StreamBehaviorHints {
    val current = this
    if (current != null) {
        return current.copy(
            filename = result.filename ?: current.filename,
            videoSize = result.videoSize ?: current.videoSize
        )
    }
    return StreamBehaviorHints(
        notWebReady = null,
        bingeGroup = null,
        countryWhitelist = null,
        proxyHeaders = null,
        filename = result.filename,
        videoSize = result.videoSize
    )
}
