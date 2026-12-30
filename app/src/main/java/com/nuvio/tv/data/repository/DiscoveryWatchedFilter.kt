package com.nuvio.tv.data.repository

import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal suspend fun DiscoveryRepository.filterWatched(items: List<MetaPreview>, watched: Set<String>, mediaType: String): List<MetaPreview> = coroutineScope {
    val aliasPermits = Semaphore(3)
    val imdbIds = watched.map { it.removePrefix("imdb:") }.filter { it.startsWith("tt") }.toSet()
    items.map { item -> async {
        if (item.id in watched) return@async null
        // Trackers normally supply TMDB aliases. Local IMDb-only history needs an ID lookup,
        // only when Hide watched is enabled, using the same profile-local key and bounded concurrency.
        val imdbId = if (imdbIds.isNotEmpty()) aliasPermits.withPermit {
            item.id.removePrefix("tmdb:").toIntOrNull()?.let { imdbId(it, mediaType == "tv") }
        } else null
        item.takeUnless { imdbId != null && imdbId in imdbIds }
    } }.awaitAll().filterNotNull()
}
