package com.nuvio.tv.ui.screens.flickpick

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.nuvio.tv.domain.model.MetaPreview
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Explore
import com.nuvio.tv.ui.screens.search.DiscoveryButton
import androidx.tv.material3.Text
import com.nuvio.tv.core.gemini.MAX_LIST_CANDIDATES
import com.nuvio.tv.domain.model.DiscoveryQuery
import com.nuvio.tv.ui.screens.search.DiscoveryMatchCard
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.search.GeminiPrompt
import com.nuvio.tv.ui.theme.LocalTouchSettings
import java.io.IOException

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RankedFlickPick(viewModel: FlickPickViewModel, fromList: Boolean, onDetails: (MetaPreview) -> Unit,
    onConfigureTmdb: () -> Unit, trigger: @Composable ((() -> Unit) -> Unit)? = null) {
    val touch = LocalTouchSettings.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val generation = state.moodGeneration
    val mood = state.mood?.takeIf { viewModel.isCurrentProfile(it.owner) }
    val matches = mood?.matches.orEmpty()
    var asking by remember(generation) { mutableStateOf(false) }
    var includeWatched by remember(generation) { mutableStateOf(mood?.includeWatched ?: false) }
    val panel = remember { Brush.linearGradient(listOf(Color(0xFF482A31), Color(0xFF292337), Color(0xFF141323))) }
    if (trigger != null) trigger { asking = true } else PickMode("Pick for my mood", androidx.compose.material.icons.Icons.Default.Explore,
        true, Modifier.fillMaxWidth()) { asking = true }
    if (asking) GeminiPrompt(if (fromList) "Pick from this list" else "Pick from the movie catalog",
        if (fromList) "Find the closest fit among the eligible movies in your list."
        else "Describe a movie night and pick from matching TMDB titles.",
        "Popular recent Hollywood rom com", { asking = false }, onConfigureTmdb = if (fromList) null else onConfigureTmdb,
        panelBrush = panel, accentColor = MovieGold, options = {
            if (!fromList) DiscoveryButton("Include watched movies · " + if (includeWatched) "On" else "Off",
                onClick = { includeWatched = !includeWatched })
        }) { service, question, profile ->
        val picks = if (fromList) {
            val all = viewModel.rankingSample(profile)
            var pool = all
            while (pool.size > MAX_LIST_CANDIDATES) {
                pool = pool.chunked(MAX_LIST_CANDIDATES).flatMap { batch ->
                    service.rank(question, batch, profile, closest = true).take(3).map { it.item }
                }
            }
            service.rank(question, pool, profile, closest = true)
        } else {
            val filters = com.nuvio.tv.core.gemini.holidayReleaseQuery(question)?.takeUnless { it.television } ?: DiscoveryQuery()
            var suggestionFailure: IOException? = null
            val suggestions = try { service.suggestTitles(question, filters, profile) }
            catch (e: IOException) {
                if (!filters.matchAllKeywords) throw e
                suggestionFailure = e
                emptyList()
            }
            val found = viewModel.suggestedMoodPicks(filters, profile, suggestions, includeWatched)
            if (found.isEmpty()) suggestionFailure?.let { throw it }
            found.shuffled()
        }
        if (picks.isEmpty()) throw IOException("No eligible movie matched. Check your age and watched filters or try another description.")
        viewModel.acceptMood(generation, MoodResults(profile, picks, includeWatched))
    }
    if (mood != null && mood.index == null) {
        Text(if (matches.size == 1) "1 match" else "${matches.size} matches")
        matches.forEachIndexed { index, match ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (touch) Box(Modifier.clickable(role = Role.Button, onClick = { viewModel.showMood(index) })) {
                    DiscoveryMatchCard(match.item, match.reason, compact = true)
                } else androidx.tv.material3.Surface(onClick = { viewModel.showMood(index) }) {
                    DiscoveryMatchCard(match.item, match.reason, compact = true)
                }
                DiscoveryButton("Details", onClick = { onDetails(match.item) })
            }
        }
    }
    val position = mood?.index
    val pick = position?.let(matches::getOrNull)
    if (mood != null && position != null && pick != null) {
        val playFocus = remember { FocusRequester() }
        NuvioDialog(title = "Why this pick", width = 600.dp, contentSpacing = 12.dp, scrollOnTouch = true, containerBrush = panel, containerBorderColor = MovieGold.copy(alpha = .55f), onDismiss = { viewModel.showMood(null) }) {
            DiscoveryMatchCard(pick.item, pick.reason)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DiscoveryButton("Play", modifier = Modifier.focusRequester(playFocus), primary = true, primaryColor = MovieGold, onClick = {
                    viewModel.playRanked(pick.item, mood.owner, mood.includeWatched)
                })
                DiscoveryButton("Details", onClick = {
                    viewModel.showMood(null)
                    onDetails(pick.item)
                })
                if (position < matches.lastIndex) DiscoveryButton("Another pick", onClick = { viewModel.showMood(position + 1) })
                DiscoveryButton("Back to list", onClick = { viewModel.showMood(null) })
            }
            if (!touch) LaunchedEffect(position == matches.lastIndex) { playFocus.requestFocus() }
        }
    }
}
