package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.playbackqueue.*
import com.nuvio.tv.domain.model.tvdbPlaybackContext
import kotlinx.coroutines.flow.update

internal fun PlayerRuntimeController.acknowledgeQueuePlayback() {
    val repo = playbackQueue ?: return
    val owner = queueOwner ?: return
    if (_uiState.value.isLive || isPartyControlLocked) return
    val actual = catalogQueueMedia(contentType, contentId, currentVideoId ?: contentId, contentName ?: title,
        currentSeason, currentEpisode, currentEpisodeTitle, currentTvdbContext()?.encode() ?: "provider") ?: return
    if (queueSelection?.sameSelection(actual) == true) return
    val ticket = queueTicket
    val token = ticket ?: PlaybackQueue.uuid()
    queueManagedGenerator = ticket != null && (repo.state.value?.queue?.pending?.action?.mode != QueueMode.ITEM)
    queueTicket = null
    queueSelection = actual
    queueInstance = token
    queueBoundaryHandled = false
    val mix = mixSession?.playing?.value
    val match = mixSession?.matches(profileId, contentId, currentVideoId) == true
    repo.submit(owner) { queue ->
        val after = if (ticket != null) queue.started(ticket, actual)
        else {
            val launch = when {
                match && mix != null -> QueueAction(actual.copy(contentId = "tvmix:" + mix.mixId), QueueMode.MIX)
                actual.episode != null && playbackShuffleState?.settings?.enabled == true ->
                    QueueAction(actual, QueueMode.SHUFFLE, includeWatched = playbackShuffleState?.settings?.includeWatched == true)
                else -> QueueAction(actual)
            }
            queue.playNow(launch, token).started(token, actual)
        }
        if (ticket == null && !match && mix != null && after.current?.instance == token) {
            mixSession?.playing?.compareAndSet(mix, null)
        }
        after
    }
}

internal fun PlayerRuntimeController.queueOwnsBoundary(): Boolean {
    val scoped = playbackQueue?.state?.value ?: return false
    val q = scoped.queue
    if (scoped.owner != queueOwner || q.current?.instance != queueInstance || q.current == null ||
        isPartyControlLocked || _uiState.value.isLive) return false
    return (!q.parked && q.entries.isNotEmpty()) || q.current.explicitId != null || queueManagedGenerator
}

internal fun PlayerRuntimeController.handleQueueBoundary(confirmed: Boolean = false): Boolean {
    if (!queueOwnsBoundary()) return false
    val state = _uiState.value
    val repo = playbackQueue ?: return false
    val owner = queueOwner ?: return false
    val token = queueInstance ?: return false
    nextEpisodeAutoPlayJob?.cancel()
    nextEpisodeAutoPlayJob = null
    queueBoundaryHandled = true
    if (!confirmed && (state.postPlayDismissedForCurrentEpisode || state.pendingExitReason != null)) {
        repo.submit(owner) { q -> if (q.current?.instance == token) q.stop() else q }
        return true
    }
    _uiState.update { it.copy(playbackEnded = false) }
    if (!confirmed && stillWatchingEnabledSetting && consecutiveAutoPlayCount >= stillWatchingEpisodeThresholdSetting) {
        if (state.nextEpisode != null) {
            queueAwaitingConfirmation = true
            enterStillWatchingPromptMode()
        } else {
            repo.submit(owner) { q -> if (q.current?.instance == token) q.stop() else q }
            _uiState.update { it.copy(pendingExitReason = PlayerExitReason.StillWatchingPrompt) }
        }
        return true
    }
    val next = nextEpisodeVideo?.takeIf { state.nextEpisode?.hasAired == true }?.let {
        catalogQueueMedia(contentType, contentId, it.id, contentName ?: title, it.season, it.episode, it.title,
            it.tvdbPlaybackContext()?.encode() ?: "provider")
    }
    val allowGenerator = streamAutoPlayNextEpisodeEnabledSetting
    val before = repo.state.value?.queue ?: return false
    val ctx = before.continuation
    val generatorReady = allowGenerator && ctx != null &&
        (ctx.next != null || ctx.action.mode in setOf(QueueMode.SHUFFLE, QueueMode.MIX) ||
            (ctx.anchor.sameSelection(before.current?.media ?: return false) && next != null))
    if ((before.parked || before.entries.isEmpty()) && !generatorReady) {
        _uiState.update { it.copy(postPlayMode = null, nextEpisode = null, playbackEnded = true) }
        return true
    }
    repo.submit(owner) { q ->
        val capture = if (q.continuation?.action?.mode == QueueMode.SEQUENCE) q.checkpoint(token, next) else q
        capture.advance(token, allowGenerator)
    }
    return true
}

internal fun PlayerRuntimeController.leavePlaybackQueue() {
    val repo = playbackQueue ?: return
    val owner = queueOwner ?: return
    val instance = queueInstance
    val ticket = queueTicket
    repo.submit(owner) { q ->
        when {
            ticket != null && q.pending?.token == ticket -> q.failed(ticket)
            instance != null && q.current?.instance == instance && q.pending == null -> q.stop()
            else -> q
        }
    }
}
