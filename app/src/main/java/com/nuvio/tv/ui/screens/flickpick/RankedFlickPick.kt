package com.nuvio.tv.ui.screens.flickpick

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.nuvio.tv.core.gemini.RankedTitle
import com.nuvio.tv.core.gemini.holidayReleaseQuery
import com.nuvio.tv.domain.model.DiscoveryQuery
import com.nuvio.tv.ui.screens.search.DiscoveryMatchCard
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.search.GeminiPrompt
import java.io.IOException

@Composable
internal fun RankedFlickPick(viewModel: FlickPickViewModel, fromList: Boolean) {
    var asking by remember { mutableStateOf(false) }
    var matches by remember { mutableStateOf(emptyList<RankedTitle>()) }
    var owner by remember { mutableIntStateOf(-1) }
    var position by remember { mutableIntStateOf(0) }
    Button(onClick = { asking = true }, modifier = Modifier.fillMaxWidth()) { Text("Pick for my mood") }
    if (asking) GeminiPrompt(if (fromList) "Pick from this list" else "Pick from the movie catalog",
        if (fromList) "Gemini compares your request with unwatched movies from this list."
        else "Your words set the catalog filters. Your age limit still applies. Gemini can interpret your request and rank the matching unwatched movies.",
        if (fromList) "Something like Game Night" else "90s Christmas movies", { asking = false }) { service, question, profile ->
        val query = if (fromList) null else service.interpret(question, DiscoveryQuery(),
            viewModel.state.value.genres.associate { it.id to it.name }, profile, forMoviePick = true)
        if (query?.television == true) throw IOException("Flick Pick plays movies. Use Advanced Discover for TV shows.")
        val candidates = if (query == null) viewModel.rankingSample(profile) else viewModel.catalogMoodSample(query, profile)
        if (candidates.isEmpty()) throw IOException(if (fromList) "No eligible movies in this list sample. Try Discover for a catalog pick."
            else "No unwatched movies in the matching catalog pages meet your request and age limit.")
        val ranked = service.rank(question, candidates, profile, query).ifEmpty {
            if (query == null || query != holidayReleaseQuery(question)) emptyList()
            else candidates.map { movie ->
                RankedTitle(movie, "Matches the catalog’s ${query.keywords} theme and was released in ${movie.releaseInfo ?: "the requested decade"}.")
            }
        }
        if (ranked.isEmpty()) throw IOException("Gemini found no close match among the eligible movies. Try a different description.")
        owner = profile
        position = 0
        matches = ranked
    }
    val pick = matches.getOrNull(position)
    if (pick != null && viewModel.isCurrentProfile(owner)) {
        val playFocus = remember { FocusRequester() }
        NuvioDialog(title = "Why this pick", width = 600.dp, contentSpacing = 12.dp, onDismiss = { matches = emptyList() }) {
            DiscoveryMatchCard(pick.item, pick.reason)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(modifier = Modifier.focusRequester(playFocus), onClick = {
                    matches = emptyList()
                    viewModel.playRanked(pick.item, owner)
                }) { Text("Play") }
                if (position < matches.lastIndex) Button(onClick = { position++ }) { Text("Another pick") }
                Button(onClick = { matches = emptyList() }) { Text(if (fromList) "Back to list" else "Back to Discover") }
            }
            LaunchedEffect(position == matches.lastIndex) { playFocus.requestFocus() }
        }
    }
}
