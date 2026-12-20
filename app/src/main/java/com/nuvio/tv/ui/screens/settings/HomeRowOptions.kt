package com.nuvio.tv.ui.screens.settings

import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.HomeRowsPreferences
import com.nuvio.tv.launcher.LISTINGS
import com.nuvio.tv.launcher.TvFeed
import com.nuvio.tv.launcher.rememberApps
import com.nuvio.tv.launcher.showsHomeRecommendation
import com.nuvio.tv.ui.navigation.LocalTvLayoutPreferences
import com.nuvio.tv.ui.screens.addon.CatalogOrderViewModel

@Composable
internal fun HomeRowOptions(
    viewModel: TvLayoutViewModel,
    catalogViewModel: CatalogOrderViewModel = hiltViewModel()
) {
    val rows = LocalTvLayoutPreferences.current.homeRows
    val profile by viewModel.activeProfileId.collectAsStateWithLifecycle()
    val catalogs by catalogViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var listingsAllowed by remember(context) {
        mutableStateOf(context.checkSelfPermission(LISTINGS) == PackageManager.PERMISSION_GRANTED)
    }
    val requestListings = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        listingsAllowed = it
    }
    val recommendations = key(listingsAllowed) { rememberApps(enabled = true, channels = true).feeds }
    val builtInRows = listOf(
        HomeRowsPreferences.CONTINUE_WATCHING to R.string.tv_layout_home_continue_watching,
        HomeRowsPreferences.UPCOMING to R.string.tv_layout_home_upcoming,
        HomeRowsPreferences.HERO to R.string.tv_layout_home_hero,
        HomeRowsPreferences.APPS to R.string.tv_nav_apps,
        HomeRowsPreferences.LIVE_TV to R.string.tv_nav_live
    )
    val toggleRow: (String) -> Unit = { key ->
        viewModel.update {
            val home = it.homeRows
            val selection = home.selectedRows
            it.copy(homeRows = home.copy(selectedRows = if (key in selection) selection - key else selection + key))
        }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item("select-rows") {
            SettingsToggleRow(
                title = stringResource(R.string.tv_layout_selected_home_rows),
                subtitle = stringResource(R.string.tv_layout_selected_home_rows_hint),
                checked = rows.selectedOnly,
                onToggle = { viewModel.update { it.copy(homeRows = it.homeRows.copy(selectedOnly = !it.homeRows.selectedOnly)) } }
            )
        }
        if (rows.selectedOnly) {
            items(builtInRows, key = { it.first }) { (key, title) ->
                SettingsToggleRow(
                    title = stringResource(title),
                    subtitle = null,
                    checked = key in rows.selectedRows,
                    onToggle = { toggleRow(key) }
                )
            }
            items(catalogs.items.filterNot { it.isDisabled }, key = { it.key }) { catalog ->
                SettingsToggleRow(
                    title = catalog.catalogName,
                    subtitle = catalog.addonName.takeIf(String::isNotBlank),
                    checked = catalog.key in rows.selectedRows,
                    onToggle = { toggleRow(catalog.key) }
                )
            }
        }
        item("recent-channels") {
            SettingsToggleRow(
                title = stringResource(R.string.tv_layout_home_recent_channels),
                subtitle = null,
                checked = rows.recentlyWatchedChannels,
                onToggle = {
                    viewModel.update {
                        it.copy(homeRows = it.homeRows.copy(recentlyWatchedChannels = !it.homeRows.recentlyWatchedChannels))
                    }
                }
            )
        }
        item("recommendations-title") {
            Text(
                text = stringResource(R.string.tv_layout_home_recommendations),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
            )
        }
        if (!listingsAllowed) item("allow-recommendations") {
            SettingsActionRow(
                title = stringResource(R.string.tv_layout_allow_recommendations),
                onClick = { requestListings.launch(LISTINGS) }
            )
        }
        if (recommendations.isEmpty() && listingsAllowed) item("no-recommendations") {
            Text(stringResource(R.string.tv_layout_no_app_rows), modifier = Modifier.padding(horizontal = 18.dp))
        }
        items(recommendations.distinctBy(TvFeed::placementKey), key = { "recommendation:" + it.placementKey }) { feed ->
            SettingsToggleRow(
                title = feed.title,
                subtitle = null,
                checked = context.showsHomeRecommendation(profile, feed, rows),
                onToggle = {
                    viewModel.update {
                        val home = it.homeRows
                        val show = context.showsHomeRecommendation(profile, feed, home)
                        it.copy(homeRows = home.copy(recommendationVisibility = home.recommendationVisibility + (feed.placementKey to !show)))
                    }
                }
            )
        }
    }
}
