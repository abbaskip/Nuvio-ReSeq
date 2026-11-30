package com.nuvio.tv.core.usenet

import java.io.Closeable
import org.json.JSONObject
import kotlin.math.roundToLong

internal interface PlaybackSession : Closeable {
    val url: String
    fun transferStats(): UsenetTransferStats?
    fun isIdle(): Boolean
}

internal fun nativeTransferStats(report: JSONObject, providerNames: List<String?> = emptyList()): UsenetTransferStats {
    val providers = report.optJSONArray("providers")
    var articles = 0L
    var bytes = 0L
    val counters = buildList {
        for (index in 0 until (providers?.length() ?: 0)) {
            val provider = providers?.optJSONObject(index) ?: continue
            val number = provider.optInt("server", -1)
            if (number < 0) continue
            val hits = provider.optLong("articles")
            articles += hits
            bytes += provider.optLong("bytes")
            val first = provider.optLong("firstBodyReplyMs", -1L).takeIf { it >= 0 }
            add(ProviderArticleStats(number + 1, hits, provider.optLong("missing"), provider.optLong("errors"), first,
                provider.optLong("bytes"), provider.optDouble("ttfbMs").takeIf { it.isFinite() && it > 0 },
                providerNames.getOrNull(number)))
        }
    }
    val range = report.optJSONArray("ranges")?.optJSONObject(0)
    val wait = range?.let {
        val duration = it.optDouble("firstByteMs") - it.optDouble("startMs")
        duration.takeIf { ms -> ms.isFinite() && ms >= 0 }?.roundToLong()
    }
    return UsenetTransferStats(articles, bytes, wait, counters.sortedBy { it.number }, report.optLong("filledArticles"),
        (report.opt("streamFailure") as? String)?.takeIf { it.isNotBlank() })
}
