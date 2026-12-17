package com.nuvio.tv.ui.screens.settings

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.data.stash.StashClient
import com.nuvio.tv.data.stash.StashDetails
import com.nuvio.tv.data.stash.StashItem
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.screens.ambient.AmbientDialogEffect
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.player.formatTime
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.LocalTouchSettings
import kotlinx.coroutines.launch

@Composable
internal fun StashDetailsPage(client: StashClient, images: ImageLoader, item: StashItem,
    onPlay: () -> Unit, onBack: () -> Unit) {
    var details by remember(item) { mutableStateOf<StashDetails?>(null) }
    var error by remember(item) { mutableStateOf<Int?>(null) }
    var retry by remember(item) { mutableIntStateOf(0) }
    val playable = remember(item) { client.mediaUrl(item.paths?.stream) != null }
    LaunchedEffect(item, retry) {
        error = null
        try {
            details = client.details(item.id)
        } catch (e: Exception) {
            error = stashError(e)
        }
    }
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        AmbientDialogEffect(onBack)
        val first = remember { FocusRequester() }
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val touch = LocalTouchSettings.current
        val cover: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                AsyncImage(model = client.mediaUrl(item.paths?.screenshot), imageLoader = images,
                    contentDescription = null, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().then(if (touch) Modifier.heightIn(max = 244.dp) else Modifier)
                        .aspectRatio(16f / 9).clip(RoundedCornerShape(12.dp))
                        .background(NuvioTheme.colors.BackgroundCard))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (playable) SettingsDialogActionButton(stringResource(R.string.cd_play), onPlay,
                        primary = true, modifier = Modifier.focusRequester(first))
                    SettingsDialogActionButton(stringResource(R.string.action_back), onBack,
                        modifier = if (playable) Modifier else Modifier.focusRequester(first))
                }
                if (!playable) Text(stringResource(R.string.stash_no_stream), color = NuvioTheme.colors.TextSecondary)
                error?.let {
                    Text(stringResource(it), color = NuvioTheme.colors.TextSecondary)
                    SettingsDialogActionButton(stringResource(R.string.action_retry), { retry++ })
                }
            }
        }
        val description: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(item.label, style = MaterialTheme.typography.headlineMedium, color = NuvioTheme.colors.TextPrimary)
                if (details == null && error == null) LoadingIndicator()
                details?.let { SceneMetadata(it) }
            }
        }
        if (touch) {
            Column(Modifier.fillMaxSize().background(NuvioTheme.colors.Background)
                .safeDrawingPadding().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text(item.label, style = MaterialTheme.typography.headlineSmall, color = NuvioTheme.colors.TextPrimary)
                cover(Modifier.fillMaxWidth())
                if (details == null && error == null) LoadingIndicator()
                details?.let { SceneMetadata(it) }
            }
            return@Dialog
        }
        LaunchedEffect(Unit) { first.requestFocusAfterFrames() }
        Row(Modifier.fillMaxSize().background(NuvioTheme.colors.Background)
            .padding(horizontal = 40.dp, vertical = 32.dp).onPreviewKeyEvent { event ->
                val key = event.nativeKeyEvent
                when (key.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (playable && key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) onPlay()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (error != null || scroll.maxValue == 0 || scroll.maxValue == Int.MAX_VALUE) return@onPreviewKeyEvent false
                        if (key.action == KeyEvent.ACTION_DOWN) {
                            val step = scroll.viewportSize / 3
                            val delta = if (key.keyCode == KeyEvent.KEYCODE_DPAD_UP) -step else step
                            scope.launch { scroll.scrollTo((scroll.value + delta).coerceIn(0, scroll.maxValue)) }
                        }
                        true
                    }
                    else -> false
                }
            }, horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            cover(Modifier.weight(0.4f))
            description(Modifier.weight(0.6f).verticalScroll(scroll))
        }
    }
}

@Composable
private fun SceneMetadata(scene: StashDetails) {
    val file = scene.files.firstOrNull()
    val stats = listOfNotNull(
        scene.studio?.name, scene.date,
        file?.duration?.takeIf { it > 0 }?.let { formatTime((it * 1000).toLong()) },
        file?.height?.takeIf { it > 0 }?.let { height -> file.width?.takeIf { it > 0 }?.let { "$it × $height" } }
    ).filter(String::isNotBlank)
    if (stats.isNotEmpty()) Text(stats.joinToString("  ·  "), color = NuvioTheme.colors.TextSecondary,
        style = MaterialTheme.typography.bodyMedium)
    val sections = listOf(
        R.string.stash_summary to scene.details,
        R.string.stash_cast to scene.performers.joinToString(", ") { it.name },
        R.string.stash_director to scene.director,
        R.string.stash_tags to scene.tags.joinToString("  ·  ") { it.name }
    ).filterNot { it.second.isNullOrBlank() }
    if (sections.isEmpty()) Text(stringResource(R.string.stash_details_empty), color = NuvioTheme.colors.TextSecondary)
    sections.forEach { (heading, value) ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(heading), style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.Secondary)
            Text(value.orEmpty(), style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextPrimary)
        }
    }
}
