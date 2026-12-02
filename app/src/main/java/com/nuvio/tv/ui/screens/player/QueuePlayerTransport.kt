package com.nuvio.tv.ui.screens.player

import android.os.Handler
import android.os.Looper
import com.nuvio.tv.core.playbackqueue.RemotePlayback
import com.nuvio.tv.core.playbackqueue.RemotePlayer
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class QueuePlayerTransport @Inject constructor() {
    @Volatile private var active: WeakReference<PlayerRuntimeController>? = null
    @Volatile private var next: Pair<String, com.nuvio.tv.core.playbackqueue.QueueMedia>? = null
    internal val changes = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    private data class Live(val id: String, val name: String, val row: com.nuvio.tv.core.playbackqueue.RemoteRow, val playing: Boolean, val stop: () -> Unit, val toggle: () -> Unit)
    @Volatile private var live: Live? = null
    private var playbackChanges: kotlinx.coroutines.Job? = null
    internal fun bind(controller: PlayerRuntimeController) {
        playbackChanges?.cancel()
        live = null
        active = WeakReference(controller)
        next = null
        playbackChanges = controller.scope.launch {
            controller.uiState.map { it.isPlaying to it.nextEpisode }.distinctUntilChanged().collect { (_, episode) ->
                val instance = controller.queueInstance
                val video = controller.nextEpisodeVideo?.takeIf { episode?.hasAired == true && episode.videoId == it.id }
                next = instance?.let { id -> controller.queueNextMedia(video)?.let { id to it } }
                changes.tryEmit(Unit)
            }
        }
        changes.tryEmit(Unit)
    }
    internal fun live(id: String, name: String, row: com.nuvio.tv.core.playbackqueue.RemoteRow, playing: Boolean, stop: () -> Unit, toggle: () -> Unit) {
        live = Live(id, name, row, playing, stop, toggle)
        changes.tryEmit(Unit)
    }
    internal fun leaveLive(id: String) { if (live?.id == id) { live = null; changes.tryEmit(Unit) } }

    private data class Offers(val ticket: String, val rows: List<com.nuvio.tv.core.playbackqueue.RemoteSource>, val choose: (String) -> Unit)
    private val offers = java.util.concurrent.atomic.AtomicReference<Offers?>()

    internal fun offerSources(ticket: String, rows: List<com.nuvio.tv.core.playbackqueue.RemoteSource>, choose: (String) -> Unit): () -> Unit {
        val offer = Offers(ticket, rows, choose)
        offers.set(offer)
        changes.tryEmit(Unit)
        return { if (offers.compareAndSet(offer, null)) changes.tryEmit(Unit) }
    }

    internal val controls = object : RemotePlayer {
        override fun nextEpisode(instance: String): com.nuvio.tv.core.playbackqueue.QueueMedia? {
            val controller = active?.get()?.takeIf { it.queueInstance == instance && !it.isPartyControlLocked } ?: return null
            return next?.takeIf { it.first == instance }?.second ?: controller.manualQueueNext
                ?.takeIf { it.first != null && it.first == controller.queueSelection?.videoId }?.second
        }
        override fun sources(ticket: String) = offers.get()?.takeIf { it.ticket == ticket }?.rows.orEmpty()
        override fun selectSource(ticket: String, id: String): Boolean {
            val offer = offers.get() ?: return false
            if (offer.ticket != ticket || offer.rows.none { it.id == id } || !offers.compareAndSet(offer, null)) return false
            changes.tryEmit(Unit)
            Handler(Looper.getMainLooper()).post { offer.choose(id) }
            return true
        }
        override fun liveInstance() = live?.id
        override fun liveRow() = live?.row
        override fun liveTitle() = live?.name
        override fun sample(instance: String?): RemotePlayback {
            live?.takeIf { it.id == instance }?.let { return RemotePlayback(playing = it.playing, live = true, canPause = true) }
            val p = active?.get()?.takeIf { instance != null && it.queueInstance == instance } ?: return RemotePlayback()
            val t = p.playbackTimeline.value
            val state = p.uiState.value
            return RemotePlayback(state.isPlaying, t.currentPosition, t.duration, !p.isPartyControlLocked,
                !t.isLive && t.duration > 0 && !p.isPartyControlLocked, t.isLive)
        }
        override fun stop(instance: String) = onLive(instance) { it.stop() } || onPlayer(instance) {
            it.stopAndRelease()
            it._uiState.update { state -> state.copy(pendingExitReason = PlayerExitReason.RemoteStop) }
        }
        override fun setPaused(instance: String, paused: Boolean) = onLive(instance) { if (it.playing == paused) it.toggle() } || onPlayer(instance) {
            if (it.isPlaybackCurrentlyPlaying() == paused) it.onEvent(PlayerEvent.OnPlayPause, showPlaybackControls = false)
        }
        override fun seek(instance: String, positionMs: Long) = onPlayer(instance) {
            val timeline = it.playbackTimeline.value
            require(!timeline.isLive && timeline.duration > 0)
            it.onEvent(PlayerEvent.OnSeekTo(positionMs.coerceIn(0L, timeline.duration)), showPlaybackControls = false)
            changes.tryEmit(Unit)
        }
    }

    private fun onLive(instance: String, action: (Live) -> Unit): Boolean {
        if (live?.id != instance) return false
        val task = FutureTask { live?.takeIf { it.id == instance }?.let { action(it); true } == true }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run() else Handler(Looper.getMainLooper()).post(task)
        return runCatching { task.get(2, TimeUnit.SECONDS) }.getOrElse { task.cancel(false); false }
    }
    private fun onPlayer(instance: String, action: (PlayerRuntimeController) -> Unit): Boolean {
        val task = FutureTask {
            val p = active?.get()?.takeIf { it.queueInstance == instance && !it.isPartyControlLocked &&
                it.queueOwner != null && it.playbackQueue?.owner() == it.queueOwner } ?: return@FutureTask false
            action(p)
            true
        }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run() else Handler(Looper.getMainLooper()).post(task)
        return runCatching { task.get(2, TimeUnit.SECONDS) }.getOrElse { task.cancel(false); false }
    }
}
