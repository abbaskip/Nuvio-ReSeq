package com.nuvio.tv.ui.navigation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.DrawerItem
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalOpenSidebar
import com.nuvio.tv.LocalRootContentInset
import com.nuvio.tv.LocalSidebarRoutes
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.R
import com.nuvio.tv.launcher.NotificationDrawer
import com.nuvio.tv.launcher.rememberNotificationPillVisible
import com.nuvio.tv.launcher.rememberTvNotifications
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.orderedByKeys
import com.nuvio.tv.ui.components.ProfileAvatarCircle
import com.nuvio.tv.ui.theme.NuvioTheme

internal val LocalTvLayoutPreferences = staticCompositionLocalOf { TvLayoutPreferences.Default }
internal val LocalLaunchRoute = staticCompositionLocalOf { Screen.Shows.route }
internal val LocalHasDownloads = staticCompositionLocalOf { false }
internal val LocalNavigationEditorDefaults = staticCompositionLocalOf { emptySet<String>() }
internal val LocalTopRootBack = staticCompositionLocalOf<(() -> Unit)?> { null }
internal val LocalTopNavigationContentGutter = staticCompositionLocalOf<Dp?> { null }
internal val LocalTopNavigationOverlayHeight = staticCompositionLocalOf { 0.dp }
internal val LocalMoviesShortcutFocus = staticCompositionLocalOf<FocusRequester?> { null }
internal val LocalTopNavigationHeroFocus = staticCompositionLocalOf<TopNavigationHeroFocus?> { null }

internal class TopNavigationHeroFocus(val menu: FocusRequester) {
    var firstAction by mutableStateOf<FocusRequester?>(null)
    var returnToRows by mutableStateOf(false)
}

private val LocalReportTopNavigationBrowsing = staticCompositionLocalOf<((Boolean) -> Unit)?> { null }
private val TopNavigationHeight = 48.dp

@Composable
internal fun ReportTopNavigationBrowsing(rowsHaveFocus: State<Boolean>) {
    val reportBrowsing = LocalReportTopNavigationBrowsing.current ?: return
    LaunchedEffect(reportBrowsing, rowsHaveFocus) {
        snapshotFlow { rowsHaveFocus.value }.collect { reportBrowsing(it) }
    }
    DisposableEffect(reportBrowsing) {
        onDispose { reportBrowsing(false) }
    }
}


internal val topNavigationDefaults = listOf(
    Screen.Search, Screen.LiveTv, Screen.Shows, Screen.Movies,
    Screen.Sports, Screen.Calendar, Screen.Library, Screen.Downloads, Screen.Apps
).map(Screen::route)

private val immersiveTopRoutes = setOf(
    Screen.Search.route, Screen.LiveTv.route, Screen.Sports.route, Screen.Calendar.route, Screen.Discover.route
)

internal fun TvLayoutPreferences.visibleNavigation(
    items: List<DrawerItem>,
    sidebarDefaults: Set<String>,
    hasDownloads: Boolean
): List<DrawerItem> {
    val defaults = if (topNavigation) topNavigationDefaults else sidebarDefaults.toList()
    val sections = items.filter { item ->
        item.route != Screen.Settings.route &&
            (item.route != Screen.Downloads.route || hasDownloads) &&
            (navigationVisibility[item.route] ?: (item.route in defaults))
    }.orderedByKeys(defaults, DrawerItem::route).orderedByKeys(navigationOrder, DrawerItem::route)
    return sections + items.first { it.route == Screen.Settings.route }
}

internal val homeButtonDestinations = listOf(
    Screen.Shows, Screen.Movies, Screen.Discover, Screen.Library, Screen.Search,
    Screen.LiveTv, Screen.Sports, Screen.Calendar, Screen.Apps, Screen.FlickPick, Screen.Settings
).map(Screen::route)

internal fun launchNavigationRoute(
    routes: List<String>,
    preferred: String? = null,
    discoverEnabled: Boolean = true
): String =
    Screen.Home.route.takeIf(routes::contains)
        ?: preferred?.takeIf { it in homeButtonDestinations && (it != Screen.Discover.route || discoverEnabled) }
        ?: routes.firstOrNull { it == Screen.Shows.route || it == Screen.Movies.route || it == Screen.Apps.route }
        ?: routes.firstOrNull() ?: Screen.Settings.route

@Composable
internal fun TopNavigationScaffold(
    route: String?,
    rootRoutes: Set<String>,
    modernHome: Boolean,
    items: List<DrawerItem>,
    profileName: String,
    profileColor: String,
    avatarUrl: String?,
    onProfile: () -> Unit,
    onNavigate: (String) -> Unit,
    onExit: () -> Unit,
    status: @Composable (Dp) -> Unit,
    content: @Composable () -> Unit
) {
    val immersive = route in immersiveTopRoutes
    val root = route in rootRoutes
    val details = route == Screen.Detail.route
    var revealed by remember(route) { mutableStateOf(false) }
    var barFocused by remember(route) { mutableStateOf(false) }
    var browsingRows by remember(route) { mutableStateOf(false) }
    val reportBrowsing = remember(route) { { focused: Boolean -> browsingRows = focused } }
    val menuAlpha = animateFloatAsState(
        targetValue = if ((browsingRows || details) && !barFocused) 0.16f else 1f,
        animationSpec = tween(280),
        label = "top navigation visibility"
    )
    var focusRequest by remember(route) { mutableStateOf(0) }
    val tabFocus = remember { FocusRequester() }
    val heroFocus = remember(route) { TopNavigationHeroFocus(tabFocus) }
    val rowsFocus = remember(route) { FocusRequester() }
    val contentFocus = remember { FocusRequester() }
    val moviesShortcutFocus = remember { FocusRequester() }.takeIf { route == Screen.Movies.route }
    val selectedRoute = items.firstOrNull { it.route == route }?.route
        ?: items.firstOrNull { it.route == Screen.Home.route }?.route
        ?: items.first().route
    val showBar = details || root && (!immersive || revealed)
    val drawUnderMenu = details || route == Screen.Shows.route || route == Screen.Movies.route ||
        route == Screen.Home.route && modernHome
    val overlayHeight = if (showBar && drawUnderMenu) TopNavigationHeight else 0.dp
    val openBar: () -> Unit = {
        if (root) {
            heroFocus.returnToRows = browsingRows
            revealed = true
            focusRequest++
        }
    }
    val resumeContent: () -> Unit = {
        runCatching { contentFocus.requestFocus() }
        revealed = false
    }

    LaunchedEffect(focusRequest, showBar) {
        if (showBar && focusRequest > 0) {
            withFrameNanos { }
            runCatching { tabFocus.requestFocus() }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().padding(top = if (showBar && !immersive && !drawUnderMenu) TopNavigationHeight else 0.dp)
                .focusRequester(contentFocus).focusRestorer().focusGroup()
        ) {
            CompositionLocalProvider(
                LocalRootContentInset provides 0.dp,
                LocalSidebarRoutes provides emptySet(),
                LocalTopNavigationContentGutter provides 24.dp,
                LocalOpenSidebar provides openBar,
                LocalContentFocusRequester provides rowsFocus,
                LocalSidebarExpanded provides barFocused,
                LocalTopRootBack provides if (root && !barFocused) openBar else null,
                LocalTopNavigationOverlayHeight provides overlayHeight,
                LocalMoviesShortcutFocus provides moviesShortcutFocus,
                LocalTopNavigationHeroFocus provides heroFocus,
                LocalReportTopNavigationBrowsing provides reportBrowsing
            ) {
                content()
            }
        }
        // Keep status below the tabs even when the menu floats over the hero or guide.
        status(if (showBar) TopNavigationHeight else 0.dp)
        if (showBar) {
            TopNavigationBar(
                items = items,
                modifier = Modifier.graphicsLayer { alpha = menuAlpha.value },
                route = route,
                selectedRoute = selectedRoute,
                tabFocus = tabFocus,
                // The list has its own row and card restoration. Bypass featured actions on return.
                contentFocus = if (heroFocus.returnToRows) rowsFocus else heroFocus.firstAction ?: contentFocus,
                moviesShortcutFocus = moviesShortcutFocus,
                profileName = profileName,
                profileColor = profileColor,
                avatarUrl = avatarUrl,
                onProfile = onProfile,
                onFocus = { focused ->
                    if (immersive && barFocused && !focused) revealed = false
                    if (barFocused && !focused) heroFocus.returnToRows = false
                    barFocused = focused
                },
                onNavigate = { target ->
                    if (immersive && route == target) resumeContent() else onNavigate(target)
                }
            )
            androidx.activity.compose.BackHandler(enabled = root && barFocused) {
                if (immersive) resumeContent() else onExit()
            }
        }
    }
}

@Composable
private fun TopNavigationBar(
    items: List<DrawerItem>,
    modifier: Modifier,
    route: String?,
    selectedRoute: String,
    tabFocus: FocusRequester,
    contentFocus: FocusRequester,
    moviesShortcutFocus: FocusRequester?,
    profileName: String,
    profileColor: String,
    avatarUrl: String?,
    onProfile: () -> Unit,
    onFocus: (Boolean) -> Unit,
    onNavigate: (String) -> Unit
) {
    val background = NuvioTheme.colors.Background
    var profileFocused by remember { mutableStateOf(false) }
    val settings = items.last()
    val showBell = rememberNotificationPillVisible()
    Box(
        modifier.fillMaxWidth().height(TopNavigationHeight)
            .onFocusChanged { onFocus(it.hasFocus) }
            .focusGroup()
    ) {
        val inset = 16.dp
        val moveDownIntoContent = Modifier.focusProperties { down = contentFocus }
        TopBarCenter(
            showBell = showBell,
            contentFocus = contentFocus,
            tabFocus = tabFocus,
            modifier = Modifier.align(Alignment.Center)
        ) {
            if (items.size > 1) Row(
                modifier = Modifier.background(
                        Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Black.copy(alpha = 0.64f))),
                        CircleShape
                    )
                    .padding(horizontal = 7.dp, vertical = 3.dp)
                    .horizontalScroll(rememberScrollState())
                    .focusRestorer(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.dropLast(1).forEach { item ->
                    val selected = item.route == route
                    val label = if (item.route == Screen.FlickPick.route) stringResource(R.string.tv_flick_pick_shortcut) else item.label
                    TopNavigationButton(
                        label = label,
                        selected = selected,
                        onClick = { onNavigate(item.route) },
                        modifier = moveDownIntoContent
                            .then(if (item.route == selectedRoute) Modifier.focusRequester(tabFocus) else Modifier)
                    ) {
                        if (item.route == Screen.Search.route) {
                            Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                        } else {
                            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
            }
        }
        TopNavigationButton(
            label = profileName,
            selected = false,
            onClick = onProfile,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = inset)
                .then(moveDownIntoContent)
                .onFocusChanged { profileFocused = it.isFocused },
            circular = true
        ) {
            ProfileAvatarCircle(profileName, profileColor, size = 24.dp, avatarImageUrl = avatarUrl, imageCrossfade = false)
        }
        if (profileFocused && profileName.isNotBlank()) {
            Text(
                profileName,
                modifier = Modifier.align(Alignment.BottomStart).offset(y = 18.dp).padding(start = inset)
                    .widthIn(max = 152.dp).background(background, CircleShape).padding(horizontal = 9.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showBell) {
            NotificationBell(Modifier.align(Alignment.CenterEnd).padding(end = inset + 41.dp).then(moveDownIntoContent))
        }
        TopNavigationButton(
            label = settings.label,
            selected = settings.route == route,
            onClick = { onNavigate(settings.route) },
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = inset)
                .focusProperties { down = moviesShortcutFocus ?: contentFocus }
                .then(if (settings.route == selectedRoute) Modifier.focusRequester(tabFocus) else Modifier),
            circular = true
        ) {
            Icon(Icons.Default.Settings, null, Modifier.size(19.dp))
        }
    }
}

@Composable
internal fun NotificationBell(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val notifications = rememberTvNotifications(open)
    val count = notifications?.count ?: 0
    TopNavigationButton(
        label = if (count == 0) "Notifications" else "Notifications ($count)",
        selected = open,
        onClick = { open = true },
        modifier = modifier,
        circular = true
    ) {
        Box {
            Icon(Icons.Default.Notifications, null, Modifier.size(19.dp))
            if (count > 0) {
                Box(Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-1).dp)
                    .size(8.dp).background(NuvioTheme.colors.Info, CircleShape)
                    .border(1.dp, NuvioTheme.colors.BackgroundElevated, CircleShape))
            }
        }
    }
    if (open) NotificationDrawer(notifications) { open = false }
}

@Composable
internal fun TopNavigationButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    circular: Boolean = false,
    role: Role = if (circular) Role.Button else Role.Tab,
    content: @Composable () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val fill = when {
        focused -> NuvioTheme.colors.FocusBackground
        circular -> NuvioTheme.colors.BackgroundElevated.copy(alpha = 0.78f)
        selected -> NuvioTheme.colors.BackgroundElevated
        else -> Color.Transparent
    }
    Box(
        modifier.onFocusChanged { focused = it.isFocused }
            .then(if (circular) Modifier.size(34.dp) else Modifier.height(32.dp))
            .clip(CircleShape)
            .background(fill, CircleShape)
            .then(if (focused) Modifier.border(1.dp, NuvioTheme.colors.FocusRing, CircleShape) else Modifier)
            .clickable(role = role, onClick = onClick)
            .semantics { contentDescription = label; this.selected = selected }
            .then(if (circular) Modifier else Modifier.padding(horizontal = 8.dp)),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(androidx.tv.material3.LocalContentColor provides NuvioTheme.colors.TextPrimary, content = content)
    }
}
