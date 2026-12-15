package com.nuvio.tv.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.screens.stream.StreamPlaybackInfo
import java.util.Locale

internal enum class VideoApp(val title: String, val pkg: String, vararg val hosts: String) {
    NETFLIX("Netflix","com.netflix.ninja","netflix.com"),
    DISNEY("Disney+","com.disney.disneyplus","disneyplus.com"),
    PRIME("Prime Video","com.amazon.amazonvideo.livingroom","primevideo.com","amazon.com.au","amazon.com"),
    STAN("Stan","au.com.stan.and","stan.com.au"),
    APPLE("Apple TV","com.apple.atve.androidtv.appletv","tv.apple.com"),
    MAX("HBO Max","com.wbd.stream","max.com","hbomax.com"),
    YOUTUBE("YouTube","com.google.android.youtube.tv","youtube.com"),
    PARAMOUNT("Paramount+","com.cbs.ca","paramountplus.com")
}

internal fun videoApp(url: String?): VideoApp? {
    val host = runCatching { java.net.URI(url ?: return null).host?.lowercase() }.getOrNull() ?: return null
    return VideoApp.entries.find { app -> app.hosts.any { host == it || host.endsWith(".$it") } }
}

internal fun Context.offerAllowed(profile: Int, stream: Stream): Boolean {
    if (!stream.isExternal()) return true
    val region = tvPrefs.getString("region.$profile", Locale.getDefault().country)
    val allow = stream.behaviorHints?.countryWhitelist
    if (!allow.isNullOrEmpty() && allow.none { it.equals(region,true) }) return false
    return videoApp(stream.externalUrl)?.let { flag("offers.$profile.${it.pkg}",true) } ?: true
}

private fun offerTypes(stream: Stream): List<String> {
    val text = listOfNotNull(stream.title, stream.name, stream.description)
        .joinToString(" ").lowercase()
    return buildList {
        if ("subscription" in text) add("Subscription")
        if (Regex("""\b(rent|rental)\b""").containsMatchIn(text)) add("Rental")
        if (Regex("""\b(buy|purchase)\b""").containsMatchIn(text)) add("Purchase")
        if (Regex("""\b(free|ads|ad-supported)\b""").containsMatchIn(text)) add("Free")
        if (Regex("""\b(ppv|pay[ -]per[ -]view)\b""").containsMatchIn(text)) add("Pay-per-view")
    }
}

// Keep provider order within a tier. Mixed listings don't guarantee an included showing.
internal fun offerRank(stream: Stream): Int {
    val types = offerTypes(stream)
    val included = types.any { it == "Free" || it == "Subscription" }
    val paid = types.any { it == "Rental" || it == "Purchase" || it == "Pay-per-view" }
    return when {
        included && !paid -> 0
        included -> 1
        !paid -> 2
        else -> 3
    }
}

internal fun providerLabel(stream: Stream): String? {
    if (!stream.isExternal()) return null
    val service = videoApp(stream.externalUrl)
    if (service == null && stream.queueProviderId != WatchHub.KEY) return null
    val offer = offerTypes(stream).joinToString(" · ")
    val path = runCatching { java.net.URI(stream.externalUrl).path }.getOrNull().orEmpty()
    val action = when {
        service == null -> "Open ${stream.name ?: "provider"}"
        stream.name?.contains("Amazon Channel", true) == true -> "Open ${stream.name}"
        path == "/results" -> "Search ${service.title}"
        stream.description?.startsWith("Choose S") == true -> "Open series in ${service.title}"
        path.trim('/').isBlank() -> "Open ${service.title}"
        path.contains("/series/") || path.contains("/show/") -> "Open title in ${service.title}"
        else -> "Watch on ${service.title}"
    }
    return if (offer.isEmpty()) action else "$action · $offer"
}

internal data class Intended(val profile: Int, val pkg: String, val row: WatchProgress, val at: Long)
internal object ProviderLinks {
    fun open(c: Context, info: StreamPlaybackInfo, tracking: ExternalTracking): Boolean {
        val uri = Uri.parse(info.url ?: return false)
        if (uri.scheme !in setOf("https","http") || uri.host.isNullOrBlank() || uri.userInfo != null) return false
        val app = videoApp(info.url)
        val link = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        if (app == null) return c.openTv(link)
        if (!c.flag("offers.${info.profileId}.${app.pkg}", true)) return false
        if (!c.openTv(Intent(link).setPackage(app.pkg))) return c.openTv(link)
        val id = info.contentId ?: return true
        val video = info.videoId ?: id
        val type = info.contentType ?: return true
        if (type != "movie" && (info.season == null || info.episode == null)) return true
        val row = WatchProgress(id,type,info.contentName ?: info.title, info.poster, info.backdrop, info.logo,
            video,info.season,info.episode,info.episodeTitle,0,0,System.currentTimeMillis(),
            tvdbContext = TvdbPlaybackContext.decode(info.tvdbContextJson))
        tracking.launched(info.profileId,app.pkg,row)
        // Do not persist signed URLs, redirect parameters or an unverified viewing.
        if (uri.scheme == "https" && !uri.path.isNullOrBlank() && uri.query == null && uri.fragment == null)
            c.tvPrefs.edit().putString("${resumeKey(row)}.${info.profileId}.${row.storageKey}",uri.toString()).apply()
        return true
    }
    // Skip old episode URLs that could autoplay an unrelated provider selection.
    private fun resumeKey(row: WatchProgress) = if (row.episode == null) "resume" else "resumeEpisode"
    fun resume(c: Context, profile: Int, row: WatchProgress): Pair<VideoApp, String>? {
        val url = c.tvPrefs.getString("${resumeKey(row)}.$profile.${row.storageKey}",null) ?: return null
        val app = videoApp(url) ?: return null
        return (app to url).takeIf { c.flag("offers.$profile.${app.pkg}",true) }
    }
}
