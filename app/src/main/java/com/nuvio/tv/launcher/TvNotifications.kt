package com.nuvio.tv.launcher

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.text.format.DateUtils
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map

internal const val NOTIFICATION_PILL = "notificationPill"

@Composable
internal fun rememberNotificationPillVisible(): Boolean {
    if (BuildConfig.FLAVOR != "full") return false
    val prefs = LocalContext.current.tvPrefs
    fun visible() = prefs.getBoolean("home", false) && prefs.getBoolean(NOTIFICATION_PILL, true)
    var enabled by remember(prefs) { mutableStateOf(visible()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "home" || key == NOTIFICATION_PILL || key == null) enabled = visible()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return enabled
}

internal fun Context.hasNotificationAccess(): Boolean = runCatching {
    val component = ComponentName(this, TvSessions::class.java)
    if (Build.VERSION.SDK_INT >= 27) {
        getSystemService(NotificationManager::class.java)?.isNotificationListenerAccessGranted(component) == true
    } else {
        Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it) == component }
    }
}.getOrDefault(false)

@Composable
internal fun rememberNotificationAccess(): Boolean {
    val context = LocalContext.current
    val connected by TvSessions.connected.collectAsStateWithLifecycle()
    var granted by remember { mutableStateOf(context.hasNotificationAccess()) }
    LifecycleResumeEffect(context, connected) {
        granted = context.hasNotificationAccess()
        onPauseOrDispose {}
    }
    return granted
}

internal data class TvNotice(
    val key: String, val app: String, val time: Long, val title: String?, val text: String?, val clearable: Boolean,
    val icon: ImageBitmap? = null
)
internal data class TvNotifications(val count: Int, val entries: List<TvNotice>)

internal fun notificationLines(title: CharSequence?, vararg bodies: CharSequence?): Pair<String?, String?> {
    val heading = title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    val body = bodies.firstNotNullOfOrNull { line ->
        line?.toString()?.trim()?.takeIf { it.isNotEmpty() && it != heading }
    }
    return heading?.take(180) to body?.take(600)
}

internal fun Notification.drawerLines(): Pair<String?, String?> = runCatching {
    notificationLines(
        extras.getCharSequence(Notification.EXTRA_TITLE),
        extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n"),
        extras.getCharSequence(Notification.EXTRA_TEXT),
        extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
        tickerText
    )
}.getOrDefault(null to null)

private data class NoticeApp(val name: String, val icon: ImageBitmap?)

private fun Context.noticeApp(pkg: String): NoticeApp {
    val pm = packageManager
    val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
    val label = runCatching { info?.loadLabel(pm)?.toString()?.trim() }.getOrNull()
    val name = label?.takeUnless { it.isBlank() || it == pkg } ?: when (pkg) {
        GOOGLE_CAST_PACKAGE -> "Google Cast"
        "android" -> "Android System"
        else -> pkg.substringAfterLast('.').split('_').joinToString(" ") { it.replaceFirstChar(Char::titlecase) }
    }
    val icon = runCatching { info?.loadIcon(pm)?.toBitmap(48, 48)?.asImageBitmap() }.getOrNull()
    return NoticeApp(name, icon)
}

internal fun Context.notificationSnapshot(active: Array<StatusBarNotification>, open: Boolean): TvNotifications {
    val visible = active.filter { it.shownInDrawer }
    if (!open) return TvNotifications(visible.size, emptyList())
    val apps = mutableMapOf<String, NoticeApp>()
    val entries = visible.sortedByDescending { it.postTime }.map { post ->
        val app = apps.getOrPut(post.packageName) { noticeApp(post.packageName) }
        val (title, text) = post.notification.drawerLines()
        TvNotice(post.key, app.name, post.postTime, title, text, post.isClearable, app.icon)
    }
    return TvNotifications(visible.size, entries)
}

// Keep only the count while the drawer is shut. Never retain intents, remote views or a history.
@Composable
internal fun rememberTvNotifications(open: Boolean): TvNotifications? {
    val context = LocalContext.current.applicationContext
    val snapshots = remember(context, open) {
        TvSessions.notificationRevision.map {
            TvSessions.currentNotifications()?.let { context.notificationSnapshot(it, open) }
        }
    }
    return key(open) {
        snapshots.collectAsStateWithLifecycle(initialValue = null, context = Dispatchers.IO).value
    }
}

@Composable
internal fun NotificationDrawer(
    notifications: TvNotifications?,
    onOpen: (TvNotice) -> Boolean = { TvSessions.openNotification(it) },
    onClear: (List<TvNotice>) -> Boolean = { TvSessions.clearNotifications(it) },
    close: () -> Unit
) {
    val context = LocalContext.current
    val colors = NuvioTheme.colors
    val offset = with(LocalDensity.current) { IntOffset(-16.dp.roundToPx(), 48.dp.roundToPx()) }
    Popup(alignment = Alignment.TopEnd, offset = offset, onDismissRequest = close,
        properties = PopupProperties(focusable = true)) {
        val entrance = remember { Animatable(0f) }
        LaunchedEffect(Unit) { entrance.animateTo(1f, tween(170)) }
        val entries = notifications?.entries.orEmpty()
        val clearable = remember(entries) { entries.filter { it.clearable } }
        val focus = remember { FocusRequester() }
        val list = rememberLazyListState()
        var focusedKey by remember { mutableStateOf<String?>(null) }
        var lastIndex by remember { mutableIntStateOf(0) }
        var clearAllFocused by remember { mutableStateOf(false) }
        val currentIndex = entries.indexOfFirst { it.key == focusedKey }
        val targetIndex = if (currentIndex >= 0) currentIndex else minOf(lastIndex, entries.lastIndex)
        fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        fun clear(items: List<TvNotice>) {
            if (!onClear(items)) message("Could not clear notifications")
        }
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier.width(350.dp).heightIn(max = 380.dp).graphicsLayer {
                alpha = entrance.value
                translationY = -14.dp.toPx() * (1f - entrance.value)
            }.background(colors.BackgroundElevated, shape).border(1.dp, colors.Border, shape).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Notifications", Modifier.weight(1f), color = colors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                if (notifications != null) Text(notifications.count.toString(), color = colors.TextSecondary)
                if (clearable.isNotEmpty()) {
                    Spacer(Modifier.width(12.dp))
                    Button(onClick = {
                        focusedKey = null
                        lastIndex = 0
                        clear(clearable)
                    },
                        modifier = Modifier.onFocusChanged { clearAllFocused = it.isFocused }) {
                        Text("Clear all")
                    }
                }
            }
            when {
                notifications == null -> {
                    val granted = rememberNotificationAccess()
                    Text(if (granted) "Waiting for ReSeq Now Playing to connect."
                         else "Turn on notification access for ReSeq Now Playing to see TV notifications here.",
                        color = colors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                    Button({ context.tvSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }, Modifier.focusRequester(focus)) {
                        Text("Notification access")
                    }
                }
                entries.isEmpty() -> Text("No notifications", Modifier.focusRequester(focus).focusable(),
                    color = colors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                else -> LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(entries, key = { _, item -> item.key }) { index, item ->
                        NoticeRow(
                            item,
                            modifier = if (index == targetIndex) Modifier.focusRequester(focus) else Modifier,
                            onFocused = {
                                focusedKey = item.key
                                lastIndex = index
                            },
                            onOpen = { if (onOpen(item)) close() else message("Could not open ${item.app}") },
                            onClear = {
                                if (item.clearable) clear(listOf(item))
                                else message("This notification cannot be cleared")
                            }
                        )
                    }
                }
            }
            // If the focused post disappears, stay at its position or move up from the last row.
            LaunchedEffect(notifications == null, entries.map { it.key }, clearable.isEmpty()) {
                if (clearAllFocused && clearable.isNotEmpty() && focusedKey != null) return@LaunchedEffect
                if (currentIndex >= 0 && !clearAllFocused) {
                    lastIndex = currentIndex
                    return@LaunchedEffect
                }
                if (targetIndex >= 0) list.scrollToItem(targetIndex)
                focus.requestFocusAfterFrames()
            }
        }
    }
}

internal fun handleNoticeKey(event: KeyEvent, onOpen: () -> Unit, onClear: () -> Unit): Boolean {
    val action = when (event.keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> onOpen
        KeyEvent.KEYCODE_DPAD_RIGHT -> onClear
        else -> return false
    }
    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) action()
    return true
}

@Composable
private fun NoticeRow(
    item: TvNotice,
    modifier: Modifier,
    onFocused: () -> Unit,
    onOpen: () -> Unit,
    onClear: () -> Unit
) {
    val colors = NuvioTheme.colors
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.fillMaxWidth().onFocusChanged {
        focused = it.isFocused
        if (focused) onFocused()
    }.onPreviewKeyEvent { handleNoticeKey(it.nativeKeyEvent, onOpen, onClear) }.focusable()
        .background(if (focused) colors.FocusBackground else colors.BackgroundCard, shape)
        .then(if (focused) Modifier.border(1.dp, colors.FocusRing, shape) else Modifier)
        .padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (item.icon != null) Image(item.icon, null, Modifier.size(18.dp))
            else Icon(Icons.Default.Apps, null, Modifier.size(18.dp), tint = colors.PaleFocus)
            Text(item.app, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium, color = colors.PaleFocus)
            Text(DateUtils.getRelativeTimeSpanString(item.time).toString(),
                style = MaterialTheme.typography.labelSmall, color = colors.TextSecondary)
        }
        item.title?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall, color = colors.TextPrimary) }
        item.text?.let { Text(it, maxLines = if (focused) 6 else 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium, color = colors.TextSecondary) }
        if (focused) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("← Open", style = MaterialTheme.typography.labelSmall, color = colors.PaleFocus)
                if (item.clearable) Text("Clear →", style = MaterialTheme.typography.labelSmall, color = colors.PaleFocus)
            }
        }
    }
}
