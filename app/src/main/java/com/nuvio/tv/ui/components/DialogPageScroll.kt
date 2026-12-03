package com.nuvio.tv.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch

@Composable
internal fun Modifier.dialogPageScroll(scroll: ScrollState): Modifier {
    val scope = rememberCoroutineScope()
    return onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || scroll.viewportSize <= 0) return@onPreviewKeyEvent false
        val step = scroll.viewportSize * 0.6f
        val delta = when (event.key) {
            Key.DirectionDown -> if (scroll.canScrollForward) step else return@onPreviewKeyEvent false
            Key.DirectionUp -> if (scroll.canScrollBackward) -step else return@onPreviewKeyEvent false
            else -> return@onPreviewKeyEvent false
        }
        scope.launch { scroll.animateScrollBy(delta) }
        true
    }
}
