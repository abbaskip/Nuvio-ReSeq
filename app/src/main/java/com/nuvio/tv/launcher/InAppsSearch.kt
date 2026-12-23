package com.nuvio.tv.launcher

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.components.ConnectViewModel
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.search.suggestionRank
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun SearchService.preference(profile: Int) = "appSearch.$profile.$name"

@Composable
internal fun AppSearchSettings(profile: Int, visible: List<TvTile>, prefs: Map<String, *>) {
    val context = LocalContext.current
    var open by remember(profile) { mutableStateOf(false) }
    val installed = appTargets(visible.mapTo(mutableSetOf()) { it.pkg }) { true }
    val key = "appSearch.$profile"
    val enabled = prefs[key] != false
    SettingsActionRow("In apps", "Search installed streaming services with JustWatch and 9Now.",
        value = if (enabled) "On" else "Off", onClick = { open = true })
    if (open) NuvioDialog(onDismiss = { open = false }, title = "In apps", width = 700.dp, usePlatformDefaultWidth = false) {
        LazyColumn {
            item {
                SettingsToggleRow("Search installed apps",
                    "JustWatch receives searches and titles checked in Sources, country and enabled service codes. 9Now receives search text when selected.",
                    enabled, { context.flagSet(key, !enabled) })
            }
            if (enabled) items(installed, key = { it.service.name }) { target ->
                val service = target.service
                val pref = service.preference(profile)
                val selected = prefs[pref] != false
                SettingsToggleRow(service.label, service.country ?: "Streaming region", selected,
                    { context.flagSet(pref, !selected) })
            }
        }
    }
}

internal data class InAppsSearch(
    val apps: HomeApps? = null,
    val shortcuts: List<TvTile> = emptyList(),
    val row: CatalogRow? = null,
    val titles: Map<String, TvTile> = emptyMap(),
    val loading: Boolean = false
)

@Composable
internal fun rememberInAppsSearch(query: String, vm: ConnectViewModel = hiltViewModel()): InAppsSearch {
    if (query.isBlank()) return InAppsSearch()
    val profile by vm.profiles.activeProfileId.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val apps = rememberHomeApps(profile, forSearch = true)
    val shortcuts = remember(apps, query) { apps.all.filter { it.label.contains(query, true) } }
    if (!context.flag("appSearch.$profile", true)) return InAppsSearch(apps, shortcuts)
    val installed = apps.all.associateBy { it.pkg }
    val targets = appTargets(installed.keys) { context.flag(it.preference(profile), true) }
    val region = context.tvPrefs.getString("region.$profile", null) ?: LocalConfiguration.current.locales[0].country
    // A new query/profile must clear the old cards immediately, even while the new call is pending.
    val remote = key(profile, query, targets, region) {
        var matches by remember { mutableStateOf<List<AppMatch>?>(if (targets.isEmpty()) emptyList() else null) }
        LaunchedEffect(Unit) {
            if (targets.isEmpty()) return@LaunchedEffect
            // The shared launcher cache can still contain a package removed while Search was closed.
            matches = withContext(Dispatchers.IO) {
                val current = try {
                    context.installed().mapTo(mutableSetOf()) { it.pkg }
                } catch (_: RuntimeException) {
                    return@withContext emptyList()
                }
                AppCatalogue.search(query, region, targets.filter { it.pkg in current })
            }
        }
        matches
    }
    return remember(apps, shortcuts, query, targets, remote) {
        val local = apps.rows.asSequence().map { it.second }.filter { it.key != "apps" }
            .flatMap { it.tiles.asSequence() }.filter { tile ->
                tile.pkg in installed && tile.label.contains(query, true) &&
                    SearchService.entries.none { tile.pkg in it.packages && !context.flag(it.preference(profile), true) }
            }.toList()
        val tiles = remote.orEmpty().map { hit ->
            val pkg = hit.target.pkg
            TvTile("app:$pkg:${hit.imdb ?: hit.url}", hit.title, pkg,
                Intent(Intent.ACTION_VIEW, Uri.parse(hit.url)).setPackage(pkg), hit.image, hit.imdb, hit.kind)
        }
        val titles = mergeAppTitles(local + tiles, query).associateBy { it.id }
        val row = if (titles.isEmpty()) null else CatalogRow(
            addonId = "__installed_apps", addonName = "", addonBaseUrl = "", catalogId = "in_apps",
            catalogName = "In apps", type = ContentType.TV, hasMore = false,
            items = titles.values.map { tile ->
                val service = targets.firstOrNull { it.pkg == tile.pkg }?.service?.label ?: installed[tile.pkg]?.label
                MetaPreview(id = tile.id, type = ContentType.fromString(tile.kind.orEmpty()), name = tile.label,
                    poster = tile.art, posterShape = PosterShape.LANDSCAPE, background = tile.art,
                    landscapePoster = tile.art, logo = null, description = null, releaseInfo = service,
                    imdbRating = null, genres = emptyList())
            }
        )
        InAppsSearch(apps, shortcuts, row, titles, loading = remote == null)
    }
}

// Prefer a TV-published link over a web link. Keep remakes with distinct IDs, and
// keep each service's card even when the same title is available in several apps.
internal fun mergeAppTitles(tiles: List<TvTile>, query: String): List<TvTile> {
    val queryLower = query.lowercase()
    val merged = mutableListOf<TvTile>()
    for (tile in tiles) {
        val index = merged.indexOfFirst { previous ->
            previous.pkg == tile.pkg && when {
                previous.imdb != null && tile.imdb != null -> previous.imdb == tile.imdb
                else -> previous.label.equals(tile.label, true)
            }
        }
        if (index < 0) merged.add(tile) else {
            val previous = merged[index]
            merged[index] = previous.copy(imdb = previous.imdb ?: tile.imdb, kind = previous.kind ?: tile.kind,
                art = previous.art ?: tile.art)
        }
    }
    // Availability searches can also return unrelated popular titles for a single
    // common word. Apply the same matching rules as the Search suggestion strip.
    return merged.mapNotNull { tile -> suggestionRank(tile.label, queryLower)?.let { tile to it } }
        .sortedBy { it.second }.map { it.first }
}

@Composable
internal fun InAppShortcuts(results: InAppsSearch) {
    val apps = results.apps ?: return
    if (results.shortcuts.isNotEmpty()) TileRow(TvFeed("search", "Apps", results.shortcuts), apps)
}

internal fun Context.openAppMatch(tile: TvTile) {
    // Keep every fallback inside the selected package. Some TVs only export a launcher activity.
    if (openTv(Intent(tile.target).setPackage(tile.pkg))) return
    if (!openAppSearch(tile.pkg, tile.label)) {
        Toast.makeText(this, "Could not open ${tile.label}", Toast.LENGTH_LONG).show()
    }
}

internal fun Context.openAppSearch(pkg: String, title: String): Boolean {
    if (openTv(Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, title).setPackage(pkg))) return true
    val launcher = packageManager.getLeanbackLaunchIntentForPackage(pkg)
        ?: packageManager.getLaunchIntentForPackage(pkg) ?: return false
    if (!openTv(launcher)) return false
    Toast.makeText(this, "Search for “$title” in the app", Toast.LENGTH_LONG).show()
    return true
}
