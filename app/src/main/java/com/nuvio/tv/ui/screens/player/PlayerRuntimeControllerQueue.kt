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
    queueTicket = null
    queueSelection = actual
    queueInstance = token
    queueBoundaryHandled = false
    val mix = mixSession?.playing?.value
    val match = mixSession?.matches(profileId, contentId, currentVideoId) == true
    repo.submit(owner) { queue ->
        val after = if (ticket != null) queue.started(ticket, actual)
        else {
            val launch = QueueAction(actual, if (match) QueueMode.MIX else QueueMode.ITEM)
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
    return (!q.parked && q.entries.isNotEmpty()) || q.current.explicitId != null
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
    repo.submit(owner) { q -> q.checkpoint(token, next).advance(token, allowGenerator) }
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
