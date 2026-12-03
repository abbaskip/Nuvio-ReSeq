package com.nuvio.tv.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.Slider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.components.TrailerPlayer
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.screens.detail.*

@Composable
internal fun MobileTrailer(state: MetaDetailsUiState, send: (MetaDetailsEvent) -> Unit) {
    val shared = state.isSharedTrailerOverlayVisible
    FullscreenTrailer(
        title = state.selectedSharedTrailer?.name ?: "Trailer",
        url = if (shared) state.sharedTrailerUrl else state.trailerUrl,
        audioUrl = if (shared) state.sharedTrailerAudioUrl else state.trailerAudioUrl,
        loading = if (shared) state.isSharedTrailerLoading else state.isTrailerLoading,
        error = if (shared) state.sharedTrailerErrorMessage else null,
        retrySource = { if (shared) send(MetaDetailsEvent.OnRetrySharedTrailer) },
        close = { send(if (shared) MetaDetailsEvent.OnDismissSharedTrailer else MetaDetailsEvent.OnTrailerEnded) }
    )
}

@Composable
internal fun FullscreenTrailer(
    title: String, url: String?, audioUrl: String?, close: () -> Unit,
    loading: Boolean = false, error: String? = null, retrySource: () -> Unit = {}
) {
    var paused by remember(url) { mutableStateOf(false) }
    var muted by rememberSaveable { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    var rendered by remember(url) { mutableStateOf(false) }
    var controls by remember(url) { mutableStateOf(true) }
    var pos by remember(url) { mutableLongStateOf(0L) }
    var length by remember(url) { mutableLongStateOf(0L) }
    var draft by remember(url) { mutableStateOf<Float?>(null) }
    var seek by remember(url) { mutableLongStateOf(0L) }
    var token by remember(url) { mutableIntStateOf(0) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        DisposableEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window
            window?.let {
                WindowCompat.getInsetsController(it, view).apply {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
            }
            onDispose { } // Only the dialog owns this window.
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (url != null && !failed) {
                TrailerPlayer(trailerUrl = url, trailerAudioUrl = audioUrl,
                    isPlaying = true, isPaused = paused, muted = muted, onEnded = close,
                    onFirstFrameRendered = { rendered = true }, onError = { failed = true; rendered = false },
                    seekRequestToken = token, seekDeltaMs = seek,
                    onProgressChanged = { p, d -> pos = p; length = d }, modifier = Modifier.fillMaxSize())
            }
            val accessibility = LocalAccessibilityManager.current
            LaunchedEffect(controls, rendered, paused, draft != null, token) {
                if (controls && rendered && !paused && draft == null) {
                    delay(accessibility?.calculateRecommendedTimeoutMillis(4_000L, containsControls = true) ?: 4_000L)
                    controls = false
                }
            }
            if (rendered) Box(Modifier.matchParentSize().clickable(
                onClickLabel = if (controls) "Hide trailer controls" else "Show trailer controls"
            ) { controls = !controls })
            val showControls = controls || !rendered
            if (showControls) {
                val panel = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                Box(panel.align(Alignment.TopCenter).displayCutoutPadding().padding(8.dp)) { BrowseHeading(title, close) }
                if (error == null && !failed && url != null) {
                    Column(panel.align(Alignment.BottomCenter).safeDrawingPadding().padding(8.dp)) {
                        if (length > 0) Slider(draft ?: (pos.toFloat() / length).coerceIn(0f, 1f),
                            { draft = it }, onValueChangeFinished = {
                                draft?.let { seek = (it * length).toLong() - pos; token++ }; draft = null
                            })
                        Row {
                            Action(if (paused) "Play" else "Pause") { paused = !paused }
                            Action(if (muted) "Unmute" else "Mute") { muted = !muted }
                        }
                    }
                }
            }
            if (!rendered) Column(Modifier.align(Alignment.Center).background(MaterialTheme.colorScheme.surface)
                .padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (failed || error != null || (url == null && !loading)) {
                    Label(error ?: "The trailer could not be played.")
                    Action("Retry") { failed = false; retrySource() }
                } else Label("Loading trailer�")
            }
        }
    }
}

@Composable
internal fun MobileComments(state: MetaDetailsUiState, send: (MetaDetailsEvent) -> Unit, close: () -> Unit) {
    TouchSheet(close) {
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { BrowseHeading("Reviews and comments", close) }
            if (state.meta?.videos?.isNotEmpty() == true) item {
                Row { CommentsMode.entries.forEach { mode -> Action(mode.name.lowercase(), selected = state.commentsMode == mode) {
                    send(MetaDetailsEvent.OnCommentsModeSelected(mode))
                } } }
                if (state.commentsMode == CommentsMode.EPISODE) LazyRow { items(state.episodesForSeason) { ep ->
                    Action("S${ep.displaySeason}E${ep.displayEpisode}", selected = ep.id == state.commentsEpisodeTarget?.id) {
                        send(MetaDetailsEvent.OnCommentsEpisodeSelected(ep))
                    }
                } }
            }
            if (state.isCommentsLoading) item { Label("Loading comments…") }
            state.commentsError?.let { item { Label(it); Action("Retry") { send(MetaDetailsEvent.OnRetryComments) } } }
            if (state.comments.isEmpty() && !state.isCommentsLoading && state.commentsError == null) item { Label("No comments yet.") }
            items(state.comments, key = { it.id }) { review ->
                var reveal by remember(review.id) { mutableStateOf(false) }
                Label(review.authorDisplayName + (review.rating?.let { " · $it/10" } ?: ""), strong = true)
                if (!review.hasSpoilerContent || reveal) Label(review.comment)
                else Action("Show spoiler") { reveal = true }
            }
            if (state.commentsCurrentPage < state.commentsPageCount) item {
                Action(if (state.isCommentsLoadingMore) "Loading…" else "More comments") { send(MetaDetailsEvent.OnLoadMoreComments) }
            }
        }
    }
}
