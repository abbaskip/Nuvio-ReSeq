@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nuvio.tv.launcher

import android.content.*
import android.database.ContentObserver
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import com.nuvio.tv.domain.model.HomeRowsPreferences
import com.nuvio.tv.ui.navigation.LocalTopNavigationContentGutter
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.conflate

internal const val LISTINGS = "android.permission.READ_TV_LISTINGS"
internal data class TvTile(val id: String, val label: String, val pkg: String, val target: Intent,
    val art: String? = null, val imdb: String? = null, val kind: String? = null,
    val aliases: Set<String> = emptySet()) {
    fun matches(key: String) = key == id || key in aliases
    fun keys() = aliases + id
}

// A TV and phone activity can share the same application label (for example 7plus).
// Match only across categories. Separate TV actions, music labels and packages survive.
internal fun mergeLaunchTargets(tv: List<TvTile>, standard: List<TvTile>): List<TvTile> {
    fun TvTile.identity() = pkg to label.trim().lowercase()
    val seen = tv.mapTo(mutableSetOf()) { it.id }
    val extra = standard.filter { seen.add(it.id) }
    val tvNames = tv.mapTo(mutableSetOf()) { it.identity() }
    val aliases = extra.groupBy { it.identity() }
    val preferred = tv.distinctBy { it.id }.map { tile ->
        if (!tvNames.remove(tile.identity())) tile
        else tile.copy(aliases = aliases[tile.identity()].orEmpty().mapTo(mutableSetOf()) { it.id })
    }
    val consumed = preferred.flatMapTo(mutableSetOf()) { it.aliases }
    return (preferred + extra.filterNot { it.id in consumed }).sortedBy { it.label.lowercase() }
}
internal data class TvFeed(
    val key: String,
    val title: String,
    val tiles: List<TvTile>,
    val preferNuvio: Boolean = false,
    val placementKey: String = key
)
internal data class Apps(val apps: List<TvTile> = emptyList(), val feeds: List<TvFeed> = emptyList(),
    val listings: String = "No channels available")
internal fun Context.favourites(profile: Int, targets: List<TvTile> = emptyList()) =
    tvPrefs.getString("fav.$profile", null)?.split('|')?.filter(String::isNotBlank)
        ?.map { key -> targets.firstOrNull { it.matches(key) }?.id ?: key }?.distinct().orEmpty()
internal fun Context.installed(): List<TvTile> {
    val pm = packageManager
    fun targets(category: String): List<TvTile> {
        val base = Intent(Intent.ACTION_MAIN).addCategory(category)
        return pm.queryIntentActivities(base, 0).mapNotNull { info ->
            val a = info.activityInfo
            if (!a.exported || a.packageName == packageName) return@mapNotNull null
            val component = ComponentName(a.packageName, a.name)
            TvTile(component.flattenToString(), info.loadLabel(pm).toString(), a.packageName,
                Intent(base).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        }
    }
    return mergeLaunchTargets(targets(Intent.CATEGORY_LEANBACK_LAUNCHER), targets(Intent.CATEGORY_LAUNCHER))
}

private fun Context.readRecommendations(apps: List<TvTile>): Apps {
    if (Build.VERSION.SDK_INT < 26) return Apps(apps)
    val feeds = mutableListOf<TvFeed>()
    val names = apps.associate { it.pkg to it.label }
    // Watch Next is only a list of provider shortcuts. Never convert it to progress or history.
    runCatching {
        val suggestions = linkedMapOf<String,MutableList<TvTile>>()
        contentResolver.query(Uri.parse("content://android.media.tv/watch_next_program"),
            arrayOf("_id","package_name","title","intent_uri","poster_art_uri","content_id","type"),null,null,null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val pkg = cursor.getString(1)?.takeIf { it in names } ?: continue
                val title = cursor.getString(2) ?: continue
                val raw = cursor.getString(3) ?: continue
                val data = runCatching { Intent.parseUri(raw,Intent.URI_INTENT_SCHEME).data }.getOrNull() ?: continue
                if (data.scheme in listOf(null,"file","content","javascript","intent")) continue
                val tiles = suggestions.getOrPut(pkg) { mutableListOf() }
                tiles += TvTile("next:$pkg:${cursor.getLong(0)}",title,pkg,
                    Intent(Intent.ACTION_VIEW,data).setPackage(pkg),cursor.getString(4)?.takeIf {
                        it.startsWith("https://") || it.startsWith("content://")
                    }, cursor.getString(5)?.takeIf { it.matches(Regex("tt[0-9]{7,10}")) },
                    when (cursor.getString(6)) { "0" -> "movie"; "1" -> "series"; else -> null })
            }
        }
        suggestions.forEach { (pkg,tiles) -> feeds += TvFeed("next.$pkg","${names[pkg]} · Watch Next",tiles) }
    }
    try {
        contentResolver.query(Uri.parse("content://android.media.tv/channel"), arrayOf("_id","package_name","display_name"),
            null, null, null)?.use { rows ->
            while (rows.moveToNext()) {
                val id = rows.getLong(0)
                val pkg = rows.getString(1)
                val name = names[pkg] ?: continue
                val tiles = mutableListOf<TvTile>()
                contentResolver.query(Uri.parse("content://android.media.tv/preview_program?channel=$id"),
                    arrayOf("_id","title","intent_uri","poster_art_uri","content_id","type","package_name","channel_id"),
                    null,null,null)?.use { programs ->
                    while (programs.moveToNext()) {
                        if (programs.getString(6) != pkg || programs.getLong(7) != id) continue
                        val title = programs.getString(1) ?: continue
                        val raw = programs.getString(2) ?: continue
                        val data = runCatching { Intent.parseUri(raw, Intent.URI_INTENT_SCHEME).data }.getOrNull() ?: continue
                        if (data.scheme in listOf(null,"file","content","javascript","intent")) continue
                        val link = Intent(Intent.ACTION_VIEW, data).setPackage(pkg)
                        val imdb = programs.getString(4)?.takeIf { it.matches(Regex("tt[0-9]{7,10}")) }
                        val kind = when (programs.getString(5)) { "0" -> "movie"; "1" -> "series"; else -> null }
                        tiles += TvTile("$pkg:$id:${programs.getLong(0)}", title, pkg, link,
                            programs.getString(3)?.takeIf { it.startsWith("https://") || it.startsWith("content://") }, imdb, kind)
                    }
                }
                val channelName = rows.getString(2)?.trim()?.takeIf { it.isNotEmpty() }
                val key = "feed.$pkg.$id"
                if (tiles.isNotEmpty()) feeds += TvFeed(key, listOfNotNull(name, channelName).distinct().joinToString(" · "), tiles,
                    placementKey = channelName?.let { recommendationPlacementKey(pkg, it) } ?: key)
            }
        }
    } catch (_: SecurityException) { return Apps(apps, feeds, listings = "TV listings access needed or restricted by Android") }
    catch (_: Exception) { return Apps(apps, feeds, "This TV limits channel access") }
    val uniquePlacements = feeds.groupingBy { it.placementKey }.eachCount()
    val distinctFeeds = feeds.map { if (uniquePlacements[it.placementKey] == 1) it else it.copy(placementKey = it.key) }
    return Apps(apps, distinctFeeds, if (feeds.isEmpty()) "No visible recommendations" else "${feeds.size} channels")
}

@Composable internal fun rememberApps(enabled: Boolean, channels: Boolean): Apps {
    if (!enabled) return Apps()
    val c = LocalContext.current
    val apps by installedApps.tiles.collectAsState()
    val refresh = remember { Channel<Unit>(Channel.CONFLATED) }
    LifecycleResumeEffect(Unit) { refresh.trySend(Unit); onPauseOrDispose {} }
    DisposableEffect(c) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { refresh.trySend(Unit) }
        }
        ContextCompat.registerReceiver(c, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { c.unregisterReceiver(receiver) }
    }
    // Finish the current scan even if more packages change while Android is booting.
    LaunchedEffect(c, refresh) {
        for (event in refresh) {
            if (installedApps.tiles.value.isNotEmpty()) delay(450)
            withContext(Dispatchers.IO) { installedApps.refresh { c.installed() } }
        }
    }

    if (!channels || apps.isEmpty()) return Apps(apps)
    var tick by remember { mutableIntStateOf(0) }
    var recommendations by remember { mutableStateOf(Apps()) }
    DisposableEffect(c) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { tick++ }
        }
        runCatching { c.contentResolver.registerContentObserver(Uri.parse("content://android.media.tv"), true, observer) }
        onDispose { c.contentResolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(c, apps) {
        snapshotFlow { tick }.conflate().collect {
            delay(450)
            recommendations = withContext(Dispatchers.IO) { c.readRecommendations(apps) }
        }
    }
    return recommendations.copy(apps = apps)
}

internal data class HomeApps(val profile: Int, val rows: List<Pair<Int,TvFeed>>, val all: List<TvTile>,
    val details: ((String,String,String) -> Unit)? = null,
    val circles: Boolean = false, val corners: Int = 9,
    val art: Map<String,String> = emptyMap(), val pack: PackIndex? = null, val sizePercent: Int = 100,
    val recommendationSize: Int = 100, val recommendationCorners: Int = 9,
    val settingsPackage: String? = null, val selection: List<String>? = null,
    val hidden: List<TvTile> = emptyList(), val play: ((RecommendationTarget) -> Unit)? = null,
    val checkYouTubeProfile: ((YouTubeProfileCheck) -> Unit)? = null) {
    val eligible get() = all.filterNot { it.pkg == settingsPackage }
    val visible get() = visibleApps(eligible, selection)
    fun shows(tile: TvTile) = tile.pkg != settingsPackage && (selection == null || selection.any(tile::matches))
}
internal val LocalApps = staticCompositionLocalOf { HomeApps(0, emptyList(), emptyList()) }

internal fun Context.showsHomeRecommendation(profile: Int, feed: TvFeed, preferences: HomeRowsPreferences?): Boolean =
    preferences?.recommendationVisibility?.get(feed.placementKey)
        ?: (preferences?.selectedOnly != true && flag("channels.$profile") && flag("${feed.key}.$profile"))

@Composable internal fun rememberHomeApps(
    profile: Int,
    details: ((String, String, String) -> Unit)? = null,
    play: ((RecommendationTarget) -> Unit)? = null,
    dedicated: Boolean = false,
    homeRows: HomeRowsPreferences? = null,
    forSearch: Boolean = false
): HomeApps {
    val c = LocalContext.current
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(c) {
        val observer = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changes++ }
        c.tvPrefs.registerOnSharedPreferenceChangeListener(observer)
        onDispose { c.tvPrefs.unregisterOnSharedPreferenceChangeListener(observer) }
    }
    val enabled = dedicated || if (homeRows?.selectedOnly == true) {
        homeRows.includes(HomeRowsPreferences.APPS)
    } else c.flag("apps.$profile", c.flag("home"))
    val feeds = dedicated || homeRows?.recommendationVisibility?.containsValue(true) == true ||
        (homeRows?.selectedOnly != true && c.flag("channels.$profile"))
    val data = rememberApps(enabled || feeds || forSearch, feeds)
    // Home can scroll back to the top and dispose the original row while YouTube is open.
    val checkProfile = if (feeds && play != null) key(profile) { rememberYouTubeProfileCheck() } else null
    val aliases = remember(data.feeds) {
        data.feeds.filter { it.placementKey != it.key }.associate { it.key to it.placementKey }
    }
    LaunchedEffect(c, profile, aliases, dedicated) {
        if (!dedicated) c.tvPrefs.migrateLauncherRows(profile, aliases)
    }
    val packId = c.tvPrefs.getString("iconPack.$profile", null)
    val pack by produceState<PackIndex?>(null, profile, packId, data.apps, enabled) {
        value = null
        if (enabled && packId != null) value = withContext(Dispatchers.IO) { c.packIndex(packId) }
    }
    return remember(profile, data, changes, details, pack, play, checkProfile, dedicated, homeRows, enabled, feeds) {
        val (hidden, all) = data.apps.partition { tile -> tile.keys().any { c.flag("hidden.$profile.$it") } }
        val selection = c.homeSelection(profile, all)
        val settingsPackage = c.packageManager.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)?.activityInfo?.packageName
        val rows = mutableListOf<TvFeed>()
        if (enabled) {
            val shortcuts = buildList {
                if (dedicated || c.flag("showAllApps.$profile", true)) add(TvTile("all","All apps","",Intent()))
                if (c.hasGoogleTvDashboard() && c.flag("showDashboard.$profile", true)) {
                    add(TvTile(GOOGLE_HOME_TILE,"Google Home","",Intent()))
                }
                addAll(visibleApps(all.filterNot { it.pkg == settingsPackage }, selection))
            }
            val saved = c.tvPrefs.getString("shortcuts.$profile", null)?.split('|').orEmpty()
            if (shortcuts.isNotEmpty()) rows += TvFeed("apps", "Apps", orderedShortcuts(shortcuts, saved))
        }
        if (feeds) data.feeds.filter { dedicated || c.showsHomeRecommendation(profile, it, homeRows) }.forEach { feed ->
            rows += feed.forHome(c.tvPrefs.getInt("limit.$profile.${feed.key}", 0))
                .copy(preferNuvio = c.flag("playInNuvio.$profile.${feed.key}"))
        }
        val placements = c.tvPrefs.launcherRowPlacements(profile)
        val slots = placements.associate { it.key to it.slot }
        val order = placements.map { it.key }
        val placed = if (dedicated) rows.map { 0 to it } else rows.sortedBy { feed ->
            order.indexOf(if (feed.placementKey in slots) feed.placementKey else feed.key)
                .takeIf { it >= 0 } ?: Int.MAX_VALUE
        }.map { (slots[it.placementKey] ?: slots[it.key] ?: 0) to it }.sortedBy { it.first }
        HomeApps(profile, placed, all, details, c.flag("circles.$profile"),
            c.tvPrefs.getInt("corners.$profile", 9).coerceIn(0, 32),
            c.tvPrefs.all.mapNotNull { (key, value) ->
                if (key.startsWith("art.$profile.") && value is String) key.removePrefix("art.$profile.") to value else null
            }.toMap(), pack?.takeIf { it.pkg == packId },
            sizePercent = c.tvPrefs.getInt("tileSize.$profile", 100).coerceIn(60, 125),
            recommendationSize = c.tvPrefs.getInt("recommendationSize.$profile", 100).coerceIn(60, 125),
            recommendationCorners = c.tvPrefs.getInt("recommendationCorners.$profile", 9).coerceIn(0, 32),
            settingsPackage = settingsPackage, selection = selection, hidden = hidden, play = play,
            checkYouTubeProfile = checkProfile)
    }
}

internal fun tileSize(base: DpSize, percent: Int, circle: Boolean): DpSize {
    val scale = percent.coerceIn(60, 125) / 100f
    val height = base.height * scale
    return DpSize(if (circle) height else base.width * scale, height)
}

internal val defaultTileSize = DpSize(220.dp, 124.dp)

@Composable internal fun AppRows(slot: Int, count: Int = Int.MAX_VALUE, base: DpSize = defaultTileSize) {
    val apps = LocalApps.current
    apps.rows.forEach { (position, feed) ->
        if (position.coerceAtMost(count) == slot) key(feed.key) { TileRow(feed, apps, base = base) }
    }
}

@Composable internal fun TileRow(feed: TvFeed, apps: HomeApps, onFocused: ((TvTile) -> Unit)? = null,
    base: DpSize = defaultTileSize, choose: ((TvTile) -> Boolean)? = null) {
    val c = LocalContext.current
    val appTileFocus = com.nuvio.tv.ui.wallpaper.LocalHomeAppTileFocus.current
    var selected by remember { mutableStateOf<TvTile?>(null) }
    var all by remember { mutableStateOf(false) }
    val openGoogleHome = rememberGoogleHomeAction()
    fun launch(tile: TvTile) {
        if (tile.id == GOOGLE_HOME_TILE) return openGoogleHome()
        if (choose?.invoke(tile) == true) return
        if (feed.preferNuvio && apps.play != null) return apps.play.invoke(tile.recommendationTarget())
        if (tile.id == "all") all = true
        else if (!c.openTv(Intent(tile.target))) Toast.makeText(c, "Could not open ${tile.label}", Toast.LENGTH_SHORT).show()
    }
    val inset = LocalTopNavigationContentGutter.current ?: if (onFocused != null) 52.dp else 34.dp
    Column(Modifier.fillMaxWidth()) {
        Text(feed.title, color = NuvioTheme.colors.TextPrimary, modifier = Modifier.padding(start = inset, bottom = 8.dp),
            style = androidx.tv.material3.MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        // The vertical list's leading offset is for row headers. Horizontal focus uses the card inset.
        val startPx = with(LocalDensity.current) { inset.toPx() }
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val horizontal = remember(startPx, rtl) {
            object : BringIntoViewSpec {
                override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                    if (rtl) offset + size - (containerSize - startPx) else offset - startPx
            }
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides horizontal) {
            val state = rememberLazyListState()
            val targets = remember(feed.key) { mutableMapOf<Int, FocusRequester>() }
            // Compose normally compares centres. Enter at the leading visible tile even
            // when two small circles fit underneath the first wide card.
            val entry = if (apps.play == null) Modifier else Modifier.focusProperties {
                onEnter = {
                    if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) {
                        val leading = state.layoutInfo.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset) }
                        runCatching { targets[leading?.index ?: state.firstVisibleItemIndex]?.requestFocus() }
                    }
                }
            }.focusGroup()
            LazyRow(modifier = entry, state = state, contentPadding = PaddingValues(horizontal = inset, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                itemsIndexed(feed.tiles, key = { _, tile -> tile.id }) { index, tile ->
                    val requester = remember { FocusRequester() }
                    DisposableEffect(targets, index, requester) {
                        targets[index] = requester
                        onDispose { if (targets[index] === requester) targets.remove(index) }
                    }
                    var focused by remember { mutableStateOf(false) }
                    val shortcut = tile.target.component != null || tile.pkg.isEmpty()
                    val circle = apps.circles && shortcut
                    val size = tileSize(base, if (shortcut) apps.sizePercent else apps.recommendationSize, circle)
                    Column(Modifier.width(if (circle) size.width.coerceAtLeast(92.dp) else size.width)
                        .focusRequester(requester)
                        .onFocusChanged {
                            focused = it.isFocused
                            if (appTileFocus != null) {
                                val wallpaperFocusKey = "${feed.key}:${tile.id}"
                                if (focused) appTileFocus.value = wallpaperFocusKey
                                else if (appTileFocus.value == wallpaperFocusKey) appTileFocus.value = null
                            }
                            if (it.isFocused) onFocused?.invoke(tile)
                        }
                        .combinedClickable(onClick = { launch(tile) }, onLongClick = { if (feed.key == "apps" || tile.pkg.isNotEmpty()) selected = tile }),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        ShortcutArtwork(tile, apps, focused, size)
                        Text(tile.label, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (focused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary)
                    }
                }
            }
        }
    }
    if (all) AllAppsDialog(apps, ::launch, { selected = it }) { all = false }
    selected?.let { tile ->
        key(apps.profile, tile.id) {
            ShortcutMenu(tile, feed, apps, fromAll = all) { selected = null }
        }
    }
}

@Composable internal fun ShortcutArtwork(tile: TvTile, apps: HomeApps, focused: Boolean,
    size: DpSize = DpSize(128.dp, 72.dp)) {
    val shortcut = tile.target.component != null || tile.pkg.isEmpty()
    val circle = shortcut && apps.circles
    val shape = if (circle) CircleShape else RoundedCornerShape(if (shortcut) apps.corners.dp else apps.recommendationCorners.dp)
    val image = rememberArtwork(tile, apps, circle)
    val height = size.height
    val scale by animateFloatAsState(if (focused) 1.035f else 1f, label = "Shortcut focus")
    val outline = if (focused) Modifier.border(3.dp, NuvioTheme.colors.FocusRing, shape) else Modifier
    Box(Modifier.size(if (circle) height else size.width, height)
        .scale(scale).clip(shape).background(NuvioTheme.colors.BackgroundCard).then(outline),
        contentAlignment = Alignment.Center) {
        TileImage(tile, image, height, circle)
    }
}

@Composable private fun rememberArtwork(tile: TvTile, apps: HomeApps, circle: Boolean): Pair<Any?, Boolean>? {
    val c = LocalContext.current
    val shortcut = tile.target.component != null || tile.pkg.isEmpty()
    val choice = apps.art[tile.id]
    val image by produceState<Pair<Any?, Boolean>?>(null, tile, circle, choice, apps.pack) {
        value = null
        value = if (tile.art != null) tile.art to true else withContext(Dispatchers.IO) {
            if (shortcut) c.customArtwork(tile, choice, apps.pack)?.let { return@withContext it to !circle }
            runCatching {
                val pm = c.packageManager
                val component = tile.target.component
                val banner = if (circle || component == null) null else
                    pm.getActivityBanner(component) ?: pm.getApplicationBanner(tile.pkg)
                val icon = banner ?: component?.let { pm.getActivityIcon(it) }
                    ?: tile.pkg.takeIf { it.isNotEmpty() }?.let { pm.getApplicationIcon(it) }
                icon to (banner != null)
            }.getOrNull()
        }
    }
    return image
}

@Composable private fun TileImage(tile: TvTile, image: Pair<Any?, Boolean>?, height: Dp, circle: Boolean) {
    when (if (image?.first != null) null else tile.id) {
        GOOGLE_HOME_TILE -> Icon(Icons.Filled.Home, null, Modifier.size(height * 0.5f), tint = NuvioTheme.colors.TextPrimary)
        "all" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(3) { Box(Modifier.size(height * 0.11f).background(NuvioTheme.colors.TextPrimary, RoundedCornerShape(2.dp))) }
            } }
        }
        else -> AsyncImage(image?.first, null,
            if (image?.second == true || circle) Modifier.fillMaxSize() else Modifier.size(height * 0.82f),
            contentScale = if (image?.second == true || circle) ContentScale.Crop else ContentScale.Fit)
    }
}

// App recommendations only supply tile art. Prefer the user's wallpaper over enlarging it.
internal fun showAppRowArtwork(
    feedKey: String,
    tileArt: String?,
    wallpaperEnabled: Boolean,
    showShortcutIcons: Boolean = false
): Boolean = !wallpaperEnabled && feedKey != com.nuvio.tv.livetv.home.RECENT_CHANNELS_FEED &&
    (showShortcutIcons || (feedKey != "apps" && tileArt != null))

// Device content owns its backdrop. A cached film still must never appear behind an app.
@Composable internal fun DeviceHero(
    feed: TvFeed, focused: State<TvTile?>, inset: Dp, modifier: Modifier, showArtwork: Boolean = true
) {
    val tile = feed.tiles.firstOrNull { it.id == focused.value?.id } ?: feed.tiles.firstOrNull() ?: return
    val apps = LocalApps.current
    val bg = NuvioTheme.colors.Background
    Box(if (showArtwork) modifier.background(bg) else modifier) {
        if (showArtwork) key(tile.id) {
            Box(Modifier.align(Alignment.TopEnd).fillMaxWidth(0.67f).fillMaxHeight(),
                contentAlignment = Alignment.Center) {
                if (tile.art != null) {
                    AsyncImage(tile.art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Box(Modifier.fillMaxSize().background(NuvioTheme.colors.BackgroundCard), contentAlignment = Alignment.Center) {
                        TileImage(tile, rememberArtwork(tile, apps, false), 160.dp, false)
                    }
                }
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                    0f to bg, 0.44f to Color.Transparent)).background(Brush.verticalGradient(
                    0.72f to Color.Transparent, 1f to bg)))
            }
        }
        Column(Modifier.padding(start = inset, top = 32.dp).fillMaxWidth(0.42f),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tile.label, style = androidx.tv.material3.MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis,
                color = NuvioTheme.colors.TextPrimary)
            Text(feed.title, style = androidx.tv.material3.MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = NuvioTheme.colors.TextSecondary)
            val hint = when {
                tile.id == "all" -> "Browse installed apps. Hold Select to move this shortcut or change its icon."
                tile.id == GOOGLE_HOME_TILE -> GOOGLE_HOME_HINT
                apps.checkYouTubeProfile != null && tile.youTubeProfileCheck() != null ->
                    "Hold Select to check your YouTube profile before playing."
                feed.preferNuvio -> "Play in Nuvio. Hold Select to open the original app."
                tile.imdb != null -> "Hold Select for ReSeq Details, sources and tracking."
                tile.target.component != null -> "Hold Select to move this shortcut, change its icon or remove it from Home."
                else -> "Hold Select to play in Nuvio."
            }
            Text(hint, style = androidx.tv.material3.MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis, color = NuvioTheme.colors.TextPrimary)
        }
    }
}
