package com.nuvio.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.data.local.MediaCardSizes
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.NuvioComponents

internal val LocalMediaCardSizes = staticCompositionLocalOf { MediaCardSizes() }
val LocalLandscapePosterMode = staticCompositionLocalOf { false }
val LocalAlwaysBackdropWithLogo = staticCompositionLocalOf { false }

@Immutable
data class PosterCardStyle(
    val width: Dp = NuvioComponents.tokens.posterCard.width,
    val height: Dp = NuvioComponents.tokens.posterCard.height,
    val cornerRadius: Dp = NuvioComponents.tokens.posterCard.cornerRadius,
    val focusedBorderWidth: Dp = NuvioComponents.tokens.posterCard.focusedBorderWidth,
    val focusedScale: Float = NuvioComponents.tokens.posterCard.focusedScale,
    val fitPoster: Boolean = false
) {
    internal val thumbnailWidth: Dp
        @Composable get() = height * LocalMediaCardSizes.current.thumbnailScale

    val aspectRatio: Float
        get() = width.value / height.value
}

object PosterCardDefaults {
    val Style = PosterCardStyle()

    @Composable
    internal fun detailThumbnail(cornerRadius: Dp): PosterCardStyle {
        val scale = LocalMediaCardSizes.current.thumbnailScaleFromDefault
        return PosterCardStyle(
            width = 260.dp * scale,
            height = 146.dp * scale,
            cornerRadius = cornerRadius,
            focusedBorderWidth = NuvioTheme.spacing.xxs,
            focusedScale = 1.02f
        )
    }
}
