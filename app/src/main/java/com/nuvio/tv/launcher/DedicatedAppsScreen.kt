package com.nuvio.tv.launcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.ui.navigation.LocalTopNavigationContentGutter
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.WallpaperSource
import com.nuvio.tv.domain.model.orderedByKeys
import com.nuvio.tv.ui.navigation.LocalTvLayoutPreferences
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.wallpaper.WallpaperBackground

@Composable
internal fun DedicatedAppsScreen(
    onCustomize: () -> Unit,
    onDetails: (String, String, String) -> Unit,
    onPlay: (RecommendationTarget) -> Unit,
    viewModel: com.nuvio.tv.ui.components.ConnectViewModel = hiltViewModel()
) {
    val profile by viewModel.profiles.activeProfileId.collectAsStateWithLifecycle()
    val apps = rememberHomeApps(profile, onDetails, onPlay, dedicated = true)
    val preferences = LocalTvLayoutPreferences.current
    val feeds = apps.rows.map { it.second }
    val recommendations = feeds.filter { it.key != "apps" && preferences.showsAppRecommendation(it.placementKey) }
        .orderedByKeys(preferences.appRowsOrder, TvFeed::placementKey)
    val rows = feeds.filter { it.key == "apps" } + recommendations
    var focusedFeed by remember(profile) { mutableStateOf<String?>(null) }
    var focusedArt by remember(profile) { mutableStateOf<String?>(null) }
    val wallpaperEnabled = preferences.wallpaper.source != WallpaperSource.NONE
    val art = focusedArt?.takeIf { image ->
        recommendations.any { it.key == focusedFeed && showAppRowArtwork(it.key, image, wallpaperEnabled) }
    }

    Box(Modifier.fillMaxSize()) {
        WallpaperBackground(mediaBackdrop = art, preferences = preferences.wallpaper)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(rows, key = TvFeed::key) { feed ->
                TileRow(feed, apps, onFocused = { tile ->
                    focusedFeed = feed.key
                    focusedArt = tile.art.takeIf { feed.key != "apps" }
                })
            }
            item("customize") {
                SettingsActionRow(
                    title = stringResource(R.string.tv_layout_app_rows),
                    onClick = onCustomize,
                    onFocused = { focusedArt = null },
                    modifier = Modifier.padding(horizontal = LocalTopNavigationContentGutter.current ?: 34.dp)
                )
            }
        }
        ConfirmExternal()
    }
}
