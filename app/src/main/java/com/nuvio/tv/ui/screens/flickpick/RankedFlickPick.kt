package com.nuvio.tv.ui.screens.flickpick

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Explore
import com.nuvio.tv.ui.screens.search.DiscoveryButton
import androidx.tv.material3.Text
import com.nuvio.tv.core.gemini.RankedTitle
import com.nuvio.tv.core.gemini.MAX_LIST_CANDIDATES
import com.nuvio.tv.domain.model.DiscoveryQuery
import com.nuvio.tv.ui.screens.search.DiscoveryMatchCard
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.search.GeminiPrompt
import java.io.IOException

@Composable
internal fun RankedFlickPick(viewModel: FlickPickViewModel, fromList: Boolean,
    trigger: @Composable ((() -> Unit) -> Unit)? = null) {
    var asking by remember { mutableStateOf(false) }
    var matches by remember(fromList) { mutableStateOf(emptyList<RankedTitle>()) }
    var includeWatched by remember(fromList) { mutableStateOf(false) }
    var resultsIncludeWatched by remember(fromList) { mutableStateOf(false) }
    var owner by remember { mutableIntStateOf(-1) }
    var showList by remember { mutableStateOf(false) }
    var position by remember { mutableIntStateOf(0) }
    if (trigger != null) trigger { asking = true } else PickMode("Pick for my mood", androidx.compose.material.icons.Icons.Default.Explore,
        true, Modifier.fillMaxWidth()) { asking = true }
    if (asking) GeminiPrompt(if (fromList) "Pick from this list" else "Pick from the movie catalog",
        if (fromList) "Find the closest fit among the eligible movies in your list."
        else "Describe a movie night and pick from matching TMDB titles.",
        if (fromList) "Something like Game Night" else "90s Christmas movies", { asking = false }, options = {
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
        resultsIncludeWatched = includeWatched
        owner = profile
        showList = false
        position = 0
        matches = picks
    }
    if (showList && viewModel.isCurrentProfile(owner)) {
        Text(if (matches.size == 1) "1 match" else "${matches.size} matches")
        matches.forEachIndexed { index, match ->
            androidx.tv.material3.Surface(onClick = { position = index; showList = false }) {
                DiscoveryMatchCard(match.item, match.reason, compact = true)
            }
        }
    }
    val pick = matches.getOrNull(position)?.takeUnless { showList }
    if (pick != null && viewModel.isCurrentProfile(owner)) {
        val playFocus = remember { FocusRequester() }
        NuvioDialog(title = "Why this pick", width = 600.dp, contentSpacing = 12.dp, onDismiss = { showList = true }) {
            DiscoveryMatchCard(pick.item, pick.reason)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DiscoveryButton("Play", modifier = Modifier.focusRequester(playFocus), primary = true, onClick = {
                    matches = emptyList()
                    viewModel.playRanked(pick.item, owner, resultsIncludeWatched)
                })
                if (position < matches.lastIndex) DiscoveryButton("Another pick", onClick = { position++ })
                DiscoveryButton("Back to list", onClick = { showList = true })
            }
            LaunchedEffect(position == matches.lastIndex) { playFocus.requestFocus() }
        }
    }
}
