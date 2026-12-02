package com.nuvio.tv.ui.screens.search

import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.Explore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.DiscoveryQuery
import com.nuvio.tv.ui.theme.NuvioTheme

internal fun DiscoveryQuery.matchSummary(genreNames: Map<Int, String>): String = buildList {
    add(if (television) "TV series" else "movies")
    if (keywordTerms.isNotEmpty()) add(keywordTerms.joinToString(if (matchAllKeywords) " + " else " or ") { it.text })
    if (dateFrom.isNotBlank() || dateTo.isNotBlank()) {
        add(listOfNotNull(dateFrom.takeIf(String::isNotBlank)?.let { "from $it" },
            dateTo.takeIf(String::isNotBlank)?.let { "through $it" }).joinToString(" "))
    }
    if (genres.isNotEmpty()) add(genres.map { genreNames[it] ?: it.toString() }.joinToString(if (matchAllGenres) " + " else " or "))
    if (excludedGenres.isNotEmpty()) add("excluding " + excludedGenres.joinToString { genreNames[it] ?: it.toString() })
    if (titleTerms.isNotEmpty()) add("title contains " + titleTerms.joinToString(if (matchAllTitles) " + " else " or ") { it.text })
    if (originalLanguage.isNotBlank()) add(originalLanguage)
    if (runtimeFrom.isNotBlank()) add("at least $runtimeFrom min")
    if (runtimeTo.isNotBlank()) add("up to $runtimeTo min")
    if (minimumRating.isNotBlank()) add("rated $minimumRating or higher")
    if (minimumVotes.isNotBlank()) add("at least $minimumVotes votes")
    if (certification.isNotBlank()) add("$certificationCountry $certification")
    if (seriesStatus.isNotBlank()) add(mapOf("0" to "returning", "3" to "ended", "4" to "canceled").getValue(seriesStatus))
    if (hideWatched) add("unwatched")
}.joinToString(" · ")

@Composable
internal fun DiscoveryMatchCard(item: MetaPreview, reason: String, compact: Boolean = false) {
    val colors = NuvioTheme.colors
    val type = MaterialTheme.typography
    val shape = RoundedCornerShape(if (compact) 12.dp else 18.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.TintedPanel)
        .border(1.dp, colors.MutedAccent.copy(alpha = .28f), shape)) {
        Row(Modifier.fillMaxWidth().background(colors.MutedAccent.copy(alpha = .12f))
            .padding(horizontal = if (compact) 10.dp else 18.dp, vertical = if (compact) 6.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(if (compact) 16.dp else 21.dp), tint = colors.MutedAccent)
            Text(reason, color = colors.TextPrimary, style = if (compact) type.bodySmall else type.bodyLarge,
                maxLines = if (compact) 2 else 4, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth().padding(if (compact) 8.dp else 14.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(if (compact) 62.dp else 100.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp))
                .background(colors.BackgroundElevated), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Movie, contentDescription = null, tint = colors.MutedAccent)
                AsyncImage(model = item.poster ?: item.background, contentDescription = null,
                    contentScale = if (item.poster != null) ContentScale.Fit else ContentScale.Crop, modifier = Modifier.matchParentSize())
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 7.dp)) {
                Text(item.name, color = colors.TextPrimary, style = if (compact) type.titleMedium else type.headlineSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                val details = listOfNotNull(item.releaseInfo?.takeIf(String::isNotBlank),
                    item.genres.take(2).joinToString(" · ").takeIf(String::isNotBlank),
                    item.imdbRating?.takeIf { it > 0 }?.let { "★ " + java.text.DecimalFormat("0.0").format(it) })
                if (details.isNotEmpty()) Text(details.joinToString("   ·   "), color = colors.MutedAccent,
                    style = type.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.description?.takeIf(String::isNotBlank) ?: "No synopsis available.",
                    style = if (compact) type.bodySmall else type.bodyMedium, color = colors.TextSecondary,
                    maxLines = if (compact) 3 else 5, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
