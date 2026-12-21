package com.nuvio.tv.ui.screens.tvmix

import androidx.compose.runtime.*
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.livetv.ui.ChannelOrigin
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.search.GeminiPrompt
import java.io.IOException

data class CatalogMixSource(val name: String, val items: List<MetaPreview>, val origin: ChannelOrigin? = null) {
    constructor(row: com.nuvio.tv.domain.model.CatalogRow) : this(row.catalogName, row.items, ChannelOrigin(row))
}

@Composable
internal fun CatalogMixAction(name: String, items: List<MetaPreview>, open: (String, List<MetaPreview>) -> Unit) {
    val shows = remember(items) { items.filter { isSeriesLikeType(it.apiType) && it.id.isNotBlank() }.distinctBy { it.id } }
    if (shows.isEmpty()) return
    var choosing by remember(name) { mutableStateOf(false) }
    var refining by remember(name) { mutableStateOf(false) }
    Button(onClick = { choosing = true }) { Text("Play as TV Mix") }
    if (choosing) NuvioDialog(title = name, subtitle = "Play episodes from the ${shows.size} loaded shows in a temporary mix.",
        onDismiss = { choosing = false }) {
        Button(onClick = { choosing = false; open(name, shows) }) { Text("Start mix") }
        Button(onClick = { choosing = false; refining = true }) { Text("Refine with AI") }
        Button(onClick = { choosing = false }) { Text("Cancel") }
    }
    if (refining) GeminiPrompt("Refine this mix", "Your AI provider selects from a sample of these shows using titles and descriptions.",
        "Workplace comedies", { refining = false }) { service, question, owner ->
        val matches = service.rank(question, shows, owner)
        if (matches.isEmpty()) throw IOException("No shows in this sample matched.")
        open(name, matches.map { it.item })
    }
}
