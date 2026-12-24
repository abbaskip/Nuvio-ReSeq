package com.nuvio.tv.core.debrid

import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.StreamDebridCacheStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalDebridAvailabilityService @Inject constructor(
    private val dataStore: DebridSettingsDataStore,
    private val localDebridService: LocalDebridService
) {
    suspend fun markChecking(groups: List<AddonStreams>): List<AddonStreams> {
        val accounts = cacheCheckAccounts()
        val first = accounts.firstOrNull()?.provider ?: return groups
        val ids = accounts.map { it.provider.id }
        return groups.updateAvailabilityStatus { stream ->
            if (stream.localAvailabilityHash() == null || stream.hasFinalStatus(ids)) stream
            else stream.copy(debridCacheStatus = StreamDebridCacheStatus(
                first.id, first.displayName, StreamDebridCacheState.CHECKING
            ))
        }
    }

    suspend fun annotateCachedAvailability(groups: List<AddonStreams>): List<AddonStreams> {
        val accounts = cacheCheckAccounts()
        if (accounts.isEmpty()) return groups
        val ids = accounts.map { it.provider.id }
        val hashes = groups.flatMap { group ->
            group.streams.mapNotNull { stream -> stream.localAvailabilityHash()?.takeUnless { stream.hasFinalStatus(ids) } }
        }.distinct()
        if (hashes.isEmpty()) return groups

        // async starts every batch before awaitAll returns results in the user's priority order.
        val results = accounts.parallelChecks { account ->
            localDebridService.checkCached(account, hashes)
        }
        val statuses = hashes.associateWith { hash ->
            val states = results.mapValues { (_, hits) ->
                when {
                    hits == null -> StreamDebridCacheState.UNKNOWN
                    hash in hits -> StreamDebridCacheState.CACHED
                    else -> StreamDebridCacheState.NOT_CACHED
                }
            }
            val chosen = ids.firstOrNull { states[it] == StreamDebridCacheState.CACHED }
                ?: ids.firstOrNull { states[it] == StreamDebridCacheState.UNKNOWN } ?: ids.first()
            val item = results[chosen]?.get(hash)
            StreamDebridCacheStatus(chosen, DebridProviders.displayName(chosen), states.getValue(chosen),
                item?.name, item?.size, states)
        }
        return groups.updateAvailabilityStatus { stream ->
            val status = statuses[stream.localAvailabilityHash()]
            if (status == null || stream.hasFinalStatus(ids)) stream else stream.copy(debridCacheStatus = status)
        }
    }

    suspend fun isCached(hash: String): Boolean? {
        val accounts = cacheCheckAccounts()
        if (accounts.isEmpty()) return null
        val results = accounts.parallelChecks { localDebridService.isCached(it, hash) }.values
        return when {
            true in results -> true
            null in results -> null
            else -> false
        }
    }

    private suspend fun cacheCheckAccounts(): List<DebridServiceCredential> {
        val settings = dataStore.settings.first()
        if (!settings.canResolvePlayableLinks) return emptyList()
        return settings.activeResolverServices.filter {
            it.provider.supports(DebridProviderCapability.LocalTorrentCacheCheck)
        }
    }

    private fun Stream.hasFinalStatus(ids: List<String>): Boolean {
        val status = debridCacheStatus ?: return false
        val previous = status.providerStates.keys.toList().ifEmpty { listOf(status.providerId) }
        return previous == ids && (status.state == StreamDebridCacheState.CACHED ||
            status.state == StreamDebridCacheState.NOT_CACHED)
    }
}

internal suspend fun <T> List<DebridServiceCredential>.parallelChecks(
    check: suspend (DebridServiceCredential) -> T?
): Map<String, T?> = coroutineScope {
    map { account ->
        async {
            val result = try {
                check(account)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            account.provider.id to result
        }
    }.awaitAll().toMap()
}

internal fun Stream.cacheStateFor(providerId: String): StreamDebridCacheState? {
    val status = debridCacheStatus
    return status?.providerStates?.get(providerId)
        ?: status?.takeIf { it.providerId == providerId }?.state
        ?: StreamDebridCacheState.CACHED.takeIf {
            isDirectDebrid() && clientResolve?.service.equals(providerId, ignoreCase = true)
        }
}

fun Stream.localAvailabilityHash(): String? =
    getEffectiveInfoHash()
        ?.trim()
        ?.lowercase()
        ?.takeIf { needsLocalDebridResolve() && it.isNotBlank() }

private fun List<AddonStreams>.updateAvailabilityStatus(
    transform: (Stream) -> Stream
): List<AddonStreams> =
    map { group ->
        var changed = false
        val updatedStreams = group.streams.map { stream ->
            val updated = transform(stream)
            if (updated != stream) changed = true
            updated
        }
        if (changed) group.copy(streams = updatedStreams) else group
    }
