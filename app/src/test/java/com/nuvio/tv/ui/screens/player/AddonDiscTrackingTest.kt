package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.repository.AddonPlayerAction
import com.nuvio.tv.data.repository.AddonPlayerEventTarget
import com.nuvio.tv.data.repository.TrackingAddonPosition
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test

class AddonDiscTrackingTest {
    @Test fun `crossing an episode boundary sends the last and first samples on their own provider timelines`() {
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        val old = AddonPlayerEventTarget("series", "tt1:1:4")
        val next = AddonPlayerEventTarget("series", "tt1:1:5")
        val dispatcher = controller.addonEventDispatcher
        var active: AddonPlayerEventTarget? = old
        every { controller.activeAddonPlayerEventTarget } answers { active }
        every { controller.activeAddonPlayerEventTarget = any() } answers { active = firstArg(); Unit }
        every { controller.activeAddonPlayerEventTarget = null } answers { active = null; Unit }
        every { controller.contentType } returns "series"
        every { controller.profileId } returns 3
        val end = TrackingAddonPosition(old.videoId, 1_199_500, 1_200_000)
        val start = TrackingAddonPosition(next.videoId, 500, 1_200_000)
        controller.updateAddonTrackingAtBoundary(end, end.copy(positionMs = 1_199_900))
        verify(exactly = 0) { dispatcher.player(any(), any(), any(), any(), any()) }
        controller.updateAddonTrackingAtBoundary(end, start)
        verifyOrder {
            dispatcher.player(old, AddonPlayerAction.STOP, end.positionMs, end.durationMs, 3)
            dispatcher.player(next, AddonPlayerAction.START, start.positionMs, start.durationMs, 3)
        }
    }

    @Test fun `disc extras cannot send their position using the feature identity even on heartbeat`() {
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        every { controller.discFeatureTitle } returns "Feature"
        every { controller._uiState } returns MutableStateFlow(PlayerUiState(currentDiscTitle = "Behind the scenes"))
        for (action in AddonPlayerAction.values()) {
            controller.emitAddonPlayerEvent(action)
            controller.emitAddonPlayerEvent(action, resend = true)
        }
        verify(exactly = 0) { controller.addonEventDispatcher }
        verify(exactly = 0) { controller.activeAddonPlayerEventTarget }
    }
}
