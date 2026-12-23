package com.nuvio.tv.data.local

import kotlin.math.roundToInt

/** Both widths use the original portrait width as the reference for layout-specific scaling. */
internal data class MediaCardSizes(
    val posterWidthDp: Int = DEFAULT_WIDTH,
    val thumbnailWidthDp: Int = posterWidthDp
) {
    val posterPercent get() = (posterWidthDp * 100f / DEFAULT_WIDTH).roundToInt()
    val thumbnailPercent get() = (thumbnailWidthDp * 100f / DEFAULT_WIDTH).roundToInt()
    val posterScaleFromDefault get() = posterWidthDp.toFloat() / DEFAULT_WIDTH
    val thumbnailScale get() = thumbnailWidthDp.toFloat() / posterWidthDp
    val thumbnailScaleFromDefault get() = thumbnailWidthDp.toFloat() / DEFAULT_WIDTH

    companion object {
        const val DEFAULT_WIDTH = 126
        fun widthForPercent(percent: Int) = (DEFAULT_WIDTH * percent.coerceIn(60, 125) / 100f).roundToInt()
    }
}
