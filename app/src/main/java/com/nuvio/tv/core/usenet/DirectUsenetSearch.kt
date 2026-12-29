package com.nuvio.tv.core.usenet

import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.encodeUtf8

/** Only display names and local IDs reach the selector. Null identifies built-in NZBIndex. */
internal data class SearchIndexer(val id: String?, val name: String)

internal fun UsenetSourceConfiguration.searchIndexers() = buildList {
    if (nzbIndexEnabled) add(SearchIndexer(null, NzbIndex.NAME))
    if (enabled) indexers.filter { it.enabled }.forEach { add(SearchIndexer(it.id, it.name)) }
}

internal data class IndexerFailure(val name: String, val pausedUntil: Long? = null)
internal data class DirectResults(val releases: List<UsenetRelease>, val failures: List<IndexerFailure> = emptyList())

internal class DirectUsenetSearch @Inject constructor(
    private val nzbIndex: NzbIndex,
    private val client: NewznabClient
) {
    suspend fun search(term: String, config: UsenetSourceConfiguration, selection: Set<SearchIndexer>): DirectResults =
        withContext(Dispatchers.IO) {
            val sources = config.searchIndexers().filter { selection.isEmpty() || it in selection }
            require(term.isNotBlank() && sources.isNotEmpty() && config.providers.any { it.enabled })
            // Explicit selection overrides the automatic fallback order.
            val replies = sources.map { source ->
                async {
                    try {
                        val hits = if (source.id == null) {
                            var partial = emptyList<UsenetRelease>()
                            withTimeoutOrNull(15_000L) {
                                nzbIndex.search(term, config) { partial = it }
                            } ?: partial.ifEmpty { throw IOException() }
                        } else {
                            val indexer = config.indexers.first { it.enabled && it.id == source.id }
                            client.searchFiles(indexer, term, UsenetSearchRequest(title = term), config.indexerResults(indexer))
                        }
                        DirectResults(hits)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        val failure = IndexerFailure(source.name, (error as? IndexerCooldownException)?.until)
                        DirectResults(emptyList(), listOf(failure))
                    }
                }
            }.awaitAll()
            val hits = replies.flatMap { it.releases }
            // Preserve confidence and completeness order when only NZBIndex has results.
            val sorted = if (hits.all { it.nzbIndexVideo != null }) hits else {
                val unique = if (config.hideDuplicates) NewznabProtocol.withoutDuplicates(hits, config) else hits
                NewznabProtocol.arrange(unique, config)
            }
            DirectResults(sorted.distinctBy { it.directId() }, replies.flatMap { it.failures })
        }
}

// Some feeds omit GUIDs or reuse them across indexers. Never persist a credentialed URL.
internal fun UsenetRelease.directId(): String {
    if (nzbIndexVideo != null) return "nzbindex:" + requireNotNull(releaseGuid)
    return "usenet:" + (indexerId + ":" + (releaseGuid ?: nzbUrl)).encodeUtf8().sha256().hex()
}
