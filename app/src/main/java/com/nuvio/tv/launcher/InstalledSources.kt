package com.nuvio.tv.launcher

import android.content.Context
import android.content.pm.PackageManager
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

internal data class SourceApp(val label: String, val pkg: String, val service: SearchService?) {
    // Keep the setting stable across TV/phone variants and preserve existing provider opt-outs.
    val preferencePackage = VideoApp.entries.firstOrNull { it.title == label }?.pkg
        ?: service?.packages?.first() ?: pkg

    fun key(profile: Int) = "offers.$profile.$preferencePackage"
    fun accepts(url: String) = service?.accepts(url) ?: (videoApp(url) == VideoApp.YOUTUBE)
}

// The launcher, session listener and resume links must all agree on the actual package.
private val sourcePackages = buildMap {
    for (service in SearchService.entries) for (pkg in service.packages) {
        put(pkg, SourceApp(service.label, pkg, service))
    }
    val youtube = VideoApp.YOUTUBE
    put(youtube.pkg, SourceApp(youtube.title, youtube.pkg, null))
}

internal fun sourceApp(pkg: String): SourceApp? = sourcePackages[pkg]

internal fun installedSourceApps(packages: Set<String>): List<SourceApp> =
    sourcePackages.values.filter { it.pkg in packages }.distinctBy { it.service }
        .sortedBy { it.label.lowercase(Locale.ROOT) }

internal fun Context.sourceVisible(profile: Int, pkg: String): Boolean {
    val targets = installedApps.tiles.value.filter { it.pkg == pkg }
    return targets.isEmpty() || targets.any { tile -> tile.keys().none { flag("hidden.$profile.$it") } }
}

internal fun Context.visibleSourceApps(profile: Int, apps: List<TvTile>): List<SourceApp> =
    installedSourceApps(apps.filterNot { tile -> tile.keys().any { flag("hidden.$profile.$it") } }
        .mapTo(mutableSetOf()) { it.pkg })

internal data class InstalledSources(val region: String, val apps: List<SourceApp>, val catalogue: List<AppTarget>)

// Null preserves the existing mobile WatchHub behaviour. An empty TV list means no eligible apps.
internal suspend fun Context.installedSources(profile: Int): InstalledSources? = withContext(Dispatchers.IO) {
    if (!packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return@withContext null
    val region = tvPrefs.getString("region.$profile", null) ?: resources.configuration.locales[0].country
    val visible = try { visibleSourceApps(profile, installed()) } catch (_: RuntimeException) { emptyList() }
    selectSources(region, visible, profile, offerFilters(profile)) { flag(it, true) }
}

internal fun selectSources(region: String, visible: List<SourceApp>, profile: Int,
    filters: OfferFilters, enabled: (String) -> Boolean): InstalledSources {
    val apps = visible.filter { filters.onlyMine || enabled(it.key(profile)) }
    val targets = apps.mapNotNull { app ->
        val service = app.service ?: return@mapNotNull null
        if (!enabled("appSearch.$profile") || !enabled(service.preference(profile))) return@mapNotNull null
        if (filters.onlyMine && app.label !in filters.subscriptions) return@mapNotNull null
        AppTarget(service, app.pkg)
    }
    return InstalledSources(region, apps, targets)
}

internal fun installedSubscriptions(apps: List<SourceApp>, known: List<String>): List<String> {
    val installed = apps.mapTo(mutableSetOf()) { it.label }
    val channels = known.filter {
        ("Prime Video" in installed && (it.contains("Amazon Channel", true) || it.contains("Prime Video Channel", true))) ||
            ("Apple TV" in installed && it.contains("Apple TV Channel", true))
    }
    return (installed + channels).sortedWith(String.CASE_INSENSITIVE_ORDER)
}

private fun Stream.channelOffer() = name.orEmpty().let {
    it.contains("Amazon Channel", true) || it.contains("Apple TV Channel", true) || it.contains("Prime Video Channel", true)
}

internal fun mergeAppOffers(
    sources: InstalledSources, watchHub: List<Stream>, matches: List<AppMatch>, type: String, id: String
): List<Stream> {
    if (!WatchHub.accepts(type, id)) return emptyList()
    val existing = watchHub.mapNotNull { stream ->
        val url = stream.externalUrl ?: return@mapNotNull null
        val app = sources.apps.firstOrNull { it.accepts(url) } ?: return@mapNotNull null
        stream.copy(sourceAppPackage = app.pkg)
    }.distinctBy { it.externalUrl to it.name }
    val result = existing.toMutableList()
    for (hit in matches) {
        if (hit.target !in sources.catalogue || hit.imdb != id.substringBefore(':') || hit.kind != type ||
            !hit.target.service.accepts(hit.url)) continue
        val pkg = hit.target.pkg
        if (sources.apps.none { it.pkg == pkg && it.service == hit.target.service }) continue
        val current = existing.filter { it.sourceAppPackage == pkg && !it.channelOffer() }
        // Prefer an exact TV-published link. Otherwise a verified episode beats a
        // show landing page or a provider's generic first-episode link.
        if (current.any { it.description?.endsWith("Episode link from the app") == true }) continue
        val included = current.filter { offerRank(it) == 0 }
        if (type == "movie" && included.isNotEmpty()) continue
        val note = if (type == "series") {
            val (_, season, episode) = id.split(':')
            "S$season E$episode · Check the episode in the app"
        } else null
        val stream = Stream(name = hit.target.service.label, title = hit.price ?: continue, description = note,
            externalUrl = hit.url, url = null, infoHash = null, ytId = null, fileIdx = null, behaviorHints = null,
            addonName = WatchHub.GROUP, addonLogo = null, queueProviderId = WatchHub.KEY, sourceAppPackage = pkg)
        result.removeAll(included.toSet())
        result.removeAll { it.externalUrl == hit.url && !it.channelOffer() && offerRank(it) == 2 }
        result.add(stream)
    }
    return result.distinctBy { it.externalUrl to it.name }
}
