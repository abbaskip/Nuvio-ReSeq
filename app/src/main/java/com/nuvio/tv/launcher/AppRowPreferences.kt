@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nuvio.tv.launcher

import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable internal fun VisibleAppSettings(apps: HomeApps) {
    val c = LocalContext.current
    var open by remember(apps.profile) { mutableStateOf(false) }
    val count = apps.visible.size
    val eligible = apps.eligible
    SettingsActionRow("Choose visible apps", "Choose exactly which apps appear on Home.",
        value = "$count of ${eligible.size}", onClick = { open = true })
    if (open) NuvioDialog(onDismiss = { open = false }, title = "Choose visible apps",
        subtitle = "$count selected · Changes are saved immediately. Press Back when finished.",
        width = 600.dp, usePlatformDefaultWidth = false) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides DialogScroll) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MenuAction("Show all", Modifier.weight(1f)) { c.setVisibleApps(apps.profile, eligible.map { it.id }) }
                    MenuAction("Clear selection", Modifier.weight(1f)) { c.setVisibleApps(apps.profile, emptyList()) }
                }
                eligible.forEach { tile ->
                    key(tile.id) {
                        val shown = apps.shows(tile)
                        SettingsToggleRow(tile.label, null, shown, { c.setHomeVisibility(apps, tile, !shown) })
                    }
                }
                MenuAction("Done") { open = false }
            }
        }
    }
}

@Composable internal fun TileSizePreference(title: String, size: Int, save: (Int) -> Unit) {
    SettingsActionRow(title, "Select to cycle through sizes relative to Continue Watching.",
        value = if (size == 100) "Match Continue Watching" else "$size%", onClick = {
            val sizes = listOf(60, 75, 90, 100, 110, 125)
            save(sizes[(sizes.indexOf(size) + 1) % sizes.size])
        })
}

@Composable internal fun CornerPreference(title: String, preference: String, radius: Int) {
    val c = LocalContext.current
    SettingsActionRow(title, "Select to cycle through corner sizes.",
        value = if (radius == 0) "Square" else "$radius dp", onClick = {
            val sizes = listOf(0, 4, 9, 16, 24, 32)
            c.tvPrefs.edit().putInt(preference, sizes[(sizes.indexOf(radius) + 1) % sizes.size]).apply()
        })
}

@Composable internal fun RecommendationCount(profile: Int, feed: TvFeed, limit: Int) {
    val c = LocalContext.current
    var open by remember(profile, feed.key) { mutableStateOf(false) }
    SettingsActionRow("Recommendations per row", feed.title,
        value = if (limit > 0) "Up to $limit" else "All available", onClick = { open = true })
    if (open) NuvioDialog(onDismiss = { open = false }, title = feed.title,
        subtitle = "${feed.tiles.size} titles available now. This limit applies only to this row.") {
        CompositionLocalProvider(LocalBringIntoViewSpec provides DialogScroll) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                for (count in listOf(0, 5, 10, 15, 20, 30, 40, 50, 75, 100)) {
                    val label = if (count == 0) "All available" else "Up to $count"
                    MenuAction(if (count == limit) "$label  ·  Selected" else label) {
                        c.tvPrefs.edit().putInt("limit.$profile.${feed.key}", count).apply()
                        open = false
                    }
                }
            }
        }
    }
}

@Composable internal fun HiddenAppsDialog(profile: Int, hidden: List<TvTile>, close: () -> Unit) {
    val c = LocalContext.current
    NuvioDialog(onDismiss = close, title = "Hidden apps",
        subtitle = if (hidden.isEmpty()) "No hidden apps on this profile."
            else "Restore an app to All apps and search. Choose visible apps to change your Home row.") {
        CompositionLocalProvider(LocalBringIntoViewSpec provides DialogScroll) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                hidden.forEach { tile ->
                    key(tile.id) {
                        MenuAction("Unhide ${tile.label}") {
                            val edit = c.tvPrefs.edit()
                            tile.keys().forEach { edit.remove("hidden.$profile.$it") }
                            edit.apply()
                            close()
                        }
                    }
                }
                MenuAction("Back", click = close)
            }
        }
    }
}
