@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.launcher

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable internal fun PackPreference(profile: Int, current: String?) {
    val c = LocalContext.current
    var show by remember(profile) { mutableStateOf(false) }
    val label = remember(current) {
        current?.let { runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(it,0)).toString() }.getOrNull() }
    }
    SettingsActionRow("Icon pack", "Apply matching icons to this profile. Hold Select on an app to override its icon.",
        value = label ?: "Original", onClick = { show = true })
    if (show) IconChoiceDialog(null, profile) { show = false }
}

@Composable internal fun IconChoiceDialog(tile: TvTile?, profile: Int, close: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<IconPack?>(null) }
    var importing by remember { mutableStateOf(false) }
    val packs by produceState<List<IconPack>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { c.iconPacks() }.getOrDefault(emptyList()) }
    }
    fun applyIcon(choice: String?) {
        if (tile == null) c.tvPrefs.edit().putString("iconPack.$profile", choice).apply()
        else c.saveIcon(profile, tile, choice)
        close()
    }
    fun failure() { Toast.makeText(c, "Could not load this image. Try a different picture or icon pack.", Toast.LENGTH_LONG).show() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && tile != null) {
            importing = true
            scope.launch {
                val loaded = withContext(Dispatchers.IO) { runCatching { c.importIcon(uri, profile, tile) }.isSuccess }
                importing = false
                if (loaded) close() else failure()
            }
        }
    }
    val pack = selected
    if (pack != null && tile != null) {
        val index by produceState<PackIndex?>(null, pack) {
            value = withContext(Dispatchers.IO) { c.packIndex(pack.pkg) }
        }
        val names = index?.icons.orEmpty()
        val initial = remember(pack) { FocusRequester() }
        NuvioDialog(onDismiss = { selected = null }, title = pack.name,
            subtitle = if (index == null) "Loading icons…" else if (names.isEmpty()) "No compatible icons found." else tile.label,
            width = 700.dp, usePlatformDefaultWidth = false) {
            if (names.isEmpty()) MenuAction("Back") { selected = null }
            else LazyVerticalGrid(columns = GridCells.Adaptive(110.dp),
                modifier = Modifier.focusRequester(initial),
                contentPadding = PaddingValues(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(names, key = { it }) { name ->
                    val art by produceState<Any?>(null, pack.pkg, name) {
                        value = withContext(Dispatchers.IO) { c.packDrawable(pack.pkg, name) }
                    }
                    var focus by remember { mutableStateOf(false) }
                    val shape = NuvioTheme.radii.md
                    val rounded = androidx.compose.foundation.shape.RoundedCornerShape(shape)
                    Column(Modifier.clip(rounded).background(NuvioTheme.colors.BackgroundCard)
                        .border(if (focus) 3.dp else 0.dp, if (focus) NuvioTheme.colors.FocusRing else NuvioTheme.colors.Border, rounded)
                        .onFocusChanged { focus = it.isFocused }
                        .clickable { applyIcon("${pack.pkg}/$name") }.padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        AsyncImage(art, name, Modifier.height(64.dp).fillMaxWidth())
                        Text(name.replace('_',' '), maxLines = 1, overflow = TextOverflow.Ellipsis, color = NuvioTheme.colors.TextPrimary)
                    }
                }
            }
            LaunchedEffect(names.isNotEmpty()) {
                if (names.isNotEmpty()) {
                    withFrameNanos { }
                    runCatching { initial.requestFocus() }
                }
            }
        }
        return
    }
    NuvioDialog(onDismiss = close, title = tile?.label ?: "Icon pack",
        subtitle = when {
            importing -> "Saving picture…"
            packs == null -> "Checking installed icon packs…"
            packs.isNullOrEmpty() -> "No compatible icon packs installed on this TV."
            tile == null -> "Use matching icons from an installed pack. Other apps keep their original artwork."
            else -> "Choose a picture or select an icon from a pack."
        }) {
        LazyColumn(contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            if (tile != null) {
                item { MenuAction("Choose picture") { if (!importing) runCatching { picker.launch("image/*") }.onFailure { failure() } } }
                item { MenuAction("Use profile default") { applyIcon(null) } }
            }
            item { MenuAction("Original artwork") { applyIcon(if (tile == null) null else "original") } }
            items(packs.orEmpty(), key = { it.pkg }) { entry ->
                MenuAction(entry.name) { if (tile == null) applyIcon(entry.pkg) else selected = entry }
            }
        }
    }
}
