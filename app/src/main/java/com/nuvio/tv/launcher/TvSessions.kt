package com.nuvio.tv.launcher

import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.session.*
import android.os.*
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.core.playbackqueue.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import java.util.UUID

private fun MediaDescription?.sameItem(other: MediaDescription?): Boolean =
    this?.mediaId == other?.mediaId && this?.title?.toString() == other?.title?.toString() &&
        this?.subtitle?.toString() == other?.subtitle?.toString()

@dagger.hilt.android.AndroidEntryPoint
class TvSessions : NotificationListenerService() {
    @javax.inject.Inject lateinit var tracking: dagger.Lazy<ExternalTracking>
    companion object {
        internal fun refresh() { active?.select() }
        internal val now = MutableStateFlow<OtherMedia?>(null)
        internal val playing = now.map { it?.playback?.playing == true }
        internal val connected = MutableStateFlow(false)
        // Only a revision crosses the service boundary. The launcher reads the current
        // snapshot on demand, independently of media access and ReSeq Connect.
        internal val notificationRevision = MutableStateFlow(0L)
        internal fun currentNotifications(): Array<StatusBarNotification>? {
            val service = active ?: return null
            return runCatching { service.activeNotifications }.getOrNull()?.takeIf { active === service }
        }
        internal fun openNotification(item: TvNotice): Boolean = active?.openNotice(item) == true
        internal fun clearNotifications(items: List<TvNotice>): Boolean = active?.clearNotices(items) == true
        @Volatile private var active: TvSessions? = null
        internal fun perform(token: String?, action: String, position: Long? = null): Boolean {
            val service = active ?: return false
            val shown = now.value?.takeIf { it.token == token } ?: return false
            val controller = service.controller ?: return false
            val current = controller.metadata?.description
            val last = service.metadata?.description
            if (service.token != token || !current.sameItem(last)) return false
            val controls = controller.transportControls
            return runCatching {
                when (action) {
                    "open" -> controller.sessionActivity?.send() ?: service.packageManager
                        .getLeanbackLaunchIntentForPackage(controller.packageName)?.let { check(service.openTv(it)) } ?: return false
                    "play" -> if (shown.playback.canPause && !shown.playback.playing) controls.play() else return false
                    "pause" -> if (shown.playback.canPause && shown.playback.playing) controls.pause() else return false
                    "next" -> if (shown.next) controls.skipToNext() else return false
                    "previous" -> if (shown.previous) controls.skipToPrevious() else return false
                    "seek" -> if (shown.playback.canSeek && position != null) controls.seekTo(position.coerceIn(0,shown.playback.duration)) else return false
                    else -> return false
                }
            }.isSuccess
        }
    }
    private val handler = Handler(Looper.getMainLooper())
    private val manager by lazy { getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager }
    private val component by lazy { android.content.ComponentName(this, TvSessions::class.java) }
    @Volatile private var controller: MediaController? = null
    @Volatile private var token = ""
    @Volatile private var metadata: MediaMetadata? = null
    private val listener = MediaSessionManager.OnActiveSessionsChangedListener { select() }
    // Android can publish a session before its first playable state. State changes alone
    // do not necessarily trigger OnActiveSessionsChangedListener.
    private val observed = mutableMapOf<MediaSession.Token, MediaController>()
    private val callback = object : MediaController.Callback() {
        override fun onSessionDestroyed() = select()
        override fun onPlaybackStateChanged(state: PlaybackState?) = select()
        override fun onMetadataChanged(metadata: MediaMetadata?) = select()
    }
    private fun observe(sessions: List<MediaController>) {
        val tokens = sessions.mapTo(mutableSetOf()) { it.sessionToken }
        for (key in observed.keys - tokens) {
            observed.remove(key)?.unregisterCallback(callback)
        }
        for (session in sessions) {
            if (session.sessionToken in observed) continue
            runCatching { session.registerCallback(callback, handler) }
                .onSuccess { observed[session.sessionToken] = session }
        }
    }
    override fun onListenerConnected() {
        val alreadyObserving = active === this && connected.value
        active = this
        notificationRevision.value++
        if (alreadyObserving) return select()
        runCatching { manager.addOnActiveSessionsChangedListener(listener, component, handler) }
            .onSuccess { connected.value = true; select() }
    }
    override fun onNotificationPosted(sbn: StatusBarNotification) = notificationsChanged()
    override fun onNotificationRemoved(sbn: StatusBarNotification) = notificationsChanged()
    private fun notificationsChanged() {
        if (active === this && flag("home")) notificationRevision.value++
    }
    override fun onListenerDisconnected() = release()
    override fun onDestroy() { release(); super.onDestroy() }
    private fun release() {
        runCatching { manager.removeOnActiveSessionsChangedListener(listener) }
        observe(emptyList())
        if (active === this) {
            active = null
            notificationRevision.value++
            connected.value = false
            clear()
        }
    }
    private fun clear() {
        handler.removeCallbacks(tick)
        if (controller != null) tracking.get().reset()
        controller = null
        now.value = null
        metadata = null
    }
    private fun select() {
        if (active !== this || !connected.value) return
        val sessions = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
        observe(sessions)
        // A paused ReSeq player must not hide an external session after the user presses Pause.
        val playing = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val selected = if (playing != null) playing.takeUnless { it.packageName == packageName }
        else sessions.firstOrNull { it.packageName != packageName && it.playbackState?.state == PlaybackState.STATE_PAUSED }
        if (selected?.sessionToken != controller?.sessionToken) {
            clear()
            controller = selected?.let { observed[it.sessionToken] ?: it }
            token = UUID.randomUUID().toString()
        }
        update()
    }
    private val tick = Runnable { update() }
    private fun update() {
        handler.removeCallbacks(tick)
        val session = controller ?: return
        val state = session.playbackState ?: return clear()
        val next = session.metadata
        val desc = next?.description
        val previous = metadata?.description
        if (!desc.sameItem(previous)) {
            token = UUID.randomUUID().toString()
        }
        metadata = next
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
        val playing = state.state == PlaybackState.STATE_PLAYING
        val advance = if (playing && state.lastPositionUpdateTime > 0 && state.position >= 0)
            ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong() else 0L
        val pos = (state.position + advance).coerceIn(0L, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        fun has(mask: Long) = state.actions and mask != 0L
        val name = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(session.packageName,0)).toString() }.getOrDefault(session.packageName)
        now.value = OtherMedia(token, name.take(64), desc?.title?.toString().orEmpty().take(160),
            RemotePlayback(playing, pos, duration, has(PlaybackState.ACTION_PLAY_PAUSE) ||
                has(if (playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY),
                duration > 0 && has(PlaybackState.ACTION_SEEK_TO)), has(PlaybackState.ACTION_SKIP_TO_NEXT),
            has(PlaybackState.ACTION_SKIP_TO_PREVIOUS), desc?.iconUri?.takeIf { it.scheme == "https" && it.query == null }?.toString()?.takeIf { it.length < 512 })
        if (sourceApp(session.packageName) != null) {
            tracking.get().sample(Sample(session.packageName,desc?.mediaId,
                listOfNotNull(desc?.title,desc?.subtitle).joinToString(" · "),
                metadata?.getLong("android.media.metadata.ADVERTISEMENT") == 1L,
                if (state.position < 0 || (playing && state.playbackSpeed <= 0)) -1L else pos,duration,playing,
                fresh = state.lastPositionUpdateTime > 0 && SystemClock.elapsedRealtime() - state.lastPositionUpdateTime in 0..4000L))
        }
        if (playing) handler.postDelayed(tick, 2000L)
    }
}

@Composable internal fun NowPlayingStrip() {
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        TvSessions.refresh()
        onPauseOrDispose { }
    }
    val item by TvSessions.now.collectAsStateWithLifecycle()
    val media = item ?: return
    val state = media.playback
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 30.dp)) {
        media.art?.let { coil3.compose.AsyncImage(it, null, Modifier.size(42.dp)) }
        TextButton({ TvSessions.perform(media.token,"open") }) {
            Text("${media.app} · ${media.title}  ${state.position/1000} / ${state.duration/1000} s")
        }
        if (media.previous) TextButton({ TvSessions.perform(media.token,"previous") }) { Text("Previous") }
        if (state.canPause) TextButton({ TvSessions.perform(media.token, if (state.playing) "pause" else "play") }) { Text(if (state.playing) "Pause" else "Play") }
        if (state.canSeek) listOf(-30,30).forEach { seconds ->
            TextButton({ TvSessions.perform(media.token,"seek",state.position + seconds * 1000) }) { Text("$seconds s") }
        }
        if (media.next) TextButton({ TvSessions.perform(media.token,"next") }) { Text("Next") }
    }
}
