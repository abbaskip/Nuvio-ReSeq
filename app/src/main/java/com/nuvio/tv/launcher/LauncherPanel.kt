package com.nuvio.tv.launcher

import android.content.*
import android.provider.Settings
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.*
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.ConnectViewModel
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.navigation.LocalTvLayoutPreferences
import com.nuvio.tv.ui.screens.settings.*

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
    var recommendationsOpen by rememberSaveable(p) { mutableStateOf(false) }
    var restoreMenuFocus by remember { mutableStateOf(false) }
    val launcherState = rememberLazyListState()
    var showChannels by remember(p) { mutableStateOf(false) }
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
    val layout = LocalTvLayoutPreferences.current
    val layoutViewModel: TvLayoutViewModel = hiltViewModel()
    val listingsAllowed = c.checkSelfPermission(LISTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val data = rememberApps(true, (rowsOnly || recommendationsOpen) && (showChannels || listingsAllowed || c.flag("channels.$p")))
    val apps = rememberHomeApps(p, homeRows = layout.homeRows)
    val first = if (focus != null) Modifier.focusRequester(focus) else Modifier
    val prefs = remember(revision) { c.tvPrefs.all }
    val enabled = prefs["home"] == true
    val showPill = prefs[NOTIFICATION_PILL] != false
    val notificationAccess = !rowsOnly && rememberNotificationAccess()
    val needsAccess = enabled && p == 1 && showPill && !notificationAccess
    val dashboard = remember(revision) { c.hasGoogleTvDashboard() }
    val openGoogleHome = rememberGoogleHomeAction()
    var setup by remember { mutableStateOf(false) }
    var explainNotifications by rememberSaveable { mutableStateOf(false) }
    var offerOverride by remember { mutableStateOf(false) }
    fun checkHome() {
        revision++
        if (!c.flag("home")) return
        if (HomeMode.current(c) == c.packageName) {
            explainNotifications = showPill && !c.hasNotificationAccess()
            return
        }
        if (!c.flag("override")) offerOverride = true
        else if (TvKeys.active == null) setup = true
        else explainNotifications = showPill && !c.hasNotificationAccess()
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
            else explainNotifications = showPill && !c.hasNotificationAccess()
        }) { Text("Use Home override") } },
        dismissButton = { TextButton({ offerOverride = false }) { Text("Cancel") } }
    )
    if (setup) NavigationSetup { setup = false }
    if (explainNotifications && needsAccess && !setup && !offerOverride) AlertDialog(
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
    preview?.let { feed ->
        NuvioDialog(onDismiss = { preview = null }, title = "Preview", width = 760.dp, usePlatformDefaultWidth = false) {
            TileRow(feed, apps)
            MenuAction("Close") { preview = null }
        }
    }

    fun LazyListScope.recommendationRows() {
        val feedSize = prefs["recommendationSize.$p"] as? Int ?: 100
        item("feed-size") {
            SizePreference("App recommendation size", "Size of posters in app recommendation rows relative to Continue Watching.", feedSize) {
                c.tvPrefs.edit().putInt("recommendationSize.$p", it).apply()
            }
        }
        if (data.feeds.isNotEmpty() || prefs["channels.$p"] == true) {
            item("feed-radius") { CornerPreference("Recommendation corner rounding", "recommendationCorners.$p", apps.recommendationCorners) }
        }
        val ordered = (prefs["rowOrder.$p"] as? String)?.split('|').orEmpty()
        val sources = data.feeds.sortedBy { feed ->
            ordered.indexOf(feed.placementKey).takeIf { it >= 0 }
                ?: ordered.indexOf(feed.key).takeIf { it >= 0 } ?: Int.MAX_VALUE
        }
        sources.forEach { feed ->
            val limit = prefs["limit.$p.${feed.key}"] as? Int ?: 0
            val shown = feed.forHome(limit)
            item(feed.key) {
                SettingsToggleRow(
                    title = stringResource(R.string.tv_recommendations_show_home),
                    subtitle = stringResource(R.string.tv_recommendations_count, feed.title, shown.tiles.size, feed.tiles.size),
                    checked = c.showsHomeRecommendation(p, feed, layout.homeRows),
                    onToggle = { layoutViewModel.update {
                        it.withHomeRecommendation(feed.placementKey, !c.showsHomeRecommendation(p, feed, it.homeRows))
                    } }
                )
            }
            if (!rowsOnly) item("apps.${feed.key}") {
                SettingsToggleRow(
                    title = stringResource(R.string.tv_recommendations_show_apps),
                    subtitle = feed.title,
                    checked = layout.showsAppRecommendation(feed.placementKey),
                    onToggle = { layoutViewModel.update {
                        it.withAppRecommendation(feed.placementKey, !it.showsAppRecommendation(feed.placementKey))
                    } }
                )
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
    }

    if (recommendationsOpen) {
        BackHandler {
            recommendationsOpen = false
            restoreMenuFocus = true
        }
        val entry = focus ?: remember { FocusRequester() }
        Column(Modifier.fillMaxSize()) {
            SettingsDetailHeader(stringResource(R.string.tv_recommendations_title), data.listings)
            LazyColumn(
                modifier = Modifier.fillMaxSize().focusRequester(entry),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(12.dp)
            ) { recommendationRows() }
        }
        LaunchedEffect(entry) { entry.requestFocus() }
        return
    }

    LazyColumn(Modifier.fillMaxSize(), state = launcherState, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(12.dp)) {
        if (!rowsOnly) {
            item {
                SettingsToggleRow("Use ReSeq as TV launcher",
                    if (!needsAccess) state else "$state · The bell needs notification access.", enabled, {
                    if (enabled) HomeMode.disable(c) else {
                        HomeMode.enable(c, p)
                        configureHome()
                    }
                }, if (p == 1) first else Modifier, enabled = p == 1)
            }
            if (enabled && p == 1) item("notification_pill") {
                SettingsToggleRow("Show notification pill", "Show the notification bell on Home for all profiles. Android notification access stays unchanged.",
                    showPill, { c.flagSet(NOTIFICATION_PILL, !showPill) })
            }
            if (enabled && p == 1 && showPill) item("notification_access") {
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
                        needsAccess -> "Set up Accessibility and notification access with ADB."
                        connected -> "Connected · Manage Accessibility permissions"
                        else -> "Set up Accessibility or fix a switch that turns off."
                    },
                    modifier = if (p != 1 && !dashboard) first else Modifier,
                    onClick = {
                        if (connected && !needsAccess) c.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        else setup = true
                    })
            }
            item("restart_reseq") { RestartReSeqRow() }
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
        if (!rowsOnly) item("in-apps-search") {
            AppSearchSettings(p, data.apps - hiddenApps.toSet(), prefs)
        }
        item("tile-size") {
            SizePreference("App tile size", "Size of app shortcuts relative to Continue Watching.", appSize) {
                c.tvPrefs.edit().putInt("tileSize.$p", it).apply()
            }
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
            item("icon-pack") { PackPreference(p, prefs["iconPack.$p"] as? String) }
            item("app-shape") {
                SettingsActionRow("App icon shape", "Applies to shortcuts on this TV profile.",
                    value = if (circles) "Circles" else "Rectangles",
                    onClick = { c.flagSet("circles.$p", !circles) })
            }
            if (!circles) item("app-radius") { CornerPreference("App corner rounding", "corners.$p", apps.corners) }
        }
        item("get-recommendations") {
            val menuFocus = remember { FocusRequester() }
            SettingsActionRow(
                title = stringResource(R.string.tv_recommendations_title),
                subtitle = if (rowsOnly) "Choose which rows appear on Home."
                    else stringResource(R.string.tv_recommendations_placement),
                value = if (rowsOnly) data.listings else null,
                modifier = Modifier.focusRequester(menuFocus),
                onClick = {
                    if (!rowsOnly) recommendationsOpen = true
                    if (listingsAllowed) showChannels = true else permission.launch(LISTINGS)
                }
            )
            if (restoreMenuFocus) LaunchedEffect(Unit) {
                menuFocus.requestFocus()
                restoreMenuFocus = false
            }
        }
        if (rowsOnly) recommendationRows()
        if (!rowsOnly) {
            item("streaming-apps") {
                if (managedByAddon) Text("Streaming apps are managed by your existing WatchHub add-on.")
                else SettingsToggleRow("Streaming apps", "Check WatchHub and enabled In apps catalogues for installed services in Sources.",
                    includeApps, { streaming.toggle(!includeApps) })
            }
            item("offer-filters") { OfferFilterSettings(streaming) }
            item {
                val deviceRegion = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].country
                val region = prefs["region.$p"] as? String ?: deviceRegion
                SettingsActionRow("Streaming region", "Use Australia or the device region for international app catalogues and offer filters.", value = region, onClick = {
                    c.tvPrefs.edit().putString("region.$p", if (region == "AU") deviceRegion else "AU").apply()
                })
            }
            item { ConnectOptions(vm) }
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
