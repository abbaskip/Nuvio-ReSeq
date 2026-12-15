package com.nuvio.tv.launcher

import android.content.*
import android.database.ContentObserver
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Home
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.*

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
internal data class TvFeed(val key: String, val title: String, val tiles: List<TvTile>)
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

private fun Context.readApps(channels: Boolean): Apps {
    val apps = installed()
    if (!channels || Build.VERSION.SDK_INT < 26) return Apps(apps)
    val feeds = mutableListOf<TvFeed>()
    val names = apps.associate { it.pkg to it.label }
    // Watch Next is only a list of provider shortcuts. Never convert it to progress or history.
    runCatching {
        val suggestions = linkedMapOf<String,MutableList<TvTile>>()
        contentResolver.query(Uri.parse("content://android.media.tv/watch_next_program"),
            arrayOf("_id","package_name","title","intent_uri","poster_art_uri"),null,null,null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val pkg = cursor.getString(1)?.takeIf { it in names } ?: continue
                val title = cursor.getString(2) ?: continue
                val raw = cursor.getString(3) ?: continue
                val data = runCatching { Intent.parseUri(raw,Intent.URI_INTENT_SCHEME).data }.getOrNull() ?: continue
                if (data.scheme in listOf(null,"file","content","javascript","intent")) continue
                val tiles = suggestions.getOrPut(pkg) { mutableListOf() }
                if (tiles.size < 40) tiles += TvTile("next:$pkg:${cursor.getLong(0)}",title,pkg,
                    Intent(Intent.ACTION_VIEW,data).setPackage(pkg),cursor.getString(4)?.takeIf {
                        it.startsWith("https://") || it.startsWith("content://")
                    })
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
                    while (tiles.size < 40 && programs.moveToNext()) {
                        if (programs.getString(6) != pkg || programs.getLong(7) != id) continue
                        val title = programs.getString(1) ?: continue
                        val raw = programs.getString(2) ?: continue
                        val data = runCatching { Intent.parseUri(raw, Intent.URI_INTENT_SCHEME).data }.getOrNull() ?: continue
                        if (data.scheme in listOf(null,"file","content","javascript","intent")) continue
                        val link = Intent(Intent.ACTION_VIEW, data).setPackage(pkg)
                        val imdb = programs.getString(4)?.takeIf { it.matches(Regex("tt[0-9]{7,10}")) }
                        val kind = when (programs.getInt(5)) { 0 -> "movie"; 1 -> "series"; else -> null }
                        tiles += TvTile("$pkg:$id:${programs.getLong(0)}", title, pkg, link,
                            programs.getString(3)?.takeIf { it.startsWith("https://") || it.startsWith("content://") }, imdb, kind)
                    }
                }
                if (tiles.isNotEmpty()) feeds += TvFeed("feed.$pkg.$id", listOfNotNull(name, rows.getString(2)).distinct().joinToString(" · "), tiles)
            }
        }
    } catch (_: SecurityException) { return Apps(apps, feeds, listings = "TV listings access needed or restricted by Android") }
    catch (_: Exception) { return Apps(apps, feeds, "This TV limits channel access") }
    return Apps(apps, feeds, if (feeds.isEmpty()) "No visible recommendations" else "${feeds.size} channels")
}

@Composable internal fun rememberApps(enabled: Boolean, channels: Boolean): Apps {
    val c = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf(Apps()) }
    if (!enabled) return Apps()
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    DisposableEffect(channels) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { tick++ }
        }
        ContextCompat.registerReceiver(c, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { tick++ }
        }
        if (channels) runCatching { c.contentResolver.registerContentObserver(Uri.parse("content://android.media.tv"), true, observer) }
        onDispose { c.unregisterReceiver(receiver); c.contentResolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(tick, channels) {
        if (data.apps.isNotEmpty()) delay(450)
        data = withContext(Dispatchers.IO) { c.readApps(channels) }
    }
    return data
}

internal data class HomeApps(val profile: Int, val rows: List<Pair<Int,TvFeed>>, val all: List<TvTile>,
    val details: ((String,String,String) -> Unit)? = null,
    val circles: Boolean = false, val corners: Int = 9)
internal val LocalApps = staticCompositionLocalOf { HomeApps(0, emptyList(), emptyList()) }

@Composable internal fun rememberHomeApps(profile: Int, details: ((String,String,String) -> Unit)? = null): HomeApps {
    val c = LocalContext.current
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(c) {
        val observer = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changes++ }
        c.tvPrefs.registerOnSharedPreferenceChangeListener(observer)
        onDispose { c.tvPrefs.unregisterOnSharedPreferenceChangeListener(observer) }
    }
    val enabled = c.flag("apps.$profile", c.flag("home"))
    val feeds = c.flag("channels.$profile")
    val data = rememberApps(enabled || feeds, feeds)
    return remember(profile, data, changes, details) {
        val all = data.apps.filterNot { tile -> tile.keys().any { c.flag("hidden.$profile.$it") } }
        val fav = c.favourites(profile, all).mapNotNull { key -> all.find { it.id == key } }
        val rows = mutableListOf<TvFeed>()
        if (enabled) rows += TvFeed("apps", "Apps", buildList {
            add(TvTile("all","All apps","",Intent()))
            if (c.hasGoogleTvDashboard()) add(TvTile(GOOGLE_HOME_TILE,"Google Home","",Intent()))
            add(TvTile("settings","Android Settings","",Intent(Settings.ACTION_SETTINGS)))
            addAll(fav.ifEmpty { all.take(8) })
        })
        if (feeds) rows += data.feeds.filter { c.flag("${it.key}.$profile") }
        val order = c.tvPrefs.getString("rowOrder.$profile",null)?.split('|').orEmpty()
        val placed = rows.sortedBy { order.indexOf(it.key).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
            .map { c.tvPrefs.getInt("slot.$profile.${it.key}", 0) to it }.sortedBy { it.first }
        HomeApps(profile, placed, all, details, c.flag("circles.$profile"),
            c.tvPrefs.getInt("corners.$profile", 9).coerceIn(0, 32))
    }
}

@Composable internal fun AppRows(slot: Int, count: Int = Int.MAX_VALUE) {
    val apps = LocalApps.current
    apps.rows.forEach { (position, feed) ->
        if (position.coerceAtMost(count) == slot) key(feed.key) { TileRow(feed, apps) }
    }
}

@Composable internal fun TileRow(feed: TvFeed, apps: HomeApps, onFocused: ((TvTile) -> Unit)? = null,
    choose: ((TvTile) -> Boolean)? = null) {
    val c = LocalContext.current
    var selected by remember { mutableStateOf<TvTile?>(null) }
    var all by remember { mutableStateOf(false) }
    val openGoogleHome = rememberGoogleHomeAction()
    fun launch(tile: TvTile) {
        if (tile.id == GOOGLE_HOME_TILE) return openGoogleHome()
        if (tile.id == "settings") return c.tvSettings(Settings.ACTION_SETTINGS)
        if (choose?.invoke(tile) == true) return
        if (tile.id == "all") all = true
        else if (!c.openTv(Intent(tile.target))) Toast.makeText(c, "Could not open ${tile.label}", Toast.LENGTH_SHORT).show()
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(feed.title, color = NuvioTheme.colors.TextPrimary, modifier = Modifier.padding(start = 34.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 34.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(feed.tiles, key = { it.id }) { tile ->
                var focused by remember { mutableStateOf(false) }
                val shortcut = tile.target.component != null || tile.pkg.isEmpty()
                val circle = shortcut && apps.circles
                val shape = if (circle) CircleShape else RoundedCornerShape(if (shortcut) apps.corners.dp else 9.dp)
                val image by produceState<Pair<Any?, Boolean>?>(null, tile, circle) {
                    value = if (tile.art != null) tile.art to false else withContext(Dispatchers.IO) {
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
                val scale by animateFloatAsState(if (focused) 1.06f else 1f, label = "Shortcut focus")
                Column(Modifier.width(if (circle) 100.dp else 136.dp)
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) onFocused?.invoke(tile)
                    }
                    .combinedClickable(onClick = { launch(tile) }, onLongClick = { if (tile.pkg.isNotEmpty()) selected = tile }),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    val outline = if (focused) Modifier.border(3.dp, NuvioTheme.colors.FocusRing, shape) else Modifier
                    Box(Modifier.size(if (circle) 72.dp else 128.dp, 72.dp)
                        .scale(scale).clip(shape).background(NuvioTheme.colors.BackgroundCard).then(outline),
                        contentAlignment = Alignment.Center) {
                        when (tile.id) {
                            GOOGLE_HOME_TILE -> Icon(Icons.Filled.Home, null, Modifier.size(36.dp), tint = NuvioTheme.colors.TextPrimary)
                            "settings" -> Icon(Icons.Filled.Settings, null, Modifier.size(36.dp), tint = NuvioTheme.colors.TextPrimary)
                            "all" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                repeat(3) { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    repeat(3) { Box(Modifier.size(8.dp).background(NuvioTheme.colors.TextPrimary, RoundedCornerShape(2.dp))) }
                                } }
                            }
                            else -> AsyncImage(image?.first, null,
                                if (image?.second == true || !shortcut) Modifier.fillMaxSize() else Modifier.size(52.dp),
                                contentScale = if (image?.second == true) ContentScale.Crop else ContentScale.Fit)
                        }
                    }
                    Text(tile.label, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (focused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary)
                }
            }
        }
    }
    if (all) AlertDialog(onDismissRequest = { all = false }, title = { Text("All apps") },
        text = { LazyColumn { items(apps.all, key = { it.id }) { tile ->
            Row { TextButton({ launch(tile) }, Modifier.weight(1f)) { Text(tile.label) }
                TextButton({ selected = tile }) { Text("Options") } }
        } } }, confirmButton = { TextButton({ all = false }) { Text("Close") } })
    selected?.let { tile ->
        val p = apps.profile
        val fav = c.favourites(p, apps.all).toMutableList()
        val index = fav.indexOf(tile.id)
        fun save() { c.tvPrefs.edit().putString("fav.$p", fav.joinToString("|")).apply(); selected = null }
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(tile.label) }, text = { Column {
            if (tile.target.component != null) {
                TextButton({ if (index < 0) fav.add(tile.id) else fav.removeAt(index); save() }) {
                    Text(if (index < 0) "Favourite" else "Remove favourite")
                }
                if (index > 0) TextButton({ fav.add(index - 1, fav.removeAt(index)); save() }) { Text("Move left") }
                if (index >= 0 && index < fav.lastIndex) TextButton({ fav.add(index + 1, fav.removeAt(index)); save() }) { Text("Move right") }
                TextButton({ c.flagSet("hidden.$p.${tile.id}", true); fav.remove(tile.id); save() }) { Text("Hide") }
            }
            if (tile.imdb != null && tile.kind != null && apps.details != null) TextButton({
                selected = null; apps.details.invoke(tile.imdb, tile.kind, "")
            }) { Text("ReSeq Details · Sources, library and tracking") }
            TextButton({ c.openTv(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${tile.pkg}"))) }) { Text("App info") }
        } }, confirmButton = { TextButton({ selected = null }) { Text("Close") } })
    }
}
