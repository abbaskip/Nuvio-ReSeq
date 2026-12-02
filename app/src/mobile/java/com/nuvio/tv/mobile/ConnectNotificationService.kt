package com.nuvio.tv.mobile

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.nuvio.tv.R
import com.nuvio.tv.core.playbackqueue.*
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

@AndroidEntryPoint
internal class ConnectNotificationService : Service() {
    @Inject lateinit var controller: ConnectController
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private lateinit var media: MediaSession
    private var collecting = false
    private data class Card(val session: String?, val instance: String?, val name: String, val title: String?,
        val duration: Long, val playing: Boolean, val pause: Boolean, val next: Boolean, val seek: Boolean)
    private var displayed: Card? = null
    private lateinit var open: PendingIntent
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "ReSeq Connect", NotificationManager.IMPORTANCE_LOW))
        open = PendingIntent.getActivity(this, 0, Intent(this, MobileActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
        media = connectMediaSession(this, open, ::control) { position ->
            if (current()?.state?.playback?.canSeek == true) controller.seekFromPhone(position)
        }
    }

    private fun current() = controller.attached.value?.takeIf { it.session == displayed?.session && it.state.instance == displayed?.instance }
    private fun control(action: String) {
        val state = current()?.state ?: return
        when (action) {
            "play", "pause" -> if (state.playback.canPause) controller.send(controller.command(RemoteOperation.SET_PAUSED, paused = action == "pause"))
            "next" -> if (state.showNext) controller.send(controller.command(RemoteOperation.NEXT))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!collecting) {
            collecting = true
            render(controller.target.value.orEmpty(), controller.attached.value)
            scope.launch {
                combine(controller.target, controller.attached) { name, tv -> name to tv }.collect { (name, tv) ->
                    if (name == null && tv == null) stopSelf() else render(tv?.name ?: name.orEmpty(), tv)
                }
            }
        }
        intent?.action?.let { action ->
            if (intent.getStringExtra("session") == displayed?.session && intent.getStringExtra("instance") == displayed?.instance) control(action)
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun render(name: String, tv: AttachedTv?) {
        val s = tv?.state
        val p = s?.playback ?: RemotePlayback()
        val card = Card(tv?.session, s?.instance, name, s?.current?.title, p.duration, p.playing, p.canPause,
            s?.showNext == true, p.canSeek)
        val hasMedia = card.instance != null && (p.canPause || p.playing || p.canSeek)
        media.updateConnectPlayback(p, hasMedia, card.next)
        if (displayed == card) return
        displayed = card
        media.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, card.title ?: name)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, name).putLong(MediaMetadata.METADATA_KEY_DURATION, p.duration).build())
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        builder.setSmallIcon(R.drawable.ic_launcher).setContentTitle(card.title ?: name.ifBlank { "ReSeq Connect" })
            .setContentText(if (hasMedia) name else if (tv == null) "Reconnecting to TV" else "Connected to TV")
            .setContentIntent(open).setOnlyAlertOnce(true).setShowWhen(false).setOngoing(true)
        if (hasMedia) {
            var count = 0
            fun button(action: String, label: String, icon: Int) {
                val command = Intent(this, ConnectNotificationService::class.java).setAction(action)
                    .setData(android.net.Uri.Builder().scheme("reseq-connect").authority("control")
                        .appendPath(tv?.session).appendPath(s?.instance).appendPath(action).build())
                    .putExtra("session", tv?.session).putExtra("instance", s?.instance)
                builder.addAction(icon, label, PendingIntent.getService(this, 0, command, PendingIntent.FLAG_IMMUTABLE))
                count++
            }
            if (p.canPause) {
                if (p.playing) button("pause", "Pause", android.R.drawable.ic_media_pause)
                else button("play", "Play", android.R.drawable.ic_media_play)
            }
            if (card.next) button("next", "Next", android.R.drawable.ic_media_next)
            builder.setStyle(Notification.MediaStyle().setMediaSession(media.sessionToken)
                .setShowActionsInCompactView(*IntArray(count) { it }))
        }
        startForeground(ID, builder.build())
    }

    override fun onDestroy() {
        scope.cancel()
        media.release()
        controller.notificationStopped()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "reseq_connect"
        private const val ID = 9542
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, ConnectNotificationService::class.java))
            } catch (e: IllegalStateException) {
                // Android can background the activity between its resume callback and this request.
                android.util.Log.i("ReSeqConnect", "Media controls will retry when the phone app resumes", e)
            }
        }
    }
}

internal fun connectMediaSession(context: Context, open: PendingIntent, control: (String) -> Unit, seek: (Long) -> Unit) =
    MediaSession(context, "ReSeq Connect").apply {
        setSessionActivity(open)
        setPlaybackToRemote(object : VolumeProvider(VolumeProvider.VOLUME_CONTROL_FIXED, 1, 1) {})
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() = control("play")
            override fun onPause() = control("pause")
            override fun onSkipToNext() = control("next")
            override fun onSeekTo(pos: Long) = seek(pos)
        })
    }

internal fun MediaSession.updateConnectPlayback(playback: RemotePlayback, active: Boolean, next: Boolean) {
    isActive = active
    val actions = (if (playback.canPause) PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE else 0L) or
        (if (next) PlaybackState.ACTION_SKIP_TO_NEXT else 0L) or (if (playback.canSeek) PlaybackState.ACTION_SEEK_TO else 0L)
    setPlaybackState(PlaybackState.Builder().setActions(actions).setState(
        if (!active) PlaybackState.STATE_NONE else if (playback.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
        playback.position, if (playback.playing) 1f else 0f, SystemClock.elapsedRealtime()).build())
}
