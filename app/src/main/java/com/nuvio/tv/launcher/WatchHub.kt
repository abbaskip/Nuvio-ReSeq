package com.nuvio.tv.launcher

import android.content.Context
import com.nuvio.tv.data.remote.dto.StreamDto
import com.nuvio.tv.domain.model.*
import java.net.URI
import java.util.Locale

internal object WatchHub {
    const val KEY = "builtin:watchhub"
    const val URL = "https://watchhub.strem.io"
    private const val ID = "org.stremio.watchhub"
    private val movie = Regex("tt[0-9]{7,10}")
    private val episode = Regex("tt[0-9]{7,10}:[0-9]{1,4}:[0-9]{1,5}")

    fun include(installed: List<Addon>, disabled: Set<String>): List<Addon> {
        // Keep a configured instance (including a deliberately disabled one) authoritative.
        if (installed.any { it.id == ID || it.baseUrl.trimEnd('/') == URL || it.baseUrl == KEY }) return installed
        return installed + Addon(id = ID, name = "WatchHub", version = "Built-in",
            description = "Look up movies and episodes by IMDb ID on WatchHub. Select an offer to open its streaming app.",
            logo = null, baseUrl = KEY, catalogs = emptyList(),
            types = listOf(ContentType.MOVIE, ContentType.SERIES),
            resources = listOf(AddonResource("stream", listOf("movie", "series"), listOf("tt"))),
            enabled = KEY !in disabled)
    }

    fun accepts(type: String, id: String) = when (type) {
        "movie" -> movie.matches(id)
        "series" -> episode.matches(id)
        else -> false
    }

    // Rebuild a plain HTTPS link. Never execute an intent, flags or extras from an add-on.
    fun offer(dto: StreamDto): Stream? {
        val web = dto.externalUrl ?: return null
        fun valid(url: String) = runCatching {
            val uri = URI(url)
            uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.port in listOf(-1, 443)
        }.getOrDefault(false)
        if (!valid(web)) return null
        val service = videoApp(web)
        val tv = dto.androidTvUrl?.let { raw ->
            when {
                raw.startsWith("https://") -> raw
                raw.startsWith("intent://") && raw.contains("#Intent;") && ";scheme=https;" in raw ->
                    "https://" + raw.removePrefix("intent://").substringBefore("#Intent;")
                else -> null
            }
        }?.takeIf { service != null && valid(it) && videoApp(it) == service }
        return Stream(name = dto.name, title = dto.title, description = dto.description,
            externalUrl = tv ?: web, url = null, infoHash = null, ytId = null, fileIdx = null,
            behaviorHints = dto.behaviorHints?.let { StreamBehaviorHints(null, null, it.countryWhitelist, null) },
            addonName = "WatchHub", addonLogo = null, queueProviderId = ID)
    }
}

internal fun Context.offerSettingsKey(profile: Int): String = buildString {
    append(tvPrefs.getString("region.$profile", Locale.getDefault().country))
    VideoApp.entries.forEach { append(flag("offers.$profile.${it.pkg}", true)) }
}
