package com.nuvio.tv.launcher

import android.content.Context
import com.nuvio.tv.domain.model.Stream
import java.util.Locale

// A storefront can sell multiple, independent subscriptions through the same app.
private val commonServices = VideoApp.entries.map { it.title } + listOf(
    "BINGE", "BritBox", "Crunchyroll", "Foxtel Now", "Hayu", "Kayo Sports", "MUBI", "Shudder",
    "Binge Amazon Channel", "BritBox Amazon Channel", "HBO Max Amazon Channel",
    "Paramount+ Amazon Channel", "Apple TV Amazon Channel"
)
private val serviceNames = commonServices.associateBy { it.lowercase(Locale.ROOT) }

internal fun Stream.offerService(): String? {
    val app = videoApp(externalUrl)
    val label = name?.trim()?.takeIf { it.length in 1..72 && it.none(Char::isISOControl) &&
        it.none { ch -> ch in "/\\?#@" } }
    val fromCatalogue = queueProviderId == WatchHub.KEY || queueProviderId == WatchHub.ID
    if (label != null && (fromCatalogue || app != null)) {
        val key = label.lowercase(Locale.ROOT)
        if (key.contains("amazon channel") || key.contains("apple tv channel") || key.contains("prime video channel"))
            return serviceNames[key] ?: label
        if (fromCatalogue) {
            serviceNames[key]?.let { return it }
            when (key) {
                "amazon prime video", "amazon prime video with ads", "prime video with ads" -> return VideoApp.PRIME.title
                "apple tv+", "apple tv plus" -> return VideoApp.APPLE.title
                "netflix basic with ads", "netflix standard with ads" -> return VideoApp.NETFLIX.title
                "disney plus" -> return VideoApp.DISNEY.title
                "paramount plus" -> return VideoApp.PARAMOUNT.title
                "max" -> return VideoApp.MAX.title
            }
            // Do not silently fold a new channel, bundle or tier into its host subscription.
            return label
        }
    }
    return app?.title
}

internal data class OfferFilters(
    val hidePaid: Boolean = false,
    val allowMixed: Boolean = false,
    val onlyMine: Boolean = false,
    val subscriptions: Set<String> = emptySet()
) {
    val active get() = hidePaid || onlyMine

    fun accepts(stream: Stream): Boolean {
        if (!active || !stream.isExternal()) return true
        val url = stream.externalUrl.orEmpty()
        // Preserve in-app details links and other non-web actions.
        if (!url.startsWith("https://",true) && !url.startsWith("http://",true)) return true
        val prices = offerTypes(stream)
        // Other add-ons can return unrelated web actions (e.g. a catalogue details page).
        if (stream.queueProviderId != WatchHub.KEY && stream.queueProviderId != WatchHub.ID &&
            videoApp(url) == null && prices.isEmpty()) return true
        if (onlyMine && ("Subscription" !in prices || stream.offerService() !in subscriptions)) return false
        if (!hidePaid) return true
        if ("Subscription" !in prices && "Free" !in prices) return false
        return allowMixed || prices.none { it == "Rental" || it == "Purchase" || it == "Pay-per-view" }
    }

    fun cacheKey() = listOf(hidePaid, allowMixed, onlyMine, subscriptions.sorted().map { "${it.length}:$it" }).joinToString("|")
}

internal fun Context.offerFilters(profile: Int) = OfferFilters(
    hidePaid = flag("hidePaid.$profile"),
    allowMixed = flag("mixedOffers.$profile"),
    onlyMine = flag("subscribedOnly.$profile"),
    subscriptions = tvPrefs.getStringSet("subscriptions.$profile", emptySet()).orEmpty()
)

internal fun Context.saveOfferFilters(profile: Int, filters: OfferFilters) {
    tvPrefs.edit().putBoolean("hidePaid.$profile",filters.hidePaid)
        .putBoolean("mixedOffers.$profile",filters.allowMixed)
        .putBoolean("subscribedOnly.$profile",filters.onlyMine)
        .putStringSet("subscriptions.$profile",filters.subscriptions).apply()
}

// Only learn service labels from the built-in catalogue. Never persist titles or links.
internal fun Context.rememberOfferServices(profile: Int, streams: List<Stream>) {
    val extras = streams.mapNotNull { it.offerService() }.filterNot { it in commonServices }
    if (extras.isEmpty()) return
    val key = "offerServices.$profile"
    synchronized(tvPrefs) {
        val old = tvPrefs.getStringSet(key, emptySet()).orEmpty()
        val updated = (old + extras).take(128).toSet()
        if (updated != old) tvPrefs.edit().putStringSet(key,updated).apply()
    }
}

internal fun Context.subscriptionChoices(profile: Int, selected: Set<String>) =
    (commonServices + tvPrefs.getStringSet("offerServices.$profile",emptySet()).orEmpty() + selected)
        .distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
