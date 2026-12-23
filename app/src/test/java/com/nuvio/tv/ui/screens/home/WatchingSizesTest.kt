package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchingSizesTest {
    @Test fun onlyLandscapeRowsChangeWithThumbnailSize() {
        for (style in ContinueWatchingCardStyle.entries) {
            val state = HomeUiState(continueWatchingCardStyle = style)
            fun sizes(width: Int) = listOf(
                state.modernWatchingSize(width.dp),
                classicWatchingSize(126.dp, 189.dp, style, false, width.dp),
                gridWatchingSize(126.dp, 189.dp, style, width / 126f)
            )
            for ((small, large) in sizes(100).zip(sizes(140))) {
                if (style == ContinueWatchingCardStyle.POSTER) {
                    assertEquals(small, large)
                } else {
                    assertTrue(small.width < large.width)
                    assertEquals(small.width / small.height, large.width / large.height, 0.001f)
                }
            }
        }
    }

    @Test fun gridDefaultSizesAndClassicLandscapeOverride() {
        assertEquals(DpSize(220.dp, 124.dp), gridWatchingSize(126.dp, 189.dp, ContinueWatchingCardStyle.CARD, 1f))
        assertEquals(DpSize(320.dp, 128.dp), gridWatchingSize(126.dp, 189.dp, ContinueWatchingCardStyle.WIDE, 1f))
        fun landscape(width: Int) = classicWatchingSize(width.dp, (width * 1.5f).dp,
            ContinueWatchingCardStyle.POSTER, true, 112.dp)
        assertEquals(landscape(104), landscape(140))
    }
}
