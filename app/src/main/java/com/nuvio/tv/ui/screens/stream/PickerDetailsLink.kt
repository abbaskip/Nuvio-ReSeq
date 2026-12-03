package com.nuvio.tv.ui.screens.stream

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.nuvio.tv.core.deeplink.DeepLinkParser
import com.nuvio.tv.domain.deeplink.AppDeepLink

internal fun StreamScreenUiState.singlePickerDetails(userOpenedPicker: Boolean, hasExtraResult: Boolean): AppDeepLink.Meta? {
    if (!userOpenedPicker || !sourcesFinished || hasExtraResult || error != null ||
        autoPlayStream != null || autoPlayPlaybackInfo != null) return null
    val only = allStreams.singleOrNull() ?: return null
    if (!only.isExternal() || only.ytId != null || only.infoHash != null || only.clientResolve != null ||
        only.usenet != null || only.serverTarget != null || only.isDirectUsenet) return null
    return only.externalUrl?.let(DeepLinkParser::parse) as? AppDeepLink.Meta
}

@Composable
internal fun PickerDetailsEffect(state: StreamScreenUiState, hasExtraResult: Boolean, open: ((AppDeepLink.Meta) -> Unit)?) {
    val target = state.singlePickerDetails(userOpenedPicker = open != null, hasExtraResult = hasExtraResult) ?: return
    var opened by rememberSaveable { mutableStateOf(false) }
    val navigate by rememberUpdatedState(open)
    LifecycleResumeEffect(target) {
        if (!opened) {
            opened = true
            navigate?.invoke(target)
        }
        onPauseOrDispose { }
    }
}
