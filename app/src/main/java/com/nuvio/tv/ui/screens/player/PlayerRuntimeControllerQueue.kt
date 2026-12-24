package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.playbackqueue.*
import com.nuvio.tv.domain.model.tvdbPlaybackContext
import kotlinx.coroutines.flow.update

internal fun PlayerRuntimeController.setQueueDialogVisible(visible: Boolean) {
    _uiState.update { it.copy(showQueueDialog = visible) }
    if (visible) {
        hideControlsJob?.cancel()
        cancelPauseOverlay()
    } else {
        scheduleHideControls()
        if (!_uiState.value.isPlaying && userPausedManually) schedulePauseOverlay()
    }
}

internal fun PlayerRuntimeController.queueNextMedia(video: com.nuvio.tv.domain.model.Video?): QueueMedia? =
    video?.let { catalogQueueMedia(contentType, contentId, it.id, contentName ?: title, it.season, it.episode,
        it.title, it.tvdbPlaybackContext()?.encode() ?: "provider") }

internal fun PlayerRuntimeController.queuePermitsInitialPlayback(): Boolean {
    val token = queueTicket ?: return true
    val repo = playbackQueue ?: return false
    val owner = queueOwner ?: return false
    val q = repo.state.value?.takeIf { it.owner == owner }?.queue ?: return false
    val pending = q.pending?.takeIf { it.token == token && !it.failed }
    val expected = pending?.selection ?: pending?.action?.media ?: q.current?.takeIf { it.instance == token }?.media ?: return false
    val actual = catalogQueueMedia(contentType, contentId, videoId ?: contentId, contentName ?: title, initialSeason,
        initialEpisode, initialEpisodeTitle, navigationArgs.tvdbContextJson)
    if (actual != null && actual.sameSelection(expected)) return true
    repo.submit(owner) { it.failed(token) }
    return false
}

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
    remoteTransport?.bind(this)
    queueBoundaryHandled = false
    val group = queueGroupFingerprint(currentStreamBingeGroup)
    val mix = mixSession?.playing?.value
    val match = mixSession?.matches(profileId, contentId, currentVideoId) == true
    repo.submit(owner) { queue ->
        if (!repo.acceptsPlayer(queueAdmission)) return@submit queue
        val after = if (ticket != null) queue.started(ticket, actual, group = group)
        else {
            val launch = when {
                match && mix != null -> QueueAction(actual.copy(contentId = "tvmix:" + mix.mixId), QueueMode.MIX, mixDefinition = mix.mixDefinition)
                actual.episode != null && playbackShuffleState?.settings?.enabled == true ->
                    QueueAction(actual, QueueMode.SHUFFLE, includeWatched = playbackShuffleState?.settings?.includeWatched == true)
                else -> QueueAction(actual)
            }
            val staged = queue.playNow(launch, token)
            val ordered = mix?.takeIf { match }?.selection?.orderedShowId?.let {
                OrderedMixPoint(it, actual, mix.selection.finalEpisode, mix.orderedRestartAt)
            }
            staged.selected(token, actual, ordered).started(token, actual, group = group)
        }
        if (ticket == null && !match && mix != null && after.current?.instance == token) {
            mixSession?.playing?.compareAndSet(mix, null)
        }
        after
    }
}

internal fun PlayerRuntimeController.suppressQueueItemAutoplay(): Boolean {
    val scoped = playbackQueue?.state?.value ?: return false
    if (scoped.owner != queueOwner) return false
    val q = scoped.queue
    val ticket = savedStateHandle.get<String>("queueTicket") ?: return false
    return q.pending?.let { it.token == ticket && it.origin == LaunchOrigin.EXPLICIT && it.action.mode == QueueMode.ITEM } == true ||
        (q.current?.instance == ticket && q.current.explicitId != null && q.continuation?.generation != ticket)
}

internal fun PlaybackQueue.ownsBoundary(instance: String?, managedGenerator: Boolean): Boolean {
    // Some VOD sources have no portable catalogue ID for the first-frame callback.
    // Only an otherwise idle queue can follow such a player.
    val playing = current ?: return instance == null && pending == null && suspended == null && hasActiveEntries
    return playing.instance == instance && (hasActiveEntries || playing.explicitId != null || managedGenerator)
}

private fun PlayerRuntimeController.boundaryQueue(): PlaybackQueue? {
    val repo = playbackQueue ?: return null
    val scoped = repo.state.value ?: return null
    if (scoped.owner != queueOwner || isPartyControlLocked || _uiState.value.isLive) return null
    if (queueInstance == null && (queueTicket != null || !repo.acceptsPlayer(queueAdmission))) return null
    return scoped.queue.takeIf { it.ownsBoundary(queueInstance, queueManagedGenerator) }
}

internal fun PlayerRuntimeController.queueOwnsBoundary(): Boolean = boundaryQueue() != null

internal fun PlaybackQueue.stopAtBoundary(dismissedSuggestion: Boolean, exiting: Boolean): Boolean =
    exiting || (dismissedSuggestion && !hasActiveEntries)

internal fun PlaybackQueue.queuedEpisodePrompt(): NextEpisodeInfo? {
    if (!hasActiveEntries) return null
    val media = entries.first().action.media
    return NextEpisodeInfo(
        videoId = media.videoId, season = media.season ?: return null, episode = media.episode ?: return null,
        title = media.title, thumbnail = null, overview = null, released = null, hasAired = true, unairedMessage = null
    )
}

internal fun PlayerRuntimeController.handleQueueBoundary(confirmed: Boolean = false): Boolean {
    val before = boundaryQueue() ?: return false
    val state = _uiState.value
    val repo = playbackQueue ?: return false
    val owner = queueOwner ?: return false
    val token = queueInstance
    nextEpisodeAutoPlayJob?.cancel()
    nextEpisodeAutoPlayJob = null
    queueBoundaryHandled = true
    // Back on the suggested episode should leave explicit queue requests intact.
    if (before.stopAtBoundary(!confirmed && state.postPlayDismissedForCurrentEpisode, state.pendingExitReason != null)) {
        repo.submit(owner) { q -> if (q.current?.instance == token && q.pending == null) q.stop() else q }
        _uiState.update { it.copy(postPlayMode = null, playbackEnded = true) }
        return true
    }
    _uiState.update { it.copy(postPlayMode = null, playbackEnded = false) }
    if (!confirmed && stillWatchingEnabledSetting && consecutiveAutoPlayCount >= stillWatchingEpisodeThresholdSetting) {
        val prompt = before.queuedEpisodePrompt() ?: state.nextEpisode
        if (prompt != null) {
            queueAwaitingConfirmation = true
            enterStillWatchingPromptMode(prompt)
        } else {
            repo.submit(owner) { q -> if (q.current?.instance == token && q.pending == null) q.stop() else q }
            _uiState.update { it.copy(pendingExitReason = PlayerExitReason.StillWatchingPrompt) }
        }
        return true
    }
    if (token == null) {
        repo.submit(owner) { q ->
            if (repo.acceptsPlayer(queueAdmission) && q.ownsBoundary(null, false)) q.startQueue() else q
        }
        return true
    }
    val next = queueNextMedia(nextEpisodeVideo?.takeIf {
        !state.postPlayDismissedForCurrentEpisode && state.nextEpisode?.hasAired == true
    })
    val allowGenerator = streamAutoPlayNextEpisodeEnabledSetting
    val ctx = before.continuation
    val generatorReady = allowGenerator && ctx != null &&
        (ctx.next != null || ctx.action.mode in setOf(QueueMode.SHUFFLE, QueueMode.MIX) ||
            (ctx.anchor.sameSelection(before.current?.media ?: return false) && next != null))
    if (!before.hasActiveEntries && !generatorReady) {
        repo.submit(owner) { q -> q.advance(token, false) }
        _uiState.update { it.copy(postPlayMode = null, nextEpisode = null, playbackEnded = true) }
        return true
    }
    repo.submit(owner) { q ->
        val capture = if (q.continuation?.action?.mode == QueueMode.SEQUENCE) q.checkpoint(token, next) else q
        capture.advance(token, allowGenerator)
    }
    return true
}

internal fun PlayerRuntimeController.stopPlaybackQueue() {
    val owner = queueOwner ?: return
    val instance = queueInstance ?: return
    queueBoundaryHandled = true
    playbackQueue?.submit(owner) { q -> if (q.current?.instance == instance) q.stop() else q }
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
