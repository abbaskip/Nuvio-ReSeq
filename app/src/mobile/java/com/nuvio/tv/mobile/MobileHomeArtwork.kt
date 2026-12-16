package com.nuvio.tv.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import com.nuvio.tv.ui.screens.home.HomeViewModel
import com.nuvio.tv.ui.screens.home.resolveCwMeta
import com.nuvio.tv.ui.screens.home.toProgressSeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal data class HomeImage(val url: String, val logo: Boolean = false)

internal fun homeImages(vararg urls: String?, logo: String? = null): List<HomeImage> {
    fun String?.clean() = this?.trim()?.takeUnless { it.isEmpty() || it.equals("null", true) }
    val photos = urls.mapNotNull { it.clean() }.distinct().map { HomeImage(it) }
    val brand = logo.clean()?.takeUnless { url -> photos.any { it.url == url } }
    return if (brand == null) photos else photos + HomeImage(brand, logo = true)
}

internal fun ContinueWatchingItem.homeImages(useStills: Boolean, hideUnwatched: Boolean): List<HomeImage> =
    when (this) {
        is ContinueWatchingItem.InProgress -> homeImages(
            episodeThumbnail.takeIf { useStills }, customLandscapePoster, progress.backdrop,
            progress.poster, originalPoster, logo = progress.logo)
        is ContinueWatchingItem.NextUp -> homeImages(
            info.thumbnail.takeIf { useStills && !hideUnwatched }, customLandscapePoster, info.backdrop,
            info.poster, originalPoster, logo = info.logo)
    }

internal fun remainingImages(initial: List<HomeImage>, extra: List<HomeImage>): List<HomeImage> {
    val tried = initial.filterNot { it.logo }.mapTo(mutableSetOf()) { it.url }
    return (extra + initial.filter { it.logo }).filter { tried.add(it.url) }
}

@Composable
internal fun ContinueArtwork(entry: ContinueWatchingItem, useStills: Boolean, hideUnwatched: Boolean,
    connected: Boolean, vm: HomeViewModel) {
    val images = remember(entry, useStills, hideUnwatched) { entry.homeImages(useStills, hideUnwatched) }
    val seed = remember(entry) {
        when (entry) {
            is ContinueWatchingItem.InProgress -> entry.progress
            is ContinueWatchingItem.NextUp -> entry.info.toProgressSeed()
        }
    }
    key(seed.contentType, seed.contentId, seed.videoId, images) {
        HomeArtwork(seed.name, images.filterNot { it.logo }) {
            // Only a visible card which ran out of pictures needs a catalogue lookup.
            // Reuse Home's profile-scoped, coalesced loads and its negative cache.
            val extra by produceState(emptyList<HomeImage>(), connected, vm) {
                val cached = vm.metaRepository.getCachedMeta(seed.contentType, seed.contentId)
                if (cached != null) {
                    value = homeImages(cached.background, cached.landscapePoster, cached.poster,
                        cached.rawPosterUrl, logo = cached.logo)
                } else if (connected) {
                    delay(250)
                    try {
                        val meta = vm.resolveCwMeta(seed)
                        value = homeImages(meta?.backdropUrl, meta?.poster, logo = meta?.logo)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Keep the local brand or title if the metadata provider is unavailable.
                    }
                }
            }
            HomeArtwork(seed.name, remainingImages(images, extra))
        }
    }
}

// Each failed URL advances once. A new title or artwork list gets its own error state.
@Composable
internal fun HomeArtwork(title: String, images: List<HomeImage>, description: String? = null,
    showTitle: Boolean = true, exhausted: (@Composable () -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val gradient = Brush.linearGradient(listOf(lerp(colors.background, colors.primary, .46f), colors.background))
    key(title, images) {
        var index by remember { mutableIntStateOf(0) }
        val image = images.getOrNull(index)
        Box(Modifier.fillMaxSize().background(gradient).clearAndSetSemantics {
            if (description != null) contentDescription = description
        }, contentAlignment = Alignment.Center) {
            if (image != null) {
                val attempt = index
                key(image.url) {
                    AsyncImage(image.url, null,
                        if (image.logo) Modifier.fillMaxSize().padding(12.dp) else Modifier.fillMaxSize(),
                        contentScale = if (image.logo) ContentScale.Fit else ContentScale.Crop,
                        onError = { if (index == attempt) index++ })
                }
            } else if (exhausted != null) {
                exhausted()
            } else if (showTitle) {
                Text(title, Modifier.padding(10.dp), color = colors.onBackground,
                    fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 18.sp,
                    maxLines = 3, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
