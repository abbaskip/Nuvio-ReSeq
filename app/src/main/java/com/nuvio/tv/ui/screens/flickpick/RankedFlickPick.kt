package com.nuvio.tv.ui.screens.flickpick

import androidx.compose.runtime.*
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.nuvio.tv.core.gemini.RankedTitle
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.search.GeminiPrompt
import java.io.IOException

@Composable
internal fun RankedFlickPick(viewModel: FlickPickViewModel) {
    var asking by remember { mutableStateOf(false) }
    var matches by remember { mutableStateOf(emptyList<RankedTitle>()) }
    var owner by remember { mutableIntStateOf(-1) }
    var position by remember { mutableIntStateOf(0) }
    Button(onClick = { asking = true }) { Text("Pick for my mood") }
    if (asking) GeminiPrompt("Pick from this list", "Sends your request and a sample of eligible movie titles and descriptions to Gemini.",
        "Something like Game Night", { asking = false }) { service, question, profile ->
        val candidates = viewModel.rankingSample(profile)
        if (candidates.isEmpty()) throw IOException("No eligible movies in this sample. Try another list or the regular pick.")
        val ranked = service.rank(question, candidates, profile)
        if (ranked.isEmpty()) throw IOException("No movies in this sample matched. Try another description.")
        owner = profile
        position = 0
        matches = ranked
    }
    val pick = matches.getOrNull(position)
    if (pick != null && viewModel.isCurrentProfile(owner)) {
        NuvioDialog(title = pick.item.name, subtitle = pick.reason, onDismiss = { matches = emptyList() }) {
            Button(onClick = {
                matches = emptyList()
                viewModel.playRanked(pick.item, owner)
            }) { Text("Play") }
            if (position < matches.lastIndex) Button(onClick = { position++ }) { Text("Another pick") }
            Button(onClick = { matches = emptyList() }) { Text("Back to list") }
        }
    }
}
