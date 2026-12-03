package com.nuvio.tv.mobile

import android.app.PendingIntent
import android.content.Intent
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.core.playbackqueue.RemotePlayback
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class ConnectSystemControlsTest {
    @Test fun androidControlsExposeTheRemoteTimelineAndDeliverPausePlaySkipAndSeek() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val calls = LinkedBlockingQueue<String>()
        lateinit var session: MediaSession
        val sample = RemotePlayback(false, 11_000, 60_000, canPause = true, canSeek = true)
        instrumentation.runOnMainSync {
            val open = PendingIntent.getActivity(context, 0, Intent(context, MobileActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            session = connectMediaSession(context, open, { calls.add(it) }, { calls.add("seek=$it") })
            session.updateConnectPlayback(sample, active = true, next = true)
        }
        try {
            val system = MediaController(context, session.sessionToken)
            assertEquals(MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE, system.playbackInfo.playbackType)
            val paused = requireNotNull(system.playbackState)
            assertEquals(11_000L, paused.position)
            assertTrue(paused.actions and PlaybackState.ACTION_SEEK_TO != 0L)
            assertTrue(paused.actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
            system.transportControls.apply { play(); pause(); skipToNext(); seekTo(26_000) }
            assertEquals(listOf("play", "pause", "next", "seek=26000"), List(4) { calls.poll(4, TimeUnit.SECONDS) })
            instrumentation.runOnMainSync { session.updateConnectPlayback(RemotePlayback(), active = false, next = false) }
            assertEquals(0L, requireNotNull(system.playbackState).actions)
            assertFalse(session.isActive)
        } finally { instrumentation.runOnMainSync { session.release() } }
    }
}
