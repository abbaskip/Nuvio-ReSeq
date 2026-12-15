package com.nuvio.tv.launcher

import android.content.*
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.*
import com.nuvio.tv.ui.components.ConnectViewModel
import com.nuvio.tv.ui.screens.settings.*
import com.nuvio.tv.ui.screens.addon.CatalogOrderViewModel

@Composable internal fun SearchApps(query: String, details: (String,String,String) -> Unit, vm: ConnectViewModel = hiltViewModel()) {
    val p by vm.profiles.activeProfileId.collectAsStateWithLifecycle()
    val apps = rememberHomeApps(p, details)
    val c = LocalContext.current
    val matches = remember(apps, query) {
        val shortcuts = apps.all.filter { it.label.contains(query, true) }
        val titles = apps.rows.filter { it.second.key != "apps" }.flatMap { it.second.tiles }
            .groupBy { if (it.imdb != null && it.kind != null) "${it.kind}:${it.imdb}" else it.id }
            .values.filter { group -> group.any { it.label.contains(query, true) } }
            .map { group -> group.distinctBy { it.pkg to it.target.data } }
        shortcuts.map { listOf(it) } + titles
    }
    var choice by remember(query, p) { mutableStateOf<String?>(null) }
    if (matches.isNotEmpty()) {
        TileRow(TvFeed("search", "Apps & recommendations", matches.map { it.first() }), apps) { tile ->
            if (tile.imdb == null || tile.kind == null) false else {
                choice = tile.id
                true
            }
        }
    }
    val providers = matches.find { it.first().id == choice } ?: return
    val title = providers.first()
    AlertDialog(onDismissRequest = { choice = null }, title = { Text(title.label) }, text = {
        LazyColumn {
            items(providers) { tile ->
                val app = apps.all.firstOrNull { it.pkg == tile.pkg }?.label ?: tile.pkg
                TextButton({
                    if (c.openTv(Intent(tile.target))) choice = null
                    else android.widget.Toast.makeText(c, "Could not open $app", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("$app · ${tile.label}") }
            }
        }
    }, confirmButton = { TextButton({
        choice = null
        details(requireNotNull(title.imdb), requireNotNull(title.kind), "")
    }) { Text("ReSeq Details and sources") } })
}

@Composable internal fun EditTvRows() {
    var open by remember { mutableStateOf(false) }
    SettingsActionRow("Apps & recommendations", "Set positions for this TV and profile", onClick = { open = true })
    if (open) AlertDialog(onDismissRequest = { open = false }, text = { LauncherPanel(null, rowsOnly = true) },
        confirmButton = { TextButton({ open = false }) { Text("Done") } })
}

@Composable internal fun LauncherPanel(focus: FocusRequester?, rowsOnly: Boolean = false,
    vm: ConnectViewModel = hiltViewModel(), order: CatalogOrderViewModel = hiltViewModel()) {
    val c = LocalContext.current
    val p by vm.profiles.activeProfileId.collectAsStateWithLifecycle()
    val catalogs by order.uiState.collectAsStateWithLifecycle()
    var revision by remember { mutableIntStateOf(0) }
    var placement by remember { mutableStateOf<TvFeed?>(null) }
    var preview by remember { mutableStateOf<TvFeed?>(null) }
    var showChannels by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { showChannels = true; revision++ }
    LifecycleResumeEffect(Unit) {
        HomeMode.finishRestore(c)
        revision++
        onPauseOrDispose {}
    }
    DisposableEffect(c) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        c.tvPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { c.tvPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var state by remember { mutableStateOf(HomeMode.state(c)) }
    val connected by TvKeys.connected.collectAsStateWithLifecycle()
    LaunchedEffect(revision, connected) {
        state = HomeMode.state(c)
        kotlinx.coroutines.delay(650)
        state = HomeMode.state(c)
    }
    val data = rememberApps(true, showChannels || c.flag("channels.$p"))
    val apps = rememberHomeApps(p)
    val first = if (focus != null) Modifier.focusRequester(focus) else Modifier
    val prefs = remember(revision) { c.tvPrefs.all }
    val enabled = prefs["home"] == true
    val dashboard = remember(revision) { c.hasGoogleTvDashboard() }
    val openGoogleHome = rememberGoogleHomeAction()
    var setup by remember { mutableStateOf(false) }
    if (setup) NavigationSetup { setup = false }
    val prior = c.tvPrefs.getString("prior", null) ?: "another installed Home app"
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(12.dp)) {
        if (!rowsOnly) {
            item {
                SettingsToggleRow("Use ReSeq as TV launcher", state, enabled, {
                    if (enabled) HomeMode.disable(c) else HomeMode.enable(c,p)
                }, if (p == 1) first else Modifier, enabled = p == 1)
            }
            item("android_settings") {
                SettingsActionRow("Android Settings", "Open all TV settings, including network, apps and devices.",
                    modifier = if (p != 1) first else Modifier, onClick = { c.tvSettings(Settings.ACTION_SETTINGS) })
            }
            if (dashboard) item("google_home") {
                SettingsActionRow("Google Home", GOOGLE_HOME_HINT, onClick = openGoogleHome)
            }
            item("navigation_setup") {
                SettingsActionRow("ReSeq TV navigation",
                    if (connected) "Connected · Manage Accessibility permissions" else "Set up Accessibility or fix a switch that turns off.",
                    onClick = { if (connected) c.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) else setup = true })
            }
            if (enabled && p == 1) {
                item { SettingsActionRow("Choose default Home", "Android may restrict launcher changes.", onClick = { c.tvSettings(Settings.ACTION_HOME_SETTINGS) }) }
                item { SettingsToggleRow("Override Home button using Accessibility",
                    "Redirects the Home key or the stock Home activity without reading screen contents. Disable competing overrides such as Projectivy in Accessibility. " +
                        if (connected) "Service connected." else "Service inactive.",
                    prefs["override"] == true, {
                        val on = !c.flag("override")
                        c.flagSet("override", on)
                        if (on && TvKeys.active == null) setup = true
                    }) }
                item { SettingsToggleRow("Open ReSeq on startup", if (state == "Default Home") "Android starts its default Home automatically." else "Cold boot fallback where Android permits it.",
                    prefs["boot"] != false, { c.flagSet("boot", !c.flag("boot",true)) }) }
                item { SettingsToggleRow("Return to ReSeq on wake", "Requires ReSeq TV navigation. Skips active audio playback.",
                    prefs["wake"] == true, { c.flagSet("wake", !c.flag("wake")); if (c.flag("wake") && TvKeys.active == null) setup = true }) }
                item { SettingsActionRow("Test Home button", "Open Android Home. Press the remote Home key to test interception.", onClick = { c.openTv(HomeMode.intent()) }) }
            }
            if (p == 1 && (enabled || prefs["restore"] == true)) item {
                SettingsActionRow("Restore previous launcher", "Choose $prior before ReSeq removes its Home entry.", onClick = { HomeMode.disable(c) })
            }
        }
        val ordered = (prefs["rowOrder.$p"] as? String)?.split('|').orEmpty()
        val sources = (listOf(TvFeed("apps","Apps",emptyList())) + data.feeds).sortedBy {
            ordered.indexOf(it.key).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE
        }
        items(sources, key = { it.key }) { feed ->
            val key = "${feed.key}.$p"
            val visible = prefs[key] as? Boolean ?: (feed.key == "apps" && enabled)
            SettingsToggleRow(feed.title, if (feed.key == "apps") "App shortcuts and TV controls. Long press an app for options." else "Show on Home",
                visible, { c.flagSet(key, !visible); if (feed.key != "apps") c.flagSet("channels.$p", true) })
            if (visible) SettingsActionRow("Position · ${feed.title}", slotName(prefs["slot.$p.${feed.key}"] as? Int ?: 0), onClick = { placement = feed })
            if (visible) {
                val stack = apps.rows.filter { it.first == c.tvPrefs.getInt("slot.$p.${feed.key}",0) }.map { it.second.key }
                val index = stack.indexOf(feed.key)
                if (index > 0) SettingsActionRow("Move up · ${feed.title}", "Before the previous row in this position", onClick = {
                    val keys = sources.map { it.key }.toMutableList()
                    keys.remove(feed.key)
                    keys.add(keys.indexOf(stack[index-1]),feed.key)
                    c.tvPrefs.edit().putString("rowOrder.$p", keys.joinToString("|")).apply()
                })
            }
            if (feed.tiles.isNotEmpty()) SettingsActionRow("Preview", feed.tiles.first().label, onClick = { preview = feed })
        }
        if (prefs["apps.$p"] as? Boolean ?: enabled) {
            val circles = prefs["circles.$p"] == true
            item("app-shape") {
                SettingsActionRow("App icon shape", "Applies to shortcuts on this TV profile.",
                    value = if (circles) "Circles" else "Rectangles",
                    onClick = { c.flagSet("circles.$p", !circles) })
            }
            if (!circles) item("app-radius") {
                val radius = prefs["corners.$p"] as? Int ?: 9
                SettingsActionRow("Corner rounding", "Select to cycle through corner sizes.",
                    value = if (radius == 0) "Square" else "$radius dp", onClick = {
                        val sizes = listOf(0, 4, 9, 16, 24, 32)
                        c.tvPrefs.edit().putInt("corners.$p", sizes[(sizes.indexOf(radius) + 1) % sizes.size]).apply()
                    })
            }
        }
        item { SettingsActionRow("Apps & recommendations", data.listings, onClick = {
            if (c.checkSelfPermission(LISTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED) showChannels = true
            else permission.launch(LISTINGS)
        }) }
        items(data.apps.filter { app -> app.keys().any { prefs["hidden.$p.$it"] == true } }) { tile ->
            SettingsActionRow("Unhide ${tile.label}", null, onClick = {
                tile.keys().forEach { c.flagSet("hidden.$p.$it", false) }
            })
        }
        if (!rowsOnly) {
            item {
                val region = prefs["region.$p"] as? String ?: java.util.Locale.getDefault().country
                SettingsActionRow("Streaming region", "Use Australia or device region for add-on country restrictions.", value = region, onClick = {
                    c.tvPrefs.edit().putString("region.$p", if (region == "AU") java.util.Locale.getDefault().country else "AU").apply()
                })
            }
            items(VideoApp.entries.toList()) { app ->
                val key = "offers.$p.${app.pkg}"
                SettingsToggleRow(app.title, "Show external offers from enabled add-ons", prefs[key] != false, { c.flagSet(key,!c.flag(key,true)) })
            }
            item { ConnectOptions(vm) }
        }
    }
    preview?.let { feed -> AlertDialog(onDismissRequest = { preview = null }, text = { TileRow(feed, apps) },
        confirmButton = { TextButton({ preview = null }) { Text("Close") } }) }
    placement?.let { feed ->
        val names = catalogs.items.filterNot { it.isDisabled }.map { it.catalogName }
        AlertDialog(onDismissRequest = { placement = null }, title = { Text(feed.title) }, text = {
            LazyColumn {
                items(listOf(-2,-1,0) + (1 until names.size) + Int.MAX_VALUE) { slot ->
                    TextButton({
                        c.tvPrefs.edit().putInt("slot.$p.${feed.key}",slot).apply()
                        placement = null
                    }) { Text(if (slot in 1 until names.size) "After ${names[slot - 1]}" else slotName(slot)) }
                }
            }
        }, confirmButton = { TextButton({ placement = null }) { Text("Cancel") } })
    }
}

private fun slotName(slot: Int) = when (slot) {
    -2 -> "Above Live TV"
    -1 -> "Above Continue Watching"
    0 -> "Below Continue Watching"
    Int.MAX_VALUE -> "At the bottom"
    else -> "After catalogue $slot"
}

@Composable internal fun RecoveryActions() {
    val c = LocalContext.current
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(2500); show = true }
    if (show) Row(Modifier.fillMaxSize().padding(20.dp), horizontalArrangement = Arrangement.End,
        verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
        Button({ c.tvSettings(Settings.ACTION_SETTINGS) }) { Text("Android Settings") }
        Button({ HomeMode.disable(c) }) { Text("Restore Home") }
    }
}
