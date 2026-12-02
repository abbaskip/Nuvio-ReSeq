package com.nuvio.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.nuvio.tv.core.playbackqueue.QueueMedia
import com.nuvio.tv.core.playbackqueue.catalogQueueMedia
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.screens.CatalogSeeAllScreen
import com.nuvio.tv.ui.screens.collection.FolderDetailScreen
import com.nuvio.tv.ui.screens.detail.MetaDetailsViewModel
import com.nuvio.tv.ui.screens.home.HomeScreen
import com.nuvio.tv.ui.screens.home.HomeViewModel
import com.nuvio.tv.ui.theme.NuvioTheme

/** Keep the playing destination, its surface and its queue authority alive while browsing. */
@Composable
internal fun QueueHomeBrowser(onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val nav = rememberNavController()
        val home: HomeViewModel = hiltViewModel()
        val details: (String, String, String) -> Unit = { id, type, addon ->
            nav.navigate(Screen.Detail.createRoute(id, type, addon))
        }
        Column(Modifier.fillMaxSize().background(NuvioTheme.colors.Background)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onClose) { Text("Return to player") }
                PlaybackQueueButton()
            }
            NavHost(nav, startDestination = Screen.Home.route) {
                composable(Screen.Home.route) {
                    HomeScreen(viewModel = home, allowTrailerPreviews = false, onNavigateToDetail = details,
                        onNavigateToCatalogSeeAll = { id, addon, type -> nav.navigate(Screen.CatalogSeeAll.createRoute(id, addon, type)) },
                        onNavigateToFolderDetail = { collection, folder -> nav.navigate(Screen.FolderDetail.createRoute(collection, folder)) },
                        onNavigateToMix = { id, _ -> nav.navigate("queue-mix/" + android.net.Uri.encode(id)) })
                }
                composable(Screen.Detail.route) { QueueHomeTitle { nav.popBackStack() } }
                composable(Screen.FolderDetail.route) { FolderDetailScreen(onNavigateToDetail = details, onBack = { nav.popBackStack() }) }
                composable(Screen.CatalogSeeAll.route) { entry ->
                    val args = requireNotNull(entry.arguments)
                    CatalogSeeAllScreen(args.getString("catalogId").orEmpty(), args.getString("addonId").orEmpty(),
                        args.getString("type").orEmpty(), viewModel = home, onNavigateToDetail = details, onBackPress = { nav.popBackStack() })
                }
                composable("queue-mix/{mixId}") { entry ->
                    val id = entry.arguments?.getString("mixId").orEmpty()
                    val vm: com.nuvio.tv.ui.screens.tvmix.TvMixViewModel = hiltViewModel()
                    val mixes by vm.mixes.collectAsStateWithLifecycle()
                    val mix = mixes.firstOrNull { it.id == id }
                    Column {
                        Button(onClick = { nav.popBackStack() }) { Text("Back to Home") }
                        if (mix != null) QueueEntryActions(catalogQueueMedia("series", "tvmix:$id", "tvmix:$id", mix.name),
                            { nav.popBackStack() }, com.nuvio.tv.core.playbackqueue.QueueMode.MIX, mixDefinition = mix.queueDefinition())
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueHomeTitle(viewModel: MetaDetailsViewModel = hiltViewModel(), back: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val meta = state.meta
    var selected by remember(meta?.id) { mutableStateOf<QueueMedia?>(null) }
    LazyColumn(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Button(onClick = back) { Text("Back to Home") } }
        if (meta == null) item { Text(state.error ?: "Loading title…") }
        else {
            item { Text(meta.name, style = androidx.tv.material3.MaterialTheme.typography.headlineMedium) }
            if (isSeriesLikeType(meta.apiType)) {
                items(meta.watchableEpisodes().filter { it.hasResolvedSource }) { episode ->
                    Button(onClick = {
                        selected = catalogQueueMedia(meta.apiType, meta.id, episode.id, meta.name,
                            episode.sourceSeason, episode.sourceEpisode, episode.title, episode.tvdbPlaybackContext()?.encode())
                    }) { Text(listOfNotNull(episode.displaySeason?.let { "S$it" }, episode.displayEpisode?.let { "E$it" },
                        episode.title).joinToString(" ")) }
                }
            } else item {
                QueueEntryActions(catalogQueueMedia(meta.apiType, meta.id, meta.behaviorHints?.defaultVideoId ?: meta.id, meta.name), back)
            }
        }
    }
    selected?.let { episode ->
        NuvioDialog(title = episode.episodeTitle ?: episode.title, onDismiss = { selected = null }) {
            QueueEntryActions(episode, { selected = null })
        }
    }
}
