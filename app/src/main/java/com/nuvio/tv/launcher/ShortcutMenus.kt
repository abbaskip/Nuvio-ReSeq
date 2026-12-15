@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.launcher

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.theme.NuvioTheme

internal fun orderedShortcuts(tiles: List<TvTile>, saved: List<String>): List<TvTile> =
    tiles.sortedBy { tile -> saved.indexOfFirst(tile::matches).takeIf { it >= 0 } ?: Int.MAX_VALUE }

internal fun moveShortcut(tiles: List<TvTile>, id: String, position: Int): List<TvTile> {
    val index = tiles.indexOfFirst { it.id == id }
    if (index < 0) return tiles
    return tiles.toMutableList().apply { add(position.coerceIn(indices), removeAt(index)) }
}

@Composable internal fun MenuAction(label: String, modifier: Modifier = Modifier, click: () -> Unit) {
    SettingsDialogActionButton(label, onClick = click, modifier = modifier.fillMaxWidth())
}

@Composable internal fun AllAppsDialog(apps: HomeApps, launch: (TvTile) -> Unit,
    options: (TvTile) -> Unit, close: () -> Unit) {
    NuvioDialog(onDismiss = close, title = "All apps", subtitle = "Choose an app or manage its shortcut.") {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            contentPadding = PaddingValues(8.dp)) {
            items(apps.all, key = { it.id }) { tile ->
                Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                    SettingsDialogActionButton(tile.label, { launch(tile) }, modifier = Modifier.weight(1f))
                    SettingsDialogActionButton("Options", { options(tile) })
                }
            }
            item { MenuAction("Close", click = close) }
        }
    }
}

private enum class MenuPage { OPTIONS, MOVE, ICON }

@Composable internal fun ShortcutMenu(tile: TvTile, feed: TvFeed, apps: HomeApps, fromAll: Boolean, close: () -> Unit) {
    val c = LocalContext.current
    val p = apps.profile
    val fav = c.favourites(p, apps.all).toMutableList()
    val index = fav.indexOf(tile.id)
    var page by remember { mutableStateOf(MenuPage.OPTIONS) }
    fun save() {
        c.tvPrefs.edit().putString("fav.$p", fav.joinToString("|")).apply()
        close()
    }
    when (page) {
        MenuPage.ICON -> IconChoiceDialog(tile, p, close)
        MenuPage.MOVE -> MoveShortcutDialog(tile, feed.tiles, apps, close)
        MenuPage.OPTIONS -> NuvioDialog(onDismiss = close, title = tile.label, subtitle = feed.title,
            contentSpacing = NuvioTheme.spacing.sm) {
            val first = remember { FocusRequester() }
            val actions = mutableListOf<Pair<String, () -> Unit>>()
            if (!fromAll && feed.key == "apps" && feed.tiles.size > 1) {
                actions += "Move shortcut" to { page = MenuPage.MOVE }
            }
            if (tile.target.component != null || tile.pkg.isEmpty()) {
                actions += "Change icon" to { page = MenuPage.ICON }
            }
            if (tile.target.component != null) {
                actions += (if (index < 0) "Add to favourites" else "Remove favourite") to {
                    if (index < 0) fav.add(tile.id) else fav.removeAt(index)
                    save()
                }
            }
            if (tile.imdb != null && tile.kind != null && apps.details != null) {
                actions += "ReSeq Details and sources" to { close(); apps.details.invoke(tile.imdb, tile.kind, "") }
            }
            if (tile.target.component != null) {
                actions += "Hide" to { c.flagSet("hidden.$p.${tile.id}", true); fav.remove(tile.id); save() }
            }
            if (tile.pkg.isNotEmpty()) {
                actions += "App info" to {
                    close()
                    c.openTv(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${tile.pkg}")))
                    Unit
                }
            }
            LazyColumn(contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                itemsIndexed(actions) { i, action ->
                    MenuAction(action.first, if (i == 0) Modifier.focusRequester(first) else Modifier, action.second)
                }
            }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        }
    }
}

@Composable private fun MoveShortcutDialog(tile: TvTile, tiles: List<TvTile>, apps: HomeApps, close: () -> Unit) {
    val c = LocalContext.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val ids = tiles.map { it.id }
    var position by remember(ids) { mutableIntStateOf(ids.indexOf(tile.id)) }
    if (position < 0) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val preview = moveShortcut(tiles, tile.id, position)
    val requester = remember { FocusRequester() }
    NuvioDialog(onDismiss = close, title = "Move ${tile.label}",
        subtitle = "Left and right to move · OK to save · Back to cancel", usePlatformDefaultWidth = false) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (index in position - 1..position + 1) {
                val item = preview.getOrNull(index)
                Column(Modifier.width(144.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (item != null) {
                        key(item.id) { ShortcutArtwork(item, apps, index == position) }
                        Text(item.label, modifier = Modifier.padding(top = 8.dp),
                            color = if (index == position) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        MenuAction("Save position · ${position + 1} of ${tiles.size}", Modifier.focusRequester(requester)
            .onPreviewKeyEvent { event ->
                val direction = when (event.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) {
                    position = (position + if (rtl) -direction else direction).coerceIn(tiles.indices)
                }
                true
            }) {
            val p = apps.profile
            val fav = c.favourites(p, apps.all)
            val order = preview.map { it.id }
            val edit = c.tvPrefs.edit().putString("shortcuts.$p", order.joinToString("|"))
            if (fav.isNotEmpty()) {
                val sorted = order.filter { it in fav } + fav.filterNot { it in order }
                edit.putString("fav.$p", sorted.joinToString("|"))
            }
            edit.apply()
            close()
        }
        LaunchedEffect(Unit) { requester.requestFocus() }
    }
}
