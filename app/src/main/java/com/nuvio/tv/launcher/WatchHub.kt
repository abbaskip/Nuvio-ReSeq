package com.nuvio.tv.launcher

import android.content.Context
import com.nuvio.tv.data.remote.dto.StreamDto
import com.nuvio.tv.domain.model.*
import java.net.URI
import java.util.Locale

internal object WatchHub {
    const val KEY = "builtin:watchhub"
    const val URL = "https://watchhub.strem.io"
    const val ID = "org.stremio.watchhub"
    private val movie = Regex("tt[0-9]{7,10}")
    private val episode = Regex("tt[0-9]{7,10}:[0-9]{1,4}:[1-9][0-9]{0,4}")

    const val GROUP = "Streaming apps"

    fun configured(addons: List<Addon>) = addons.any {
        it.id == ID || it.baseUrl.trimEnd('/') == URL || it.baseUrl == KEY
    }

    fun lookupId(type: String, videoId: String, season: Int?, number: Int?): String? {
        val id = videoId.removePrefix("imdb:")
        val target = if (type == "series" && movie.matches(id) && season != null && number != null)
            "$id:$season:$number" else id
        return target.takeIf { accepts(type, it) }
    }

    fun accepts(type: String, id: String) = when (type) {
        "movie" -> movie.matches(id)
        "series" -> episode.matches(id)
        else -> false
    }

    // Rebuild a plain HTTPS link. Never execute an intent, flags or extras from an add-on.
    fun offer(dto: StreamDto, episodeId: String? = null, published: String? = null, tvDevice: Boolean = true): Stream? {
        if (episodeId != null && !accepts("series",episodeId)) return null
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
        val exact = published?.takeIf { episodeId != null && service != null && valid(it) && videoApp(it) == service }
        val episodeLink = (if (tvDevice) listOfNotNull(tv, web) else listOf(web)).firstOrNull { link ->
            Regex("""/(?:episode|episodes)/[^/?#]+""").containsMatchIn(URI(link).path.orEmpty())
        }
        // A /watch link often plays the provider's current episode, even for a season-specific query.
        val link = exact ?: if (episodeId != null) episodeLink ?: web else if (tvDevice) tv ?: web else web
        val note = episodeId?.split(':')?.let { parts ->
            val number = "S${parts[1]} E${parts[2]}"
            when {
                exact != null -> "$number · Episode link from the app"
                episodeLink != null -> "$number · Provider episode link"
                else -> "Choose $number in the app"
            }
        }
        return Stream(name = dto.name, title = dto.title ?: dto.description, description = note ?: dto.description,
            externalUrl = link, url = null, infoHash = null, ytId = null, fileIdx = null,
            behaviorHints = dto.behaviorHints?.let { StreamBehaviorHints(null, null, it.countryWhitelist, null) },
            addonName = GROUP, addonLogo = null, queueProviderId = KEY)
    }
}

internal fun Context.offerSettingsKey(profile: Int): String = buildString {
    append(tvPrefs.getString("region.$profile", Locale.getDefault().country))
    append(offerFilters(profile).cacheKey())
    VideoApp.entries.forEach { append(flag("offers.$profile.${it.pkg}", true)) }
}
