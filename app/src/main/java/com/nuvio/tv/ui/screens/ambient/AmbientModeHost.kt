package com.nuvio.tv.ui.screens.ambient

import android.content.Context
import android.os.SystemClock
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.ScreensaverSource
import com.nuvio.tv.livetv.ui.KeepScreenAwake
import com.nuvio.tv.ui.wallpaper.localImageCandidates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

@Composable
fun AmbientModeHost(
    controller: AmbientIdleController,
    allowed: Boolean,
    onShown: () -> Unit,
    viewModel: AmbientModeViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isShowing by controller.isShowing.collectAsStateWithLifecycle()
    val slides by viewModel.slides.collectAsStateWithLifecycle()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = settings.enabled && allowed && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val timeoutMs = settings.timeoutMinutes * 60_000L

    LaunchedEffect(active, timeoutMs) {
        if (!active) {
            if (controller.isShowing.value) controller.dismiss()
            return@LaunchedEffect
        }
        controller.lastInteractionAt.collectLatest { interactedAt ->
            delay(interactedAt + timeoutMs - SystemClock.uptimeMillis())
            controller.show()
        }
    }

    val keyboardController = LocalSoftwareKeyboardController.current
    val localView = LocalView.current
    LaunchedEffect(isShowing, settings.source, active) {
        if (isShowing && active) {
            keyboardController?.hide()
            (localView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(localView.windowToken, 0)
            onShown()
            if (settings.source == ScreensaverSource.CATALOGS) viewModel.onShown()
        }
    }

    KeepScreenAwake(isShowing && active)

    AnimatedVisibility(
        visible = isShowing && active,
        enter = fadeIn(tween(900)),
        exit = fadeOut(tween(400))
    ) {
        val modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { controller.dismiss() } }
        when (settings.source) {
            ScreensaverSource.SYSTEM -> Unit
            ScreensaverSource.CATALOGS -> AmbientSlideshow(slides, modifier)
            ScreensaverSource.PHOTOS, ScreensaverSource.FOLDER -> key(settings.photoUris, settings.photoFolder) {
                val context = localView.context
                fun unavailable() {
                    controller.dismiss()
                    Toast.makeText(context, R.string.screensaver_no_photos, Toast.LENGTH_LONG).show()
                }
                val selected = settings
                val photos by produceState<List<AmbientSlide>>(emptyList()) {
                    value = withContext(Dispatchers.IO) {
                        localImageCandidates(context, selected.photoUris, selected.photoFolder)
                            .shuffled().map { AmbientSlide(it, "", it, null, emptyList()) }
                    }
                    if (value.isEmpty()) unavailable()
                }
                AmbientSlideshow(photos, modifier, onAllFailed = ::unavailable)
            }
        }
    }
}
