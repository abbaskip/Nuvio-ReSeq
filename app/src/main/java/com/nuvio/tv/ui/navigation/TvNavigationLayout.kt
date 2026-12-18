package com.nuvio.tv.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.DrawerItem
import com.nuvio.tv.LocalOpenSidebar
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.orderedByKeys
import com.nuvio.tv.ui.components.ProfileAvatarCircle
import com.nuvio.tv.ui.theme.NuvioTheme

internal val LocalTvLayoutPreferences = staticCompositionLocalOf { TvLayoutPreferences() }
internal val LocalNavigationEditorDefaults = staticCompositionLocalOf { emptySet<String>() }
internal val LocalTopRootBack = staticCompositionLocalOf<(() -> Unit)?> { null }

internal val topNavigationDefaults = listOf(
    Screen.Search, Screen.LiveTv, Screen.Shows, Screen.Movies,
    Screen.Sports, Screen.Calendar, Screen.Library, Screen.Apps
).map(Screen::route)

private val immersiveTopRoutes = setOf(
    Screen.Search.route, Screen.LiveTv.route, Screen.Sports.route, Screen.Calendar.route, Screen.Discover.route
)

internal fun TvLayoutPreferences.visibleNavigation(
    items: List<DrawerItem>,
    sidebarDefaults: Set<String>
): List<DrawerItem> {
    val defaults = if (topNavigation) topNavigationDefaults else sidebarDefaults.toList()
    val sections = items.filter { item ->
        item.route != Screen.Settings.route && (navigationVisibility[item.route] ?: (item.route in defaults))
    }.orderedByKeys(defaults, DrawerItem::route).orderedByKeys(navigationOrder, DrawerItem::route)
    return sections + items.first { it.route == Screen.Settings.route }
}

internal fun launchNavigationRoute(routes: List<String>): String =
    Screen.Home.route.takeIf(routes::contains)
        ?: routes.firstOrNull { it == Screen.Shows.route || it == Screen.Movies.route || it == Screen.Apps.route }
        ?: routes.firstOrNull() ?: Screen.Settings.route

@Composable
internal fun TopNavigationScaffold(
    route: String?,
    rootRoutes: Set<String>,
    items: List<DrawerItem>,
    profileName: String,
    profileColor: String,
    avatarUrl: String?,
    onProfile: () -> Unit,
    onNavigate: (String) -> Unit,
    onExit: () -> Unit,
    content: @Composable () -> Unit
) {
    val immersive = route in immersiveTopRoutes
    val root = route in rootRoutes
    val details = route == Screen.Detail.route
    var revealed by remember(route) { mutableStateOf(false) }
    var barFocused by remember(route) { mutableStateOf(false) }
    var focusRequest by remember(route) { mutableStateOf(0) }
    val tabFocus = remember { FocusRequester() }
    val contentFocus = remember { FocusRequester() }
    val selectedRoute = items.firstOrNull { it.route == route }?.route
        ?: items.firstOrNull { it.route == Screen.Home.route }?.route
        ?: items.first().route
    val showBar = details || root && (!immersive || revealed)
    val openBar: () -> Unit = {
        if (root) {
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
            Modifier.fillMaxSize().padding(top = if (showBar && !immersive) 48.dp else 0.dp)
                .focusRequester(contentFocus).focusRestorer().focusGroup()
        ) {
            CompositionLocalProvider(
                LocalOpenSidebar provides openBar,
                LocalSidebarExpanded provides barFocused,
                LocalTopRootBack provides if (root && !barFocused) openBar else null
            ) {
                content()
            }
        }
        if (showBar) {
            TopNavigationBar(
                items = items,
                route = route,
                selectedRoute = selectedRoute,
                tabFocus = tabFocus,
                profileName = profileName,
                profileColor = profileColor,
                avatarUrl = avatarUrl,
                onProfile = onProfile,
                onFocus = { focused ->
                    if (immersive && barFocused && !focused) revealed = false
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
    route: String?,
    selectedRoute: String,
    tabFocus: FocusRequester,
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
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(48.dp)
            .background(Brush.verticalGradient(listOf(background, background.copy(alpha = 0.94f), background.copy(alpha = 0.78f))))
            .onFocusChanged { onFocus(it.hasFocus) }
            .focusGroup()
    ) {
        val inset = 16.dp
        Row(
            modifier = Modifier.align(Alignment.Center).widthIn(max = (maxWidth - 110.dp).coerceAtLeast(48.dp))
                .horizontalScroll(rememberScrollState())
                .focusRestorer(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.dropLast(1).forEach { item ->
                val selected = item.route == route
                TopNavigationButton(
                    label = if (item.route == Screen.FlickPick.route) {
                        androidx.compose.ui.res.stringResource(com.nuvio.tv.R.string.tv_flick_pick_shortcut)
                    } else item.label,
                    selected = selected,
                    onClick = { onNavigate(item.route) },
                    modifier = if (item.route == selectedRoute) Modifier.focusRequester(tabFocus) else Modifier
                ) {
                    if (item.route == Screen.Search.route) {
                        Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                    } else {
                        Text(
                            if (item.route == Screen.FlickPick.route) {
                                androidx.compose.ui.res.stringResource(com.nuvio.tv.R.string.tv_flick_pick_shortcut)
                            } else item.label,
                            style = MaterialTheme.typography.labelMedium, maxLines = 1
                        )
                    }
                }
            }
        }
        TopNavigationButton(
            label = profileName,
            selected = false,
            onClick = onProfile,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = inset)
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
        TopNavigationButton(
            label = settings.label,
            selected = settings.route == route,
            onClick = { onNavigate(settings.route) },
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = inset)
                .then(if (settings.route == selectedRoute) Modifier.focusRequester(tabFocus) else Modifier),
            circular = true
        ) {
            Icon(Icons.Default.Settings, null, Modifier.size(19.dp))
        }
    }
}

@Composable
private fun TopNavigationButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    circular: Boolean = false,
    content: @Composable () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val fill = when {
        focused -> NuvioTheme.colors.FocusBackground
        selected || circular -> NuvioTheme.colors.BackgroundElevated
        else -> Color.Transparent
    }
    Box(
        modifier.onFocusChanged { focused = it.isFocused }
            .then(if (circular) Modifier.size(34.dp) else Modifier.height(32.dp))
            .background(fill, CircleShape)
            .then(if (focused) Modifier.border(1.dp, NuvioTheme.colors.FocusRing, CircleShape) else Modifier)
            .clickable(role = if (circular) Role.Button else Role.Tab, onClick = onClick)
            .semantics { contentDescription = label; this.selected = selected }
            .then(if (circular) Modifier else Modifier.padding(horizontal = 8.dp)),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(androidx.tv.material3.LocalContentColor provides NuvioTheme.colors.TextPrimary, content = content)
    }
}
