package com.nuvio.tv.launcher

import android.content.Context

// A missing selection shows every eligible app. An explicitly empty selection shows none.
// Before this setting existed, a non-empty list of favourites was the user's Home selection.
internal fun selectedApps(saved: String?, favourites: List<String>): List<String>? =
    saved?.split('|')?.filter(String::isNotBlank)?.distinct() ?: favourites.takeIf { it.isNotEmpty() }

internal fun Context.homeSelection(profile: Int, all: List<TvTile>): List<String>? =
    selectedApps(tvPrefs.getString("visibleApps.$profile", null), favourites(profile, all))

internal fun visibleApps(eligible: List<TvTile>, selection: List<String>?): List<TvTile> {
    if (selection == null) return eligible
    val lookup = buildMap<String, TvTile> { for (tile in eligible) for (key in tile.keys()) put(key, tile) }
    return selection.mapNotNull(lookup::get).distinctBy { it.id }
}

internal fun updateSelection(current: List<String>?, eligible: List<TvTile>, tile: TvTile, show: Boolean): List<String> {
    val ids = current ?: eligible.map { it.id }
    return if (show) {
        if (ids.any(tile::matches)) ids else ids + tile.id
    } else ids.filterNot(tile::matches)
}

internal fun Context.setHomeVisibility(apps: HomeApps, tile: TvTile, show: Boolean) {
    if (tile.pkg == apps.settingsPackage || tile.target.component == null) return
    val selected = updateSelection(homeSelection(apps.profile, apps.all), apps.eligible, tile, show)
    setVisibleApps(apps.profile, selected)
}

internal fun Context.setVisibleApps(profile: Int, selected: List<String>) {
    tvPrefs.edit().putString("visibleApps.$profile", selected.joinToString("|")).apply()
}

// Zero follows everything published by the provider, including later additions.
internal fun TvFeed.forHome(limit: Int): TvFeed =
    if (limit <= 0 || limit >= tiles.size || key == "apps") this else copy(tiles = tiles.take(limit))
