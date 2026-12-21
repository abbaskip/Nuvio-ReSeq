package com.nuvio.tv.launcher

import android.content.*
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.*
import com.nuvio.tv.ui.components.ConnectViewModel
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.*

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
    SettingsActionRow("Apps & recommendations", "Choose rows here, then move them in the list below.", onClick = { open = true })
    if (open) NuvioDialog(onDismiss = { open = false }, title = "Apps & recommendations",
        width = 700.dp, usePlatformDefaultWidth = false) {
        Box(Modifier.weight(1f)) { LauncherPanel(null, rowsOnly = true) }
        MenuAction("Done") { open = false }
    }
}

@Composable internal fun LauncherPanel(focus: FocusRequester?, rowsOnly: Boolean = false,
    vm: ConnectViewModel = hiltViewModel()) {
    val c = LocalContext.current
    val streaming: StreamingAppsSettings = hiltViewModel()
    val managedByAddon by streaming.managedByAddon.collectAsStateWithLifecycle(false)
    val includeApps by streaming.enabled.collectAsStateWithLifecycle(false)
    val p by vm.profiles.activeProfileId.collectAsStateWithLifecycle()
    var revision by remember { mutableIntStateOf(0) }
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
    val notificationAccess = !rowsOnly && rememberNotificationAccess()
    val dashboard = remember(revision) { c.hasGoogleTvDashboard() }
    val openGoogleHome = rememberGoogleHomeAction()
    var setup by remember { mutableStateOf(false) }
    var explainNotifications by rememberSaveable { mutableStateOf(false) }
    var offerOverride by remember { mutableStateOf(false) }
    fun checkHome() {
        revision++
        if (!c.flag("home")) return
        if (HomeMode.current(c) == c.packageName) {
            explainNotifications = !c.hasNotificationAccess()
            return
        }
        if (!c.flag("override")) offerOverride = true
        else if (TvKeys.active == null) setup = true
        else explainNotifications = !c.hasNotificationAccess()
    }
    val chooseHome = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        checkHome()
    }
    fun configureHome() {
        val intent = HomeMode.requestDefault(c)
        if (intent == null) checkHome()
        else try {
            chooseHome.launch(intent)
        } catch (_: ActivityNotFoundException) {
            checkHome()
        } catch (_: SecurityException) {
            checkHome()
        }
    }
    if (offerOverride && enabled && p == 1) AlertDialog(
        onDismissRequest = { offerOverride = false },
        title = { Text("Use ReSeq for Home?") },
        text = { Text("This TV still opens another launcher. ReSeq TV navigation can redirect Home and detect when the TV launcher opens. It cannot read screen contents. Android may ask you to enable Accessibility.") },
        confirmButton = { TextButton({
            offerOverride = false
            c.flagSet("override", true)
            if (TvKeys.active == null) setup = true
            else explainNotifications = !c.hasNotificationAccess()
        }) { Text("Use Home override") } },
        dismissButton = { TextButton({ offerOverride = false }) { Text("Cancel") } }
    )
    if (setup) NavigationSetup { setup = false }
    if (explainNotifications && enabled && p == 1 && !setup && !offerOverride) AlertDialog(
        onDismissRequest = { explainNotifications = false },
        title = { Text("Show TV notifications?") },
        text = { Text("Turn on notification access for ReSeq Now Playing to see Android notifications under the bell. Anyone using this TV can read them. You can also enable access later in Launcher settings.") },
        confirmButton = { TextButton({
            explainNotifications = false
            c.tvSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }) { Text("Open notification access") } },
        dismissButton = { TextButton({ explainNotifications = false }) { Text("Later") } }
    )
    val prior = c.tvPrefs.getString("prior", null) ?: "another installed Home app"
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(12.dp)) {
        if (!rowsOnly) {
            item {
                SettingsToggleRow("Use ReSeq as TV launcher",
                    if (notificationAccess) state else "$state · The bell needs notification access.", enabled, {
                    if (enabled) HomeMode.disable(c) else {
                        HomeMode.enable(c, p)
                        configureHome()
                    }
                }, if (p == 1) first else Modifier, enabled = p == 1)
            }
            if (enabled && p == 1) item("notification_access") {
                SettingsActionRow("Notification access",
                    if (notificationAccess) "On · ReSeq Now Playing can show TV notifications under the bell."
                    else "Turn on ReSeq Now Playing to see Android notifications under the bell.",
                    onClick = { c.tvSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) })
            }
            if (dashboard) item("google_home") {
                SettingsActionRow("Google Home", GOOGLE_HOME_HINT, onClick = openGoogleHome,
                    modifier = if (p != 1) first else Modifier)
            }
            item("navigation_setup") {
                SettingsActionRow("ReSeq TV navigation",
                    when {
                        enabled && p == 1 && !notificationAccess -> "Set up Accessibility and notification access with ADB."
                        connected -> "Connected · Manage Accessibility permissions"
                        else -> "Set up Accessibility or fix a switch that turns off."
                    },
                    modifier = if (p != 1 && !dashboard) first else Modifier,
                    onClick = {
                        if (connected && !(enabled && p == 1 && !notificationAccess)) c.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        else setup = true
                    })
            }
            if (enabled && p == 1) {
                item { SettingsActionRow("Choose default Home", "Android may restrict launcher changes.", onClick = {
                    if (state == "Default Home") c.tvSettings(Settings.ACTION_HOME_SETTINGS) else configureHome()
                }) }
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
        val showApps = prefs["apps.$p"] as? Boolean ?: enabled
        val appSize = prefs["tileSize.$p"] as? Int ?: 100
        val feedSize = prefs["recommendationSize.$p"] as? Int ?: 100
        item("apps") {
            SettingsToggleRow("Apps", "Show the Apps row on Home", showApps, { c.flagSet("apps.$p", !showApps) })
        }
        val hiddenApps = data.apps.filter { app -> app.keys().any { prefs["hidden.$p.$it"] == true } }
        item("hidden-apps") {
            var open by remember(p) { mutableStateOf(false) }
            SettingsActionRow("Hidden apps", "Unhide apps to restore them to All apps and search.",
                value = hiddenApps.size.toString(), onClick = { open = true })
            if (open) HiddenAppsDialog(p, hiddenApps) { open = false }
        }
        if (showApps) {
            val circles = prefs["circles.$p"] == true
            item("app-selection") {
                VisibleAppSettings(apps)
            }
            item("all-apps-tile") {
                val show = prefs["showAllApps.$p"] as? Boolean ?: true
                SettingsToggleRow("All apps shortcut", "Show the app browser on Home", show, { c.flagSet("showAllApps.$p", !show) })
            }
            if (dashboard) item("dashboard-tile") {
                val show = prefs["showDashboard.$p"] as? Boolean ?: true
                SettingsToggleRow("Google Home shortcut", "Show the dashboard shortcut on Home", show, { c.flagSet("showDashboard.$p", !show) })
            }
            item("tile-size") {
                TileSizePreference("App tile size", appSize) { next ->
                    c.tvPrefs.edit().putInt("tileSize.$p", next).apply()
                }
            }
            item("icon-pack") { PackPreference(p, prefs["iconPack.$p"] as? String) }
            item("app-shape") {
                SettingsActionRow("App icon shape", "Applies to shortcuts on this TV profile.",
                    value = if (circles) "Circles" else "Rectangles",
                    onClick = { c.flagSet("circles.$p", !circles) })
            }
            if (!circles) item("app-radius") { CornerPreference("App corner rounding", "corners.$p", apps.corners) }
        }
        item("get-recommendations") {
            SettingsActionRow("App recommendations", "Each app supplies its own titles. Switching Nuvio profiles may show the same suggestions.",
                value = data.listings, onClick = {
                    if (c.checkSelfPermission(LISTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED) showChannels = true
                    else permission.launch(LISTINGS)
                })
        }
        if (data.feeds.isNotEmpty() || prefs["channels.$p"] == true) {
            item("feed-size") {
                TileSizePreference("Recommendation tile size", feedSize) {
                    c.tvPrefs.edit().putInt("recommendationSize.$p", it).apply()
                }
            }
            item("feed-radius") { CornerPreference("Recommendation corner rounding", "recommendationCorners.$p", apps.recommendationCorners) }
        }
        val ordered = (prefs["rowOrder.$p"] as? String)?.split('|').orEmpty()
        val sources = data.feeds.sortedBy { feed ->
            ordered.indexOf(feed.placementKey).takeIf { it >= 0 }
                ?: ordered.indexOf(feed.key).takeIf { it >= 0 } ?: Int.MAX_VALUE
        }
        sources.forEach { feed ->
            val key = "${feed.key}.$p"
            val visible = prefs[key] == true
            val limit = prefs["limit.$p.${feed.key}"] as? Int ?: 0
            val shown = feed.forHome(limit)
            item(feed.key) {
                SettingsToggleRow(feed.title, "Show on Home · ${shown.tiles.size} of ${feed.tiles.size} available",
                    visible, { c.tvPrefs.edit().putBoolean(key, !visible).putBoolean("channels.$p", true).apply() })
            }
            item("play.${feed.key}") {
                val playKey = "playInNuvio.$p.${feed.key}"
                val prefer = prefs[playKey] == true
                SettingsToggleRow("Play in Nuvio", "Find sources for ${feed.title}. Hold Select for the original app.",
                    prefer, { c.flagSet(playKey, !prefer) })
            }
            item("limit.${feed.key}") { RecommendationCount(p, feed, limit) }
            item("preview.${feed.key}") {
                SettingsActionRow("Preview", feed.tiles.firstOrNull()?.label, onClick = { preview = shown })
            }
        }
        if (!rowsOnly) {
            item("streaming-apps") {
                if (managedByAddon) Text("Streaming apps are managed by your existing WatchHub add-on.")
                else SettingsToggleRow("Streaming apps", "Include app offers in Sources. WatchHub checks availability by IMDb ID.",
                    includeApps, { streaming.toggle(!includeApps) })
            }
            item("offer-filters") { OfferFilterSettings(streaming) }
            item {
                val deviceRegion = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].country
                val region = prefs["region.$p"] as? String ?: deviceRegion
                SettingsActionRow("Streaming region", "Use Australia or device region for add-on country restrictions.", value = region, onClick = {
                    c.tvPrefs.edit().putString("region.$p", if (region == "AU") deviceRegion else "AU").apply()
                })
            }
            if (prefs["subscribedOnly.$p"] != true) items(VideoApp.entries.toList()) { app ->
                val key = "offers.$p.${app.pkg}"
                SettingsToggleRow(app.title, "Show this service in Sources", prefs[key] != false, { c.flagSet(key,!c.flag(key,true)) })
            }
            item { ConnectOptions(vm) }
        }
    }
    preview?.let { feed ->
        NuvioDialog(onDismiss = { preview = null }, title = "Preview", width = 760.dp, usePlatformDefaultWidth = false) {
            TileRow(feed, apps)
            MenuAction("Close") { preview = null }
        }
    }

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
