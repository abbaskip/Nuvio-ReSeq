package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.Subtitle
import org.junit.Assert.*
import org.junit.Test

class AssSubtitleStyleSelectionTest {
    private val state = PlayerUiState(
        subtitleStyle = SubtitleStyleSettings(size = 160),
        assSubtitleStyle = SubtitleStyleSettings(size = 90),
        subtitleTracks = listOf(TrackInfo(0, "Styled", "en", codec = "ssa"),
            TrackInfo(1, "Plain", "en", codec = "subrip")),
        selectedSubtitleTrackIndex = 0,
        internalPlayerEngine = InternalPlayerEngine.MVP_PLAYER
    )

    @Test fun switchingTracksRestoresTheIndependentSize() {
        assertEquals(90, state.editableSubtitleStyle.size)
        assertEquals(160, state.copy(selectedSubtitleTrackIndex = 1).editableSubtitleStyle.size)
        assertEquals(160, state.copy(selectedSubtitleTrackIndex = -1).editableSubtitleStyle.size)
        assertEquals(90, state.copy(selectedSubtitleTrackIndex = 1,
            selectedAddonSubtitle = Subtitle("local", "https://fixture.invalid/file.ass", "en", "fixture", null))
            .editableSubtitleStyle.size)
    }

    @Test fun authoredStyleOverridesAreOptIn() {
        assertFalse(state.editableSubtitleStyle.customizeAss)
        assertTrue(state.copy(assSubtitleStyle = state.assSubtitleStyle.copy(customizeAss = true))
            .editableSubtitleStyle.customizeAss)
        assertFalse(state.subtitleStyle.customizeAss)
    }
}
