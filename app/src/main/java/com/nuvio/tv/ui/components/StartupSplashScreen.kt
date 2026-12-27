package com.nuvio.tv.ui.components

import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.R
import kotlinx.coroutines.delay

@Composable
internal fun StartupSplashScreen(loadingState: StartupLoadingState, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.cd_nuvio_logo)
    val background = colorResource(R.color.splash_background)
    Box(modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
        // Different YUV decoders round near-black pixels differently. Fade only the empty
        // margin into the window color so letterboxing stays seamless on phones and TVs.
        Box(Modifier.aspectRatio(16f / 9f).drawWithCache {
            val clear = background.copy(alpha = 0f)
            val stops = arrayOf(0f to background, 0.1f to clear, 0.9f to clear, 1f to background)
            val vertical = Brush.verticalGradient(*stops)
            val horizontal = Brush.horizontalGradient(*stops)
            onDrawWithContent {
                drawContent()
                drawRect(vertical)
                drawRect(horizontal)
            }
        }) {
            if (loadingState.animationPlaying != false) {
                OrbitalAnimation(loadingState, description)
            } else {
                Image(painterResource(R.drawable.orbital_splash_end), description, Modifier.fillMaxSize())
            }
        }
        if (loadingState.animationPlaying == false && !loadingState.complete) {
            LoadingIndicator(Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp))
        }
    }
}

@Composable
private fun OrbitalAnimation(loadingState: StartupLoadingState, description: String) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(player, loadingState) {
        loadingState.animationPlaying = true
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) loadingState.animationPlaying = false
            }

            override fun onPlayerError(error: PlaybackException) {
                loadingState.animationPlaying = false
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            if (loadingState.animationPlaying == true) loadingState.animationPlaying = null
        }
    }
    DisposableEffect(player) {
        player.setMediaItem(MediaItem.fromUri("rawresource:///${R.raw.orbital_splash}"))
        player.prepare()
        player.play()
        onDispose { player.release() }
    }
    LaunchedEffect(player, loadingState) {
        // A stalled decoder must never hold the app behind the 5.2 second clip.
        delay(7_000)
        loadingState.animationPlaying = false
    }
    // TextureView participates in the same exit fade as the surrounding Compose layer.
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { viewContext ->
            TextureView(viewContext).apply {
                contentDescription = description
                isOpaque = false
                player.setVideoTextureView(this)
            }
        }
    )
}
