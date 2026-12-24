@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

// Keep normal Media3 track creation for every path except direct DTS on the onn 4K Pro.
internal val OnnDtsAudioTrackProvider = DefaultAudioSink.AudioTrackProvider { config, attributes, sessionId, context ->
    if (!config.needsDtsClockGuard()) {
        DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attributes, sessionId, context)
    } else {
        OnnDtsAudioTrack(config, attributes.audioAttributesV21.audioAttributes, sessionId)
    }
}

internal fun AudioSink.AudioTrackConfig.needsDtsClockGuard(): Boolean =
    encoding == AudioFormat.ENCODING_DTS && !tunneling && !offload

private class OnnDtsAudioTrack(
    config: AudioSink.AudioTrackConfig,
    attributes: android.media.AudioAttributes,
    sessionId: Int,
) : AudioTrack(
    attributes,
    Util.getAudioFormat(config.sampleRate, config.channelConfig, config.encoding),
    config.bufferSize,
    MODE_STREAM,
    sessionId,
) {
    private val head = DtsPlaybackHead(config.sampleRate, System.nanoTime())
    private val stamp = AudioTimestamp()

    override fun getPlaybackHeadPosition(): Int {
        val raw = super.getPlaybackHeadPosition()
        if (!head.acceptRaw(raw, System.nanoTime()) && super.getTimestamp(stamp)) {
            head.acceptTimestamp(stamp.framePosition, stamp.nanoTime, System.nanoTime())
        }
        return head.position
    }

    override fun flush() {
        super.flush()
        head.reset(System.nanoTime())
    }

    override fun stop() {
        super.stop()
        head.reset(System.nanoTime())
    }
}

/**
 * Media3 counts any backward step as a full 32-bit wrap. On jarvis2 we observed its estimate
 * stuck near 2^32 frames while the DTS hardware timestamp continued advancing normally.
 * Filter only the playback head, leaving timestamp validation and encoded writes to Media3.
 */
internal class DtsPlaybackHead(private val sampleRate: Int, private var startNs: Long) {
    var position = 0
        private set
    private var advancedNs = startNs

    fun reset(nowNs: Long) {
        position = 0
        advancedNs = nowNs
        startNs = nowNs
    }

    // Request an independent timestamp only for a suspect step or a stalled counter.
    fun acceptRaw(raw: Int, nowNs: Long): Boolean {
        if (raw == position) return nowNs - advancedNs < TOLERANCE_NS
        return advance(raw, nowNs)
    }

    fun acceptTimestamp(frames: Long, stampNs: Long, nowNs: Long) {
        if (frames < 0 || stampNs < startNs || nowNs - stampNs !in 0..TOLERANCE_NS) return
        advance(frames.toInt(), nowNs)
    }

    private fun advance(candidate: Int, nowNs: Long): Boolean {
        // Int subtraction deliberately wraps, so 0xfffffff0 -> 0x10 is +32 frames.
        val step = candidate - position
        val maxFrames = (nowNs - advancedNs + TOLERANCE_NS) * sampleRate / 1_000_000_000L
        if (step <= 0 || step > maxFrames) return false
        position = candidate
        advancedNs = nowNs
        return true
    }

    private companion object {
        // Allow batched hardware updates, but never extrapolate through a stall.
        const val TOLERANCE_NS = 250_000_000L
    }
}
