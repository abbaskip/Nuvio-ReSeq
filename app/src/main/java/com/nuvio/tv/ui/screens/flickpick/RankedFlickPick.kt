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
import com.nuvio.tv.core.gemini.holidayReleaseQuery
import com.nuvio.tv.domain.model.DiscoveryQuery
import com.nuvio.tv.ui.screens.search.DiscoveryMatchCard
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.search.GeminiPrompt
import java.io.IOException

@Composable
internal fun RankedFlickPick(viewModel: FlickPickViewModel, fromList: Boolean,
    trigger: @Composable ((() -> Unit) -> Unit)? = null) {
    var asking by remember { mutableStateOf(false) }
    var matches by remember { mutableStateOf(emptyList<RankedTitle>()) }
    var owner by remember { mutableIntStateOf(-1) }
    var position by remember { mutableIntStateOf(0) }
    if (trigger != null) trigger { asking = true } else PickMode("Pick for my mood", androidx.compose.material.icons.Icons.Default.Explore,
        true, Modifier.fillMaxWidth()) { asking = true }
    if (asking) GeminiPrompt(if (fromList) "Pick from this list" else "Pick from the movie catalog",
        if (fromList) "Gemini compares your request with unwatched movies from this list."
        else "Your words set the catalog filters. Your age limit still applies. Gemini can interpret your request and rank the matching unwatched movies.",
        if (fromList) "Something like Game Night" else "90s Christmas movies", { asking = false }) { service, question, profile ->
        val query = if (fromList) null else service.interpret(question, DiscoveryQuery(),
            viewModel.state.value.genres.associate { it.id to it.name }, profile, forMoviePick = true)
        if (query?.television == true) throw IOException("Flick Pick plays movies. Use Advanced Discover for TV shows.")
        val candidates = if (query == null) viewModel.rankingSample(profile) else viewModel.catalogMoodSample(query, profile)
        if (fromList && candidates.isEmpty()) throw IOException("No eligible movies in this list sample. Try Discover for a catalog pick.")
        val ranked = service.rank(question, candidates, profile, query).ifEmpty {
            if (query == null || query != holidayReleaseQuery(question)) emptyList()
            else candidates.map { movie ->
                RankedTitle(movie, "Matches the catalog’s ${query.keywords} theme and was released in ${movie.releaseInfo ?: "the requested decade"}.")
            }
        }
        val picks = if (ranked.isEmpty() && query != null) viewModel.suggestedMoodPicks(query, profile,
            service.suggestTitles(question, query, profile)) else ranked
        if (picks.isEmpty()) throw IOException("No eligible catalog title matched this request. Try a different description.")
        owner = profile
        position = 0
        matches = picks
    }
    val pick = matches.getOrNull(position)
    if (pick != null && viewModel.isCurrentProfile(owner)) {
        val playFocus = remember { FocusRequester() }
        NuvioDialog(title = "Why this pick", width = 600.dp, contentSpacing = 12.dp, onDismiss = { matches = emptyList() }) {
            DiscoveryMatchCard(pick.item, pick.reason)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DiscoveryButton("Play", modifier = Modifier.focusRequester(playFocus), primary = true, onClick = {
                    matches = emptyList()
                    viewModel.playRanked(pick.item, owner)
                })
                if (position < matches.lastIndex) DiscoveryButton("Another pick", onClick = { position++ })
                DiscoveryButton(if (fromList) "Back to list" else "Back to Discover", onClick = { matches = emptyList() })
            }
            LaunchedEffect(position == matches.lastIndex) { playFocus.requestFocus() }
        }
    }
}
