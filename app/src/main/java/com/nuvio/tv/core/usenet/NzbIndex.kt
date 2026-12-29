package com.nuvio.tv.core.usenet

import android.content.Context
import com.nuvio.tv.R
import com.nuvio.tv.core.streams.StreamRankingPreset
import com.nuvio.tv.core.streams.streamSourceKey
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.UsenetSource
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
class NzbIndex internal constructor(private val client: NzbIndexClient) {
    @Inject constructor(settings: UsenetSettings) : this(NzbIndexClient { settings.settings.value.searchAgent })

    companion object {
        const val NAME = "NZBIndex"
        val SOURCE_KEY = streamSourceKey("https://api.nzbindex.com/api")
        private val validId = Regex("[A-Za-z0-9_-]{1,128}")
        private const val DETAIL_BUDGET = 4

        fun query(request: UsenetSearchRequest): String? {
            val title = request.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (!request.series) return title
            if (request.season == null || request.episode == null) return null
            return "%s S%02dE%02d".format(Locale.ROOT, title, request.season, request.episode)
        }
    }

    /** Each update replaces only this source's group. Private Home supplies its own scene matcher. */
    internal suspend fun search(
        query: String,
        config: UsenetSourceConfiguration,
        request: UsenetSearchRequest? = null,
        rank: (String) -> Int? = { 0 },
        update: suspend (List<UsenetRelease>) -> Unit = {}
    ): List<UsenetRelease> {
        if (!config.nzbIndexReady || query.isBlank()) return emptyList()
        val seen = hashSetOf<String>()
        val found = mutableListOf<Pair<Int, UsenetRelease>>()
        var shown = emptyList<UsenetRelease>()
        var detailsLeft = DETAIL_BUDGET
        val limit = config.indexerResults
        val pageSize = minOf(100, limit)
        val title = request?.title?.let { NewznabProtocol.releaseSpelling(it).filter(Char::isLetterOrDigit) }
        fun add(post: NzbIndexCollection, video: NzbIndexVideo) {
            if (video.confidence == VideoConfidence.UNVERIFIED && !config.nzbIndexShowUnverified) return
            val priority = rank(video.name) ?: return
            val release = UsenetRelease(title = video.name, nzbUrl = client.downloadUrl(post.id),
                size = post.size?.takeIf { it > 0 } ?: 0, publishedAt = (post.posted ?: 0) * 1000L,
                indexerId = SOURCE_KEY, indexerName = NAME, releaseGuid = post.id, nzbIndexVideo = video)
            // A raw subject may start with a counter, uploader or hash. Check conflicting years
            // and episode numbers without requiring the title to start at the first character.
            if (request != null && !NewznabProtocol.matches(release, request, idSearch = true)) return
            if (config.maxSizeGb > 0 && release.size > config.maxSizeGb * 1024L * 1024 * 1024) return
            if (config.maxAgeDays > 0 && release.publishedAt > 0 &&
                System.currentTimeMillis() - release.publishedAt > config.maxAgeDays * 86_400_000L) return
            val titleMatch = title == null || NewznabProtocol.releaseSpelling(video.name)
                .filter(Char::isLetterOrDigit).contains(title, ignoreCase = true)
            found += (if (titleMatch) priority else priority + 1) to release
        }
        // Raw posts keep confidence, title/scene match and completeness ahead of format tags.
        val preferFormats = when (config.ranking.preset) {
            StreamRankingPreset.ORIGINAL -> config.sort == UsenetSort.QUALITY
            StreamRankingPreset.BALANCED, StreamRankingPreset.BEST_QUALITY, StreamRankingPreset.SMALLER_FILES -> true
            else -> false
        }
        val evidence = compareBy<Pair<Int, UsenetRelease>>({ it.second.nzbIndexVideo?.confidence }, { it.first },
            { it.second.nzbIndexVideo?.complete == false })
        val order = if (preferFormats) evidence.thenByDescending { it.second.resolution }
            .thenByDescending { it.second.formatRanking.score } else evidence
        suspend fun publish() {
            val ranked = found.sortedWith(order).take(config.resultLimit).map { it.second }
            if (ranked != shown) {
                shown = ranked
                update(ranked)
            }
        }
        for (number in 0 until (limit + pageSize - 1) / pageSize) {
            currentCoroutineContext().ensureActive()
            val page = try { client.search(query, number, pageSize) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { if (shown.isEmpty()) throw e else break }
            val fresh = page.content.take(limit - number * pageSize)
                .filter { validId.matches(it.id) && seen.add(it.id) }
            if (fresh.isEmpty()) break
            val pending = mutableListOf<Pair<NzbIndexCollection, NzbIndexVideo>>()
            for (post in fresh) {
                val video = NzbIndexVideo.inspect(post) ?: continue
                if (video.needsDetails) pending += post to video else add(post, video)
            }
            publish()
            for ((post, video) in pending.sortedByDescending { it.first.size ?: 0 }) {
                currentCoroutineContext().ensureActive()
                val details = if (detailsLeft > 0) {
                    detailsLeft--
                    try { withTimeoutOrNull(3500L) { client.details(post.id) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                } else null
                if (details == null) add(post, video) else {
                    val enriched = post.copy(files = details.files, fileCount = details.fileCount ?: post.fileCount,
                        name = details.name ?: post.name, subject = details.subject ?: post.subject,
                        title = details.title ?: post.title, complete = details.complete ?: post.complete,
                        posted = details.posted ?: post.posted, size = details.size ?: post.size)
                    NzbIndexVideo.inspect(enriched)?.let { add(enriched, it) }
                }
            }
            publish()
            if (page.page?.let { it.number != number || number + 1 >= it.totalPages }
                    ?: (page.content.size < pageSize)) break
            if (shown.size >= config.resultLimit && shown.last().nzbIndexVideo?.confidence == VideoConfidence.CONFIRMED) break
        }
        return shown
    }
}

internal fun UsenetRelease.nzbIndexLabel(context: Context?): String {
    val video = requireNotNull(nzbIndexVideo)
    fun text(id: Int, fallback: String) = context?.getString(id) ?: fallback
    val confidence = when (video.confidence) {
        VideoConfidence.CONFIRMED -> text(R.string.nzbindex_confirmed, "Confirmed video")
        VideoConfidence.LIKELY -> text(R.string.nzbindex_likely, "Likely video")
        VideoConfidence.UNVERIFIED -> text(R.string.nzbindex_unverified, "Unverified")
    }
    val complete = when (video.complete) {
        true -> text(R.string.nzbindex_complete, "Complete")
        false -> text(R.string.nzbindex_incomplete, "Incomplete")
        null -> null
    }
    val archive = if (video.archive == "split") text(R.string.nzbindex_split, "Split files") else video.archive
    return listOfNotNull(confidence, video.format, video.resolution, archive, sizeAndAge(), complete).joinToString(" · ")
}

internal fun UsenetRelease.directLabel(context: Context): String {
    val details = if (nzbIndexVideo != null) nzbIndexLabel(context) else sizeAndAge()
    return listOfNotNull(indexerName, details).joinToString(" · ")
}

private fun UsenetRelease.sizeAndAge(): String? {
    val bytes = when {
        size >= 1L.shl(30) -> "%.2f GiB".format(Locale.ROOT, size / 1073741824.0)
        size >= 1L.shl(20) -> "%.1f MiB".format(Locale.ROOT, size / 1048576.0)
        size > 0 -> "$size B"
        else -> null
    }
    val age = if (publishedAt in 1..System.currentTimeMillis()) "${(System.currentTimeMillis() - publishedAt) / 86_400_000L}d" else null
    return listOfNotNull(bytes, age).joinToString(" · ").ifEmpty { null }
}

internal fun UsenetRelease.directStream(context: Context?, config: UsenetSourceConfiguration,
    settings: UsenetConfiguration, season: Int?, episode: Int?): Stream {
    val raw = nzbIndexVideo != null
    val indexer = if (raw) {
        check(config.nzbIndexReady && indexerId == NzbIndex.SOURCE_KEY)
        null
    } else {
        check(config.ready)
        config.indexers.first { it.enabled && it.id == indexerId }
    }
    val agent = indexer?.downloadUserAgent?.takeIf { it.isNotBlank() } ?: settings.downloadAgent
    val pixels = nzbIndexVideo?.resolution ?: resolution.takeIf { it > 0 }?.let { "${it}p" }
    return Stream(name = if (raw) nzbIndexLabel(context) else indexerName, title = title, description = null, url = null, ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null, addonName = indexerName, addonLogo = null,
        behaviorHints = StreamBehaviorHints(null, null, null,
            ProxyHeaders(mapOf(USER_AGENT to agent), emptyMap()), videoSize = size.takeIf { it > 0 }),
        quality = pixels, qualityValue = when (pixels?.lowercase()) {
            "4k" -> 2160
            "8k" -> 4320
            else -> pixels?.dropLast(1)?.toIntOrNull() ?: -1
        },
        isDirectUsenet = true, queueProviderId = indexerId, queueReleaseId = releaseGuid,
        usenet = UsenetSource(nzbUrl, config.servers(), emptyList(), season, episode,
            publishedAt.takeIf { it > 0 }, settings.allowPrivateNetwork))
}
