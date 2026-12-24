package com.nuvio.tv.ui.screens.player

import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import androidx.media3.common.AudioAttributes
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAudioTrack

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, shadows = [OnnDtsAudioTrackProviderTest.DtsTrack::class])
@ConscryptMode(ConscryptMode.Mode.OFF)
class OnnDtsAudioTrackProviderTest {
    @Implements(AudioTrack::class)
    class DtsTrack : ShadowAudioTrack() {
        var raw = 0
        var timestampFrames = 0L
        var polls = 0

        @Implementation
        override fun getPlaybackHeadPosition() = raw

        @Implementation
        fun getTimestamp(timestamp: AudioTimestamp): Boolean {
            polls++
            timestamp.nanoTime = System.nanoTime()
            timestamp.framePosition = timestampFrames
            return true
        }
    }

    @Test
    fun encodedDtsTrackUsesFreshTimestampOnlyOnRegressionAndResetsOnFlush() {
        ShadowAudioTrack.addAllowedNonPcmEncoding(AudioFormat.ENCODING_DTS)
        val config = AudioSink.AudioTrackConfig(
            AudioFormat.ENCODING_DTS, 48_000, AudioFormat.CHANNEL_OUT_5POINT1, false, false, 48_000,
        )
        val track = OnnDtsAudioTrackProvider.getAudioTrack(
            config, AudioAttributes.DEFAULT, 77, RuntimeEnvironment.getApplication(),
        )
        try {
            assertEquals(AudioTrack.STATE_INITIALIZED, track.state)
            assertEquals(AudioFormat.ENCODING_DTS, track.audioFormat)
            assertEquals(77, track.audioSessionId)
            val driver = Shadow.extract<DtsTrack>(track)
            driver.raw = 2_048
            assertEquals(2_048, track.playbackHeadPosition)
            assertEquals(0, driver.polls)
            driver.raw = 0
            driver.timestampFrames = 2_560
            assertEquals(2_560, track.playbackHeadPosition)
            assertEquals(1, driver.polls)
            track.flush()
            driver.raw = 512
            assertEquals(512, track.playbackHeadPosition)
        } finally {
            track.release()
        }
    }
}
