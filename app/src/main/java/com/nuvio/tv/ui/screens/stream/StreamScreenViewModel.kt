package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.core.playbackqueue.matchesCandidate

import android.content.Context
import com.nuvio.tv.launcher.offerAllowed
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.core.debrid.DebridStreamPresentation
import com.nuvio.tv.core.debrid.DirectDebridResolveResult
import com.nuvio.tv.core.debrid.DirectDebridResolver
import com.nuvio.tv.core.debrid.DirectDebridStreamPreparer
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.torrent.TorrentSettings
import com.nuvio.tv.core.torrent.TorrentService
import com.nuvio.tv.core.torrent.TorrentState
import com.nuvio.tv.core.player.StreamAutoPlayPolicy
import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.core.player.TieredStreamAutoPlay
import com.nuvio.tv.core.player.StreamAutoPlaySnapshot
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleCoordinator
import com.nuvio.tv.core.tracking.buildTrackingMediaReference
import com.nuvio.tv.core.util.parseRuntimeMinutes
import com.nuvio.tv.core.streams.StreamBadgePresentation
import com.nuvio.tv.core.streams.YouTubeStreamResolver
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamBadgeSettingsDataStore
import com.nuvio.tv.data.local.StreamLinkCacheDataStore
import com.nuvio.tv.data.local.BingeGroupCacheDataStore
import com.nuvio.tv.data.mediaserver.ServerPlayback
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import com.nuvio.tv.data.mediaserver.ServerStreams
import com.nuvio.tv.data.mediaserver.serverPlaybackMessageRes
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.hasResolvedSource
import com.nuvio.tv.domain.model.resolvedEpisodeForPlayback
import com.nuvio.tv.domain.model.singleEpisodeSource
import com.nuvio.tv.domain.model.tvdbPlaybackContext
import kotlinx.coroutines.flow.emitAll
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.components.orderedSourceChips
import com.nuvio.tv.ui.screens.player.AutoPlayResolveAttempt
import com.nuvio.tv.ui.screens.player.SourceFallbackHandoff
import com.nuvio.tv.ui.screens.player.StreamSidecarSubtitles
import com.nuvio.tv.ui.screens.player.nextSourceFallbackCandidate
import com.nuvio.tv.ui.screens.player.resolveWithSourceFallback
import com.nuvio.tv.ui.screens.player.sourceFallbackKey
import com.nuvio.tv.ui.util.localizedGenreLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import com.nuvio.tv.core.usenet.UsenetPlayback
import com.nuvio.tv.core.usenet.UsenetFailure
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val TAG = "StreamScreenViewModel"
private const val DIRECT_AUTOPLAY_HARD_TIMEOUT_MS = 60_000L
private const val STREAM_FILTER_PAGE_SIZE = 100

@HiltViewModel
class StreamScreenViewModel @Inject internal constructor(
    @ApplicationContext private val context: Context,
    private val streamRepository: StreamRepository,
    private val addonRepository: AddonRepository,
    private val pluginManager: PluginManager,
    private val metaRepository: MetaRepository,
    private val playerSettingsDataStore: PlayerSettingsDataStore,
    private val streamLinkCacheDataStore: StreamLinkCacheDataStore,
    private val streamBadgePresentation: StreamBadgePresentation,
    streamBadgeSettingsDataStore: StreamBadgeSettingsDataStore,
    private val bingeGroupCacheDataStore: BingeGroupCacheDataStore,
    private val torrentSettings: TorrentSettings,
    private val watchProgressRepository: WatchProgressRepository,
    private val trackingScrobbleCoordinator: TrackingScrobbleCoordinator,
    private val directDebridResolver: DirectDebridResolver,
    private val directDebridStreamPreparer: DirectDebridStreamPreparer,
    private val debridStreamPresentation: DebridStreamPresentation,
    private val youTubeStreamResolver: YouTubeStreamResolver,
    private val externalPlaybackTracker: com.nuvio.tv.core.player.ExternalPlaybackTracker,
    private val subtitleRepository: com.nuvio.tv.domain.repository.SubtitleRepository,
    private val subtitleFileCache: com.nuvio.tv.core.player.SubtitleFileCache,
    private val torrentService: TorrentService,
    private val serverStreams: ServerStreams,
    private val serverPlayback: ServerPlayback,
    party: com.nuvio.tv.core.party.PartyRepository,
    private val profileManager: com.nuvio.tv.core.profile.ProfileManager,
    private val cloudTransfer: com.nuvio.tv.core.debrid.CloudTransfer,
    private val offlineMedia: com.nuvio.tv.mobile.MobileOfflineMedia,
    savedStateHandle: SavedStateHandle,
    private val tvdbOrderStore: com.nuvio.tv.data.tvdb.TvdbOrderStore? = null,
    private val iptvSources: com.nuvio.tv.livetv.ondemand.IptvStreamSources? = null,
    private val mixSession: com.nuvio.tv.core.player.TvMixSession? = null,
    private val playbackQueue: com.nuvio.tv.core.playbackqueue.PlaybackQueueRepository? = null
) : ViewModel() {
    private var autoPlayHandledForSession = false
    private var tieredAutoPlayJob: kotlinx.coroutines.Job? = null
    private var directAutoPlayModeInitializedForSession = false
    private var directAutoPlayFlowEnabledForSession = false

    /** The add-ons the auto source selection picked from, so its fallback picks by the same rules. */
    private var autoPlayInstalledAddonNames: Set<String> = emptySet()
    private var isTorrentStreamStarted = false
    private var streamLoadJob: Job? = null
    private var streamLoadScope: kotlinx.coroutines.CoroutineScope? = null
    private var streamLoadCompleted = false
    private var sourceChipErrorDismissJob: Job? = null
    private var pendingCacheSaveJob: Job? = null
    private var usenetPrepareJob: Job? = null
    private val pendingUsenetPlayback = com.nuvio.tv.core.usenet.PendingUsenetPlayback(UsenetPlayback::release)
    private var streamBadgePresentationJob: Job? = null
    private var streamFilterExpandJob: Job? = null
    private var streamFilterFullList: List<Stream> = emptyList()
    private var streamBadgePresentationRequestId = 0L
    private var badgedAddonNames: Set<String> = emptySet()
    private var playbackMetaVideos: List<Video>? = null
    private val tvdbContextReady = kotlinx.coroutines.CompletableDeferred<com.nuvio.tv.domain.model.TvdbPlaybackContext?>()
    private var capturedTvdbContext: com.nuvio.tv.domain.model.TvdbPlaybackContext? = null

    suspend fun attachTvdbContext(info: StreamPlaybackInfo): StreamPlaybackInfo =
        info.copy(tvdbContextJson = tvdbContextReady.await()?.encode() ?: "provider")

    private val embeddedStreamGroupName: String by lazy {
        context.getString(R.string.stream_embedded_group)
    }
    private val embeddedStreamFallbackName: String by lazy {
        context.getString(R.string.stream_embedded_fallback_name)
    }

    private val videoId: String = savedStateHandle["videoId"] ?: ""
    private val contentType: String = savedStateHandle["contentType"] ?: ""
    val queueTicket: String? = savedStateHandle.getOptionalString("queueTicket")
    private val queueOwner = playbackQueue?.owner()
    private val pin = playbackQueue?.state?.value?.queue?.pending?.takeIf { it.token == queueTicket }?.action?.pin

    fun enqueueSource(stream: Stream, next: Boolean) {
        val repo = playbackQueue ?: return
        val owner = repo.owner()?.takeIf { it.profile == playbackProfileId } ?: return
        viewModelScope.launch {
            val action = pinnedAction(stream) ?: return@launch
            repo.submit(owner) { it.enqueue(action, next) }
        }
    }

    internal suspend fun pinnedAction(stream: Stream): com.nuvio.tv.core.playbackqueue.QueueAction? {
        val source = com.nuvio.tv.core.playbackqueue.verifiedSourcePin(stream) ?: run {
            updateUiStateIfChanged { it.copy(playbackErrorMessage = "This source does not identify one exact playable file.") }
            return null
        }
        val media = com.nuvio.tv.core.playbackqueue.catalogQueueMedia(contentType, contentId, videoId, contentName ?: title,
            season, episode, episodeName, tvdbContextReady.await()?.encode() ?: "provider") ?: return null
        return com.nuvio.tv.core.playbackqueue.QueueAction(media, pin = source)
    }

    internal fun canChooseQueueSource(ticket: String): Boolean {
        val repo = playbackQueue ?: return false
        val pending = repo.state.value?.takeIf { it.owner == queueOwner && repo.owner() == queueOwner }?.queue?.pending
        return pending != null && !pending.failed && pending.token == ticket && pin == null
    }

    fun failQueueLaunch() {
        val token = queueTicket ?: return
        val owner = queueOwner ?: return
        playbackQueue?.submit(owner) { it.failed(token) }
    }

    private val autoSelectStream = savedStateHandle.get<Boolean>("autoSelectStream") == true
    private val title: String = savedStateHandle["title"] ?: ""
    private val poster: String? = savedStateHandle.getOptionalString("poster")
    private val backdrop: String? = savedStateHandle.getOptionalString("backdrop")
    private val logo: String? = savedStateHandle.getOptionalString("logo")
    private val season: Int? = savedStateHandle.get<String>("season")?.toIntOrNull()
    private val episode: Int? = savedStateHandle.get<String>("episode")?.toIntOrNull()
    private val episodeName: String? = savedStateHandle.getOptionalString("episodeName")
    private val runtime: Int? = savedStateHandle.get<String>("runtime")?.toIntOrNull()
    private val genres: String? = savedStateHandle.getOptionalString("genres")
    private val year: String? = savedStateHandle.getOptionalString("year")
    private val contentId: String? = savedStateHandle.getOptionalString("contentId")
    private val contentName: String? = savedStateHandle.getOptionalString("contentName")
    private val contentLanguage: String? = savedStateHandle.getOptionalString("contentLanguage")
    private val playbackProfileId: Int = savedStateHandle.get<String>("profileId")?.toIntOrNull()
        ?: profileManager.activeProfileId.value
    internal val cloudDestinations = cloudTransfer.destinations(playbackProfileId)
    private var savingSource = false

    internal fun saveSource(stream: Stream, destination: com.nuvio.tv.core.debrid.DebridProvider?) {
        if (savingSource || profileManager.activeProfileId.value != playbackProfileId) return
        savingSource = true
        viewModelScope.launch {
            fun notify(message: String) = android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
            notify(context.getString(if (destination == null) R.string.tv_download_preparing else R.string.tv_cloud_sending))
            val failure = if (destination == null) context.getString(R.string.tv_download_failed)
                else context.getString(R.string.tv_cloud_failed, destination.displayName)
            try {
                val message = if (destination != null) {
                    if (cloudTransfer.submit(playbackProfileId, stream, destination))
                        context.getString(R.string.tv_cloud_accepted, destination.displayName) else failure
                } else context.getString(startDownload(stream))
                if (profileManager.activeProfileId.value == playbackProfileId) notify(message)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notify(failure)
            } finally {
                savingSource = false
            }
        }
    }

    // Preparing a download must not stop source discovery, save a last-played link or start P2P.
    private suspend fun startDownload(stream: Stream): Int {
        val info = attachTvdbContext(sourceInfo(stream))
        val video = com.nuvio.tv.mobile.MobileVideo(
            playbackProfileId, contentType, requireNotNull(info.contentId), videoId, contentName ?: title,
            season, episode, episodeName, info.tvdbContextJson?.takeUnless { it == "provider" }, poster
        )
        if (offlineMedia.transfers.value[video.key]?.active == true ||
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { offlineMedia.find(video) != null }
        ) return R.string.tv_download_exists
        val prepared = when {
            stream.serverTarget != null -> {
                val session = serverPlayback.prepare(stream.serverTarget)
                info.copy(url = session.url, headers = session.headers)
            }
            stream.usenet != null -> sourceInfo(UsenetPlayback.resolve(stream, videoId, season, episode, context))
            directDebridResolver.shouldResolveToPlayableStream(stream) -> {
                val resolved = directDebridResolver.resolve(stream, season, episode)
                    as? DirectDebridResolveResult.Success ?: return R.string.tv_download_failed
                info.copy(url = resolved.url, headers = null, isTorrent = false, isExternal = false)
            }
            else -> info
        }
        try {
            check(profileManager.activeProfileId.value == playbackProfileId)
            com.nuvio.tv.mobile.MobileDownloadService.enqueue(context, video, prepared, replace = false)
        } catch (error: Exception) {
            if (stream.usenet != null) prepared.url?.let(UsenetPlayback::release)
            throw error
        }
        return R.string.tv_download_started
    }

    private val manualSelection: Boolean = savedStateHandle.get<String>("manualSelection")
        ?.toBooleanStrictOrNull()
        ?: false
    private val streamCacheKeys: List<String> get() = com.nuvio.tv.domain.model.streamLinkCacheKeys(
        contentType, videoId, capturedTvdbContext, _uiState.value.tvdbEpisodeIdentity)

    private suspend fun saveLastLink(save: suspend (String) -> Unit) {
        tvdbContextReady.await()
        streamCacheKeys.forEach { save(it) }
    }
    private val partyKey: String = com.nuvio.tv.core.party.partyMediaKey(
        metaType = contentType,
        metaId = contentId ?: videoId.substringBefore(":"),
        season = season,
        episode = episode
    )

    val partySource: StateFlow<com.nuvio.tv.core.party.PartySource?> = party.state
        .map { state -> state.party?.media?.takeIf { it.key == partyKey }?.source }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val sharedStream: StateFlow<SharedStream?> = combine(party.state, party.sharedStream) { state, stream ->
        val current = state.party
        if (current == null || current.isHost || stream == null || stream.mediaKey != partyKey) {
            null
        } else {
            SharedStream(
                hostName = current.member(current.hostMemberId)?.displayName.orEmpty(),
                stream = stream.toStream()
            )
        }
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _uiState = MutableStateFlow(
        StreamScreenUiState(
            videoId = videoId,
            contentType = contentType,
            title = title,
            poster = poster,
            backdrop = backdrop,
            logo = logo,
            season = season,
            episode = episode,
            episodeName = episodeName,
            runtime = runtime,
            genres = genres,
            year = year
        )
    )
    val uiState: StateFlow<StreamScreenUiState> = _uiState.asStateFlow()
    val watchProgress = kotlinx.coroutines.flow.flow {
        val id = contentId ?: videoId.substringBefore(":")
        val context = tvdbContextReady.await()
        emitAll(if (context != null) watchProgressRepository.getEpisodeProgress(id, context, playbackProfileId)
        else if (season != null && episode != null) {
            watchProgressRepository.getProviderEpisodeProgress(id, season, episode, playbackProfileId)
        } else {
            watchProgressRepository.getProgress(id, playbackProfileId)
        })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val streamBadgeSettings = streamBadgeSettingsDataStore.settings

    val playerPreference = playerSettingsDataStore.playerSettings
        .map { it.playerPreference }
        .distinctUntilChanged()

    val p2pEnabled = torrentSettings.settings
        .map { it.p2pEnabled }
        .distinctUntilChanged()

    fun enableP2p() = torrentSettings.setP2pEnabled(true)

    private inline fun updateUiStateIfChanged(
        transform: (StreamScreenUiState) -> StreamScreenUiState
    ) {
        _uiState.update { state ->
            val next = transform(state)
            if (next == state) state else next
        }
    }

    private fun scheduleStreamBadgePresentation(groups: List<AddonStreams>) {
        // Only process addon groups that haven't been badged yet
        val newGroups = groups.filter { it.addonName !in badgedAddonNames }
        if (newGroups.isEmpty()) return

        // Don't cancel a running job — let it finish its current addons.
        // After it completes, it will check for any new addons that arrived.
        if (streamBadgePresentationJob?.isActive == true) return

        streamBadgePresentationJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            // Nothing can match without active filters, so skip rebuilding the
            // stream lists for every chunk.
            if (!streamBadgePresentation.hasActiveFilters()) {
                badgedAddonNames = badgedAddonNames + newGroups.map { it.addonName }.toSet()
                return@launch
            }
            var pending = newGroups
            while (pending.isNotEmpty()) {
                val allNewStreams = pending.flatMap { it.streams }
                val chunks = allNewStreams.chunked(5)
                for (chunk in chunks) {
                    ensureActive()
                    val chunkGroup = AddonStreams(addonName = "", addonLogo = null, streams = chunk)
                    val badgedChunk = streamBadgePresentation.apply(listOf(chunkGroup))
                        .firstOrNull()?.streams ?: chunk
                    ensureActive()
                    val badgedByKey = badgedChunk.associateBy { it.badgeMergeKey() }
                    updateUiStateIfChanged { state ->
                        val updatedAddonStreams = state.addonStreams.map { group ->
                            group.copy(
                                streams = group.streams.map { stream ->
                                    badgedByKey[stream.badgeMergeKey()] ?: stream
                                }
                            )
                        }
                        val updatedAllStreams = updatedAddonStreams.flatMap { it.streams }
                        val currentFilter = state.selectedAddonFilter
                        val fullFiltered = groupStreamsByProvider(if (currentFilter == null) {
                            updatedAllStreams
                        } else {
                            updatedAllStreams.filter { it.addonName == currentFilter }
                        })
                        streamFilterFullList = fullFiltered
                        val pageEnd = state.filteredStreams.size
                            .coerceAtLeast(STREAM_FILTER_PAGE_SIZE.coerceAtMost(fullFiltered.size))
                            .coerceAtMost(fullFiltered.size)
                        state.copy(
                            addonStreams = updatedAddonStreams,
                            allStreams = updatedAllStreams,
                            filteredStreams = if (pageEnd >= fullFiltered.size) fullFiltered
                                else fullFiltered.subList(0, pageEnd)
                        )
                    }
                }
                // Mark processed addons as done
                badgedAddonNames = badgedAddonNames + pending.map { it.addonName }.toSet()
                // Check if new addons arrived while we were processing
                val currentAddons = _uiState.value.addonStreams
                pending = currentAddons.filter { it.addonName !in badgedAddonNames }
            }
        }
    }

    init {
        viewModelScope.launch {
            try {
                val id = contentId ?: return@launch
                if (contentType !in listOf("series", "tv") || season == null || episode == null) return@launch
                val encodedContext = savedStateHandle.get<String>("tvdbContext")
                if (encodedContext == "provider") return@launch
                val incoming = com.nuvio.tv.domain.model.TvdbPlaybackContext.decode(encodedContext)
                val selected = incoming?.let { com.nuvio.tv.data.tvdb.TvdbOrderPreference(it.seriesId, it.orderType) }
                    ?: tvdbOrderStore?.selected(playbackProfileId, listOf(id)) ?: return@launch
                capturedTvdbContext = incoming?.takeIf { it.requestVideoId == videoId && it.season == season && it.episode == episode }
                    ?: com.nuvio.tv.domain.model.TvdbPlaybackContext(selected.seriesId, selected.orderType,
                        null, season, episode, emptyList(), videoId)
                val meta = kotlinx.coroutines.withTimeoutOrNull(22_000L) {
                    metaRepository.getPlaybackMeta(playbackProfileId, contentType, id, capturedTvdbContext!!)
                }
                val candidates = meta?.videos.orEmpty().filter { it.hasResolvedSource && it.id == videoId &&
                    it.episodeIdentity?.orderType == selected.orderType && (episodeName == null || it.title == episodeName) }
                val verified = if (incoming?.episodeId != null) {
                    candidates.resolvedEpisodeForPlayback(incoming, videoId)
                } else candidates.singleOrNull { it.title == episodeName } ?: candidates.singleEpisodeSource()
                _uiState.update { it.copy(tvdbEpisodeIdentity = verified?.episodeIdentity) }
                verified?.let { capturedTvdbContext = it.tvdbPlaybackContext() }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Sources continue to use the original verified request. */ }
            finally { tvdbContextReady.complete(capturedTvdbContext) }
        }
        viewModelScope.launch {
            _uiState
                .map { state -> state.directAutoPlayMessage to state.directAutoPlayProgress }
                .distinctUntilChanged()
                .collectLatest { (message, progress) ->
                    externalPlaybackTracker.updateAutoNextOverlayStatus(message, progress)
                }
        }
        if (manualSelection) {
            // Returning from a playback error: keep the user on stream selection.
            autoPlayHandledForSession = true
            directAutoPlayModeInitializedForSession = true
            directAutoPlayFlowEnabledForSession = false
            _uiState.update {
                it.copy(
                    isDirectAutoPlayFlow = false,
                    showDirectAutoPlayOverlay = false,
                    autoPlayDecided = true,
                    autoPlayStream = null,
                    autoPlayPlaybackInfo = null,
                    directAutoPlayMessage = null
                )
            }
        }
        loadMissingMetaDetailsIfNeeded()
        loadStreams()
    }

    private fun SavedStateHandle.getOptionalString(key: String): String? {
        return get<String>(key)?.takeIf { it.isNotBlank() }
    }

    fun onEvent(event: StreamScreenEvent) {
        when (event) {
            is StreamScreenEvent.OnAddonFilterSelected -> filterByAddon(event.addonName)
            is StreamScreenEvent.OnStreamSelected -> {
                cancelPendingSourceAutoPlay()
                cancelStreamsLoad()
            }
            StreamScreenEvent.OnCancelSourceAutoPlay -> cancelPendingSourceAutoPlay()
            StreamScreenEvent.OnAutoPlayConsumed -> {
                if (autoPlayHandledForSession &&
                    _uiState.value.autoPlayStream == null &&
                    _uiState.value.autoPlayPlaybackInfo == null
                ) {
                    return
                }
                autoPlayHandledForSession = true
                tieredAutoPlayJob?.cancel()
                directAutoPlayFlowEnabledForSession = false
                // Don't dismiss overlay if external player is active - it should
                // stay visible until user returns from external player.
                val keepOverlay = externalPlaybackTracker.isTracking
                updateUiStateIfChanged {
                    it.copy(
                        autoPlayStream = null,
                        autoPlayPlaybackInfo = null,
                        autoPlayFallback = null,
                        isDirectAutoPlayFlow = false,
                        showDirectAutoPlayOverlay = if (keepOverlay) true else false,
                        directAutoPlayMessage = null
                    )
                }
            }
            StreamScreenEvent.OnRefresh -> {
                updateUiStateIfChanged {
                    it.copy(
                        isLoading = true,
                        error = null,
                        selectedAddonFilter = null,
                        filteredStreams = emptyList()
                    )
                }
                loadStreams(forceRefresh = true)
            }
            StreamScreenEvent.OnRetry -> loadStreams(forceRefresh = true)
            StreamScreenEvent.OnBackPress -> {
                cancelPendingSourceAutoPlay()
                cancelStreamsLoad()
            }
            StreamScreenEvent.OnResume -> {
                hostInForeground.value = true
                if (!externalPlaybackTracker.isTracking) {
                    streamRepository.setLocalPluginSearchPaused(false)
                }
                // Reattach to the repository-owned session if playback stopped
                // this screen's collector before every source finished.
                if (!streamLoadCompleted && streamLoadJob == null) {
                    loadStreams()
                }
            }
        }
    }

    fun cancelStreamsLoad() {
        tieredAutoPlayJob?.cancel()
        tieredAutoPlayJob = null
        streamLoadScope?.cancel()
        streamLoadScope = null
        streamLoadJob = null
        streamBadgePresentationJob?.cancel()
        streamBadgePresentationRequestId += 1
        updateUiStateIfChanged { it.copy(isLoading = false, autoPlayFallback = null, sourcesFinished = false) }
    }

    private fun cancelPendingSourceAutoPlay() {
        autoPlayHandledForSession = true
        tieredAutoPlayJob?.cancel()
        tieredAutoPlayJob = null
        directAutoPlayFlowEnabledForSession = false
        updateUiStateIfChanged {
            it.copy(autoPlayFallback = null, autoPlayStream = null, autoPlayPlaybackInfo = null, isDirectAutoPlayFlow = false,
                showDirectAutoPlayOverlay = false, directAutoPlayMessage = null)
        }
        externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
    }

    private fun shouldUseDirectAutoPlayFlow(
        playerPreference: PlayerPreference,
        streamAutoPlayMode: StreamAutoPlayMode
    ): Boolean {
        return streamAutoPlayMode != StreamAutoPlayMode.MANUAL
    }

    private fun loadStreams(forceRefresh: Boolean = false) {
        tieredAutoPlayJob?.cancel()
        tieredAutoPlayJob = null
        updateUiStateIfChanged { it.copy(autoPlayFallback = null, sourcesFinished = false) }
        streamRepository.setLocalPluginSearchPaused(false)
        streamLoadScope?.cancel()
        streamLoadScope = null
        streamLoadJob = null
        streamBadgePresentationJob?.cancel()
        streamBadgePresentationRequestId += 1
        if (forceRefresh) {
            usenetSelectionStarted = false
            UsenetPlayback.cancelPreparation(usenetPrefetchOwner)
        }
        if (forceRefresh || _uiState.value.addonStreams.isEmpty()) {
            badgedAddonNames = emptySet()
        }
        sourceChipErrorDismissJob?.cancel()
        val newScope = kotlinx.coroutines.CoroutineScope(viewModelScope.coroutineContext + kotlinx.coroutines.SupervisorJob())
        streamLoadScope = newScope
        streamLoadJob = newScope.launch {
            streamLoadCompleted = false
            val storedSettings = playerSettingsDataStore.playerSettings.first()
            val mixContinuation = mixSession?.continuationFor(playbackProfileId, contentId, videoId)
            val queue = playbackQueue?.state?.value?.takeIf { it.owner == queueOwner }?.queue
            val generatedMix = queue?.continuation?.takeIf { context ->
                queue.pending?.let { it.token == queueTicket && it.origin == com.nuvio.tv.core.playbackqueue.LaunchOrigin.GENERATED } == true &&
                    context.action.mode == com.nuvio.tv.core.playbackqueue.QueueMode.MIX
            }
            val nextSelection = if (mixContinuation != null || generatedMix != null) StreamAutoPlayPolicy.nextEpisodeSelection(storedSettings) else null
            val playerSettings = when {
                nextSelection != null -> nextSelection.settings
                autoSelectStream -> StreamAutoPlayPolicy.forExplicitAutoPlay(storedSettings)
                else -> storedSettings
            }
            val useTieredAutoPlay = !manualSelection && TieredStreamAutoPlay.isEnabled(playerSettings)
            val tieredSearchComplete = MutableStateFlow(false)
            val tieredSearchHasPayload = MutableStateFlow(false)
            val mixSourceAttempt = mixSession?.playing?.value?.takeIf {
                it.profileId == playbackProfileId && it.selection.meta.id == contentId && it.selection.video.id == videoId
            }
            val skipMixOnEmptyFallback = mixSourceAttempt != null && playerSettings.streamAutoPlayAnySourceFallbackEnabled &&
                playerSettings.streamAutoPlayTimeoutSeconds != PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_UNLIMITED
            var mixSourceFailed = false
            val previousGroup = generatedMix?.let { checkpoint ->
                bingeGroupCacheDataStore.get(checkpoint.anchor.contentId)?.takeIf { group ->
                    com.nuvio.tv.core.playbackqueue.queueGroupFingerprint(group) == checkpoint.bingeGroup
                }
            }
            val continuationBingeGroup = (previousGroup ?: mixContinuation?.preferredBingeGroup)
                ?.takeIf { storedSettings.streamAutoPlayPreferBingeGroupForNextEpisode }
            if (manualSelection || nextSelection?.automatic == false) {
                directAutoPlayModeInitializedForSession = true
                directAutoPlayFlowEnabledForSession = false
                autoPlayHandledForSession = true
            } else if (!directAutoPlayModeInitializedForSession) {
                directAutoPlayFlowEnabledForSession = shouldUseDirectAutoPlayFlow(
                    playerPreference = playerSettings.playerPreference,
                    streamAutoPlayMode = playerSettings.streamAutoPlayMode
                ) || useTieredAutoPlay
                // In MANUAL mode, still enable direct auto-play if a persisted
                // binge group exists - same behavior as playNextEpisode in the player.
                if (!directAutoPlayFlowEnabledForSession &&
                    playerSettings.streamAutoPlayPreferBingeGroupForNextEpisode &&
                    playerSettings.streamAutoPlayReuseBingeGroup
                ) {
                    val hasBingeGroup = contentId?.let { bingeGroupCacheDataStore.get(it) } != null
                    if (hasBingeGroup) {
                        directAutoPlayFlowEnabledForSession = true
                    }
                }
                directAutoPlayModeInitializedForSession = true
            }

            if (
                playerSettings.streamAutoPlayMode == StreamAutoPlayMode.REGEX_MATCH &&
                !StreamAutoPlayPolicy.isRegexSelectionConfigured(playerSettings.streamAutoPlayRegex) && !useTieredAutoPlay
            ) {
                directAutoPlayFlowEnabledForSession = false
                autoPlayHandledForSession = true
            }

            val directFlowActive = directAutoPlayFlowEnabledForSession
            var resolvedAutoPlayTarget = false

            if (directFlowActive) {
                updateUiStateIfChanged {
                    it.copy(
                        isDirectAutoPlayFlow = true,
                        showDirectAutoPlayOverlay = true,
                        autoPlayDecided = true,
                        directAutoPlayMessage = if (playerSettings.showPlayerLoadingStatus) {
                            context.getString(R.string.stream_finding_source)
                        } else {
                            null
                        }
                    )
                }
            } else {
                updateUiStateIfChanged {
                    it.copy(autoPlayDecided = true)
                }
            }

            if (!autoPlayHandledForSession && playerSettings.streamReuseLastLinkEnabled) {
                tvdbContextReady.await()
                val cached = streamLinkCacheDataStore.getValid(streamCacheKeys,
                    playerSettings.streamReuseLastLinkCacheHours * 60L * 60L * 1000L, playerSettings.streamReuseLastLinkEnabled)
                if (cached != null && (nextSelection?.bingeGroupOnly != true ||
                        (!continuationBingeGroup.isNullOrBlank() && cached.bingeGroup == continuationBingeGroup))) {
                    autoPlayHandledForSession = true
                    resolvedAutoPlayTarget = true
                    val isCachedTorrent = cached.infoHash != null && cached.url.isNullOrBlank()
                    val showOverlay = playerSettings.playerPreference == PlayerPreference.EXTERNAL
                    updateUiStateIfChanged {
                        it.copy(
                            autoPlayPlaybackInfo = StreamPlaybackInfo(
                                url = cached.url.takeIf { u -> u.isNotBlank() },
                                title = title,
                                streamName = cached.streamName,
                                year = cached.year ?: year,
                                isExternal = false,
                                isTorrent = isCachedTorrent,
                                infoHash = cached.infoHash,
                                ytId = null,
                                headers = cached.headers,
                                contentId = contentId ?: videoId.substringBefore(":"),
                                contentType = contentType,
                                contentName = contentName ?: title,
                                poster = poster,
                                backdrop = backdrop,
                                logo = logo,
                                videoId = videoId,
                                season = season,
                                episode = episode,
                                episodeTitle = episodeName,
                                bingeGroup = cached.bingeGroup,
                                profileId = playbackProfileId,
                                filename = cached.filename,
                                videoHash = cached.videoHash,
                                videoSize = cached.videoSize,
                                fileIdx = cached.fileIdx,
                                sources = cached.sources,
                                contentLanguage = cached.contentLanguage ?: contentLanguage,
                                audioDelayMs = cached.audioDelayMs,
                                audioDelayLanguage = cached.audioDelayLanguage,
                                clearKeys = cached.clearKeys,
                                addonName = cached.addonName,
                                addonLogo = cached.addonLogo,
                                streamDescription = cached.streamDescription,
                                fromLinkCache = true
                            ),
                            showDirectAutoPlayOverlay = showOverlay || it.showDirectAutoPlayOverlay,
                            isDirectAutoPlayFlow = showOverlay || it.isDirectAutoPlayFlow
                        )
                    }
                }
            }

            updateUiStateIfChanged {
                it.copy(
                    isLoading = forceRefresh || it.allStreams.isEmpty(),
                    error = null,
                    showDirectAutoPlayOverlay = if (directFlowActive) true else it.showDirectAutoPlayOverlay
                )
            }

            val isNativeServerRequest = serverStreams.isNativeRequest(videoId)
            val serverSourceNames = serverStreams.sources(contentType, videoId, season, episode).map { it.name }
            val preferredServerNames = serverStreams.preferredSourceNames(contentType, videoId)
            val addonSources = if (isNativeServerRequest) {
                kotlinx.coroutines.flow.flowOf(emptyList())
            } else {
                iptvSources?.priorityRows() ?: addonRepository.getInstalledAddons()
            }
            val installedAddons = addonSources.first().enabledAddons()
            val installedAddonOrder = installedAddons.map { it.displayName }
            var pickerOrder = installedAddonOrder
            autoPlayInstalledAddonNames = installedAddonOrder.toSet()
            val directDebridSourceNames = emptyList<String>()
            val directDebridAvailable = false
            val persistedBingeGroup = if (mixContinuation != null || generatedMix != null) continuationBingeGroup else if (playerSettings.streamAutoPlayPreferBingeGroupForNextEpisode &&
                playerSettings.streamAutoPlayReuseBingeGroup) {
                contentId?.let { bingeGroupCacheDataStore.get(it) }
            } else null
            val persistedFilename = if (mixContinuation == null && generatedMix == null && persistedBingeGroup != null) {
                contentId?.let { bingeGroupCacheDataStore.getFilename(it) }
            } else null
            val persistedInfoHash = if (mixContinuation == null && generatedMix == null && persistedBingeGroup != null) {
                contentId?.let { bingeGroupCacheDataStore.getInfoHash(it) }
            } else null

            fun selectFinalStream(streams: List<Stream>): Stream? =
                StreamAutoPlaySelector.selectAutoPlayStream(
                    sourceSettings = playerSettings,
                    streams = streams,
                    mode = playerSettings.streamAutoPlayMode,
                    regexPattern = playerSettings.streamAutoPlayRegex,
                    source = playerSettings.streamAutoPlaySource,
                    installedAddonNames = installedAddonOrder.toSet(),
                    selectedAddons = playerSettings.streamAutoPlaySelectedAddons,
                    selectedPlugins = playerSettings.streamAutoPlaySelectedPlugins,
                    preferredBingeGroup = persistedBingeGroup,
                    preferBingeGroupInSelection = persistedBingeGroup != null,
                    bingeGroupOnly = nextSelection?.bingeGroupOnly == true
                )

            suspend fun applySuccess(addonStreamGroups: List<AddonStreams>, isAllLoaded: Boolean) {
                val preselectRegex = isAllLoaded && !useTieredAutoPlay && !autoPlayHandledForSession &&
                    !resolvedAutoPlayTarget && playerSettings.streamAutoPlayMode == StreamAutoPlayMode.REGEX_MATCH
                val previous = _uiState.value.allStreams
                val initialOrder = pickerOrder
                fun prepare(previousStreams: List<Stream>, order: List<String>) = prepareStreamEmission(
                    addonStreamGroups, order, preferredServerNames, previousStreams,
                    if (preselectRegex) ::selectFinalStream else null
                )
                val prepared = if (addonStreamGroups.sumOf { it.streams.size } > STREAM_FILTER_PAGE_SIZE) {
                    val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { prepare(previous, initialOrder) }
                    if (streamLoadScope !== newScope) return
                    // Badges, debrid status or the synced source order can change while suspended.
                    if (_uiState.value.allStreams === previous && pickerOrder == initialOrder) result
                    else prepare(_uiState.value.allStreams, pickerOrder)
                } else prepare(previous, initialOrder)
                val mergedAddonStreams = prepared.groups
                val allStreams = prepared.streams
                val availableAddons = mergedAddonStreams.map { it.addonName }

                // Early binge group match: if we have a persisted binge group, try to
                // match it immediately on every emission without waiting for all addons.
                // When a persisted filename is available, prefer binge group + filename first.
                val earlyBingeGroupMatch = if (!useTieredAutoPlay && !autoPlayHandledForSession && !resolvedAutoPlayTarget && persistedBingeGroup != null) {
                    val nextFilename = if (persistedFilename != null) {
                        val extracted = com.nuvio.tv.core.player.FilenameEpisodeMatcher.extractSeasonEpisode(persistedFilename)
                        if (extracted != null) {
                            com.nuvio.tv.core.player.FilenameEpisodeMatcher.buildNextFilename(
                                filename = persistedFilename,
                                currentSeason = extracted.first,
                                currentEpisode = extracted.second,
                                nextSeason = season,
                                nextEpisode = episode ?: 0
                            ) ?: persistedFilename
                        } else {
                            // No episode pattern (e.g. movie) — match the exact filename.
                            persistedFilename
                        }
                    } else null
                    // Try binge group + filename first
                    val bingeAndFilename = if (nextFilename != null) {
                        StreamAutoPlaySelector.selectEarlyBingeGroupMatch(
                            StreamAutoPlaySelector.automaticStreams(allStreams, playerSettings, installedAddonOrder.toSet()).filter { stream ->
                                !stream.isExternal() &&
                                    com.nuvio.tv.core.player.FilenameEpisodeMatcher.matches(
                                        stream.behaviorHints?.filename, nextFilename
                                    )
                            },
                            persistedBingeGroup
                        )
                    } else null
                    // Try binge group + infoHash when filename match failed or was unavailable
                    val bingeAndInfoHash = if (bingeAndFilename == null && persistedInfoHash != null) {
                        StreamAutoPlaySelector.selectEarlyBingeGroupMatch(
                            StreamAutoPlaySelector.automaticStreams(allStreams, playerSettings, installedAddonOrder.toSet()).filter { stream ->
                                !stream.isExternal() &&
                                    stream.infoHash?.equals(persistedInfoHash, ignoreCase = true) == true
                            },
                            persistedBingeGroup
                        )
                    } else null
                    // Fall back to binge group alone
                    bingeAndFilename ?: bingeAndInfoHash ?: StreamAutoPlaySelector.selectAutoPlayStream(
                        sourceSettings = playerSettings,
                        streams = allStreams,
                        mode = playerSettings.streamAutoPlayMode,
                        regexPattern = playerSettings.streamAutoPlayRegex,
                        source = playerSettings.streamAutoPlaySource,
                        installedAddonNames = installedAddonOrder.toSet(),
                        selectedAddons = playerSettings.streamAutoPlaySelectedAddons,
                        selectedPlugins = playerSettings.streamAutoPlaySelectedPlugins,
                        preferredBingeGroup = persistedBingeGroup,
                        preferBingeGroupInSelection = true,
                        bingeGroupOnly = true
                    )
                } else null

                // Auto-select only after all addons have responded or the
                // configured timeout has elapsed. This gives slower addons a
                // chance to return higher-quality streams before the selector
                // picks from whatever is available.
                val shouldAutoSelect = !useTieredAutoPlay && !autoPlayHandledForSession && !resolvedAutoPlayTarget && isAllLoaded
                val selectedAutoPlayStream = if (pin != null) {
                    if (!isAllLoaded || resolvedAutoPlayTarget) null else {
                        allStreams.singleOrNull { pin.matchesCandidate(it) }.also {
                            if (it == null) failQueueLaunch()
                        }
                    }
                } else if (earlyBingeGroupMatch != null) {
                    earlyBingeGroupMatch
                } else if (!shouldAutoSelect) {
                    null
                } else {
                    if (preselectRegex) prepared.selection else selectFinalStream(allStreams)
                }
                if (selectedAutoPlayStream != null) {
                    resolvedAutoPlayTarget = true
                }

                val currentFilter = _uiState.value.selectedAddonFilter
                val fullFiltered = groupStreamsByProvider(if (currentFilter == null) {
                    allStreams
                } else {
                    allStreams.filter { it.addonName == currentFilter }
                })
                streamFilterFullList = fullFiltered
                val currentPageSize = _uiState.value.filteredStreams.size
                val isFirstLoad = currentPageSize == 0
                val paginatedStreams = if (isFirstLoad && fullFiltered.size > STREAM_FILTER_PAGE_SIZE) {
                    fullFiltered.subList(0, STREAM_FILTER_PAGE_SIZE)
                } else {
                    fullFiltered
                }

                updateUiStateIfChanged {
                    it.copy(
                        isLoading = false,
                        addonStreams = mergedAddonStreams,
                        allStreams = allStreams,
                        filteredStreams = paginatedStreams,
                        availableAddons = availableAddons,
                        sourceChips = orderedSourceChips(
                            existing = it.sourceChips,
                            succeededNames = mergedAddonStreams.map { it.addonName },
                            sourceOrder = pickerOrder
                        ),
                        // Preserve an already-resolved stream: the post-collect
                        // "isAllLoaded=true" pass re-runs the selector with
                        // shouldAutoSelect=false once a target is resolved, and
                        // would otherwise clobber the real pick with null before
                        // Compose observes it.
                        autoPlayStream = selectedAutoPlayStream ?: it.autoPlayStream,
                        error = null,
                        showDirectAutoPlayOverlay = if (directAutoPlayFlowEnabledForSession || it.autoPlayPlaybackInfo != null) {
                            true
                        } else {
                            false
                        }
                    )
                }
                scheduleStreamBadgePresentation(mergedAddonStreams)
            }

            suspend fun runTieredAutoPlay(snapshots: kotlinx.coroutines.flow.Flow<StreamAutoPlaySnapshot>) {
                if (resolvedAutoPlayTarget || autoPlayHandledForSession) return
                var pickerRevealed = false
                val selected = TieredStreamAutoPlay.awaitSelection(
                    settings = playerSettings,
                    snapshots = snapshots,
                    installedAddonNames = installedAddonOrder.toSet(),
                    preferredBingeGroup = persistedBingeGroup,
                    bingeGroupOnly = nextSelection?.bingeGroupOnly == true,
                    stopAtEmptyFallback = skipMixOnEmptyFallback,
                    canSelect = { hostInForeground.value && !autoPlayHandledForSession },
                    onProgress = { decision ->
                        if (!autoPlayHandledForSession && decision.showPicker) {
                            directAutoPlayFlowEnabledForSession = false
                            updateUiStateIfChanged {
                                it.copy(isDirectAutoPlayFlow = false, showDirectAutoPlayOverlay = false,
                                    directAutoPlayMessage = null, autoPlayFallback = decision.progress)
                            }
                            if (!pickerRevealed) {
                                pickerRevealed = true
                                externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                            }
                        }
                    },
                )
                ensureActive()
                if (selected != null && !autoPlayHandledForSession) {
                    resolvedAutoPlayTarget = true
                    directAutoPlayFlowEnabledForSession = true
                    updateUiStateIfChanged {
                        it.copy(autoPlayStream = selected, autoPlayFallback = null,
                            isDirectAutoPlayFlow = true, showDirectAutoPlayOverlay = true)
                    }
                } else {
                    updateUiStateIfChanged { it.copy(autoPlayFallback = null, isLoading = false) }
                    if (!autoPlayHandledForSession && skipMixOnEmptyFallback && mixSourceAttempt != null &&
                        mixSession?.reportSourceUnavailable(mixSourceAttempt) == true) {
                        mixSourceFailed = true
                        autoPlayHandledForSession = true
                    }
                }
            }

            if (shouldAttemptEmbeddedMetaStreamLookup()) {
                getEmbeddedStreamsFromMeta()?.let { embeddedAddonStreams ->
                    Log.d(
                        TAG,
                        "Using embedded video streams for videoId=$videoId count=${embeddedAddonStreams.streams.size}"
                    )
                    applySuccess(listOf(embeddedAddonStreams), isAllLoaded = true)
                    updateUiStateIfChanged { it.copy(sourcesFinished = !resolvedAutoPlayTarget) }
                    updateSourceChipsForEmbedded(embeddedAddonStreams.addonName)
                    if (useTieredAutoPlay && !resolvedAutoPlayTarget && !autoPlayHandledForSession) {
                        tieredAutoPlayJob = launch {
                            runTieredAutoPlay(kotlinx.coroutines.flow.flowOf(StreamAutoPlaySnapshot(_uiState.value.allStreams, complete = true)))
                        }
                        tieredAutoPlayJob?.join()
                    }
                    if (directAutoPlayFlowEnabledForSession && !resolvedAutoPlayTarget) {
                        directAutoPlayFlowEnabledForSession = false
                        updateUiStateIfChanged {
                            it.copy(
                                isDirectAutoPlayFlow = false,
                                showDirectAutoPlayOverlay = false,
                                directAutoPlayMessage = null
                            )
                        }
                    }
                    return@launch
                }
            }

            val alreadySucceededNames = if (forceRefresh) {
                emptySet()
            } else {
                _uiState.value.addonStreams.mapTo(linkedSetOf()) { it.addonName }
            }
            updateSourceChipsForFetchStart(
                installedAddons = installedAddons,
                directDebridSourceNames = directDebridSourceNames,
                serverSourceNames = serverSourceNames,
                includePlugins = !isNativeServerRequest,
                alreadySucceededNames = alreadySucceededNames
            )

            // A foreground account sync can update Add-ons after the picker is already open.
            val manualPicker = manualSelection || playerSettings.streamAutoPlayMode == StreamAutoPlayMode.MANUAL
            if (manualPicker && !isNativeServerRequest) {
                newScope.launch {
                    addonSources.map { sources -> sources.enabledAddons().map { it.displayName } }
                        .distinctUntilChanged().collect { order ->
                            if (order == pickerOrder) return@collect
                            pickerOrder = order
                            updateUiStateIfChanged { state ->
                                state.withManualSourceOrder(order, preferredServerNames) { filtered ->
                                    streamFilterFullList = filtered
                                }
                            }
                        }
                }
            }

            var lastSuccessData: List<AddonStreams>? = null
            var finalResponseSucceeded = false
            var autoSelectTriggered = false
            var timeoutElapsed = false
            var debridPreparationLaunched = false
            val isUnlimitedTimeout = playerSettings.streamAutoPlayTimeoutSeconds == PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_UNLIMITED

            fun launchDirectDebridPreparationIfNeeded(streamGroups: List<AddonStreams>) {
                if (debridPreparationLaunched || streamGroups.none { group -> group.streams.any { it.isReadyForDebridPreparation() } }) {
                    return
                }
                debridPreparationLaunched = true
                // Off the main thread: each prepared link rewrites the whole stream list,
                // and the badge job can make that update retry many times.
                newScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                    directDebridStreamPreparer.prepare(
                        streams = _uiState.value.allStreams,
                        season = season,
                        episode = episode,
                        playerSettings = playerSettings,
                        installedAddonNames = installedAddonOrder.toSet()
                    ) { original, prepared ->
                        if (streamLoadScope !== newScope) return@prepare
                        updateUiStateIfChanged { state ->
                            val updatedGroups = directDebridStreamPreparer.replacePreparedStream(
                                groups = state.addonStreams,
                                original = original,
                                prepared = prepared
                            )
                            if (updatedGroups == state.addonStreams) {
                                state
                            } else {
                                val updatedAllStreams = updatedGroups.flatMap { addonStreams ->
                                    addonStreams.streams
                                }
                                val currentFilter = state.selectedAddonFilter
                                val fullFiltered = groupStreamsByProvider(if (currentFilter == null) {
                                    updatedAllStreams
                                } else {
                                    updatedAllStreams.filter { it.addonName == currentFilter }
                                })
                                streamFilterFullList = fullFiltered
                                val pageEnd = state.filteredStreams.size
                                    .coerceAtLeast(STREAM_FILTER_PAGE_SIZE.coerceAtMost(fullFiltered.size))
                                    .coerceAtMost(fullFiltered.size)
                                state.copy(
                                    addonStreams = updatedGroups,
                                    allStreams = updatedAllStreams,
                                    filteredStreams = if (pageEnd >= fullFiltered.size) fullFiltered
                                        else fullFiltered.subList(0, pageEnd)
                                )
                            }
                        }
                    }
                }
            }

            val streamLoadInner = launch {
                streamRepository.getStreamsFromAllAddons(
                    type = contentType,
                    videoId = videoId,
                    season = season,
                    episode = episode,
                    forceRefresh = forceRefresh,
                    contentContext = com.nuvio.tv.domain.model.StreamContentContext(contentId ?: videoId,
                        contentName ?: title, com.nuvio.tv.core.tracking.extractTrackingYear(year), episodeName, capturedTvdbContext),
                    priorityBingeGroup = persistedBingeGroup
                ).collect { result ->
                    finalResponseSucceeded = result is NetworkResult.Success
                    when (result) {
                        is NetworkResult.Success -> {
                            lastSuccessData = result.data
                            applySuccess(result.data, isAllLoaded = false)
                            tieredSearchHasPayload.value = true
                            launchDirectDebridPreparationIfNeeded(result.data)

                            if (useTieredAutoPlay || autoSelectTriggered || resolvedAutoPlayTarget || autoPlayHandledForSession) {
                                // Already resolved — nothing more to do.
                            } else if (timeoutElapsed) {
                                // Timeout elapsed: run full auto-select (binge
                                // group preferred, then fallback to mode).
                                applySuccess(result.data, isAllLoaded = true)
                                if (resolvedAutoPlayTarget) {
                                    autoSelectTriggered = true
                                } else if (directAutoPlayFlowEnabledForSession && !isUnlimitedTimeout) {
                                    // Bounded/instant timeout: no match found.
                                    // If there are still torrents with a pending
                                    // debrid cache check, wait for the next emission
                                    // (which will carry the CACHED/NOT_CACHED result)
                                    // instead of showing the picker immediately.
                                    val hasCheckingTorrents = result.data.any { group ->
                                        group.streams.any { s ->
                                            s.isTorrent() && s.debridCacheStatus?.state == com.nuvio.tv.domain.model.StreamDebridCacheState.CHECKING
                                        }
                                    }
                                    if (!hasCheckingTorrents) {
                                        autoPlayHandledForSession = true
                                        directAutoPlayFlowEnabledForSession = false
                                        updateUiStateIfChanged {
                                            it.copy(
                                                isDirectAutoPlayFlow = false,
                                                showDirectAutoPlayOverlay = false,
                                                directAutoPlayMessage = null
                                            )
                                        }
                                    }
                                }
                            } else if (directFlowActive && persistedBingeGroup != null) {
                                // Before timeout: eagerly check binge group only
                                // (no fallback to FIRST_STREAM/REGEX yet). If a
                                // match is found we can start playback immediately
                                // without waiting for the full timeout.
                                val orderedStreams = StreamAutoPlaySelector.orderAddonStreams(
                                    result.data, installedAddonOrder, preferredServerNames
                                )
                                val allStreams = orderedStreams.flatMap { it.streams }
                                val earlyMatch = StreamAutoPlaySelector.selectAutoPlayStream(
                                    sourceSettings = playerSettings,
                                    streams = allStreams,
                                    mode = playerSettings.streamAutoPlayMode,
                                    regexPattern = playerSettings.streamAutoPlayRegex,
                                    source = playerSettings.streamAutoPlaySource,
                                    installedAddonNames = installedAddonOrder.toSet(),
                                    selectedAddons = playerSettings.streamAutoPlaySelectedAddons,
                                    selectedPlugins = playerSettings.streamAutoPlaySelectedPlugins,
                                    preferredBingeGroup = persistedBingeGroup,
                                    preferBingeGroupInSelection = true,
                                    bingeGroupOnly = true
                                )
                                if (earlyMatch != null) {
                                    resolvedAutoPlayTarget = true
                                    autoSelectTriggered = true
                                    updateUiStateIfChanged {
                                        it.copy(
                                            autoPlayStream = earlyMatch,
                                            showDirectAutoPlayOverlay = true
                                        )
                                    }
                                }
                            }
                        }
                        is NetworkResult.Error -> {
                            if (directAutoPlayFlowEnabledForSession) {
                                directAutoPlayFlowEnabledForSession = false
                            }
                            updateUiStateIfChanged {
                                it.copy(
                                    isLoading = false,
                                    error = result.message,
                                    isDirectAutoPlayFlow = false,
                                    showDirectAutoPlayOverlay = false,
                                    directAutoPlayMessage = null
                                )
                            }
                        }
                        NetworkResult.Loading -> {
                            updateUiStateIfChanged {
                                it.copy(
                                    isLoading = forceRefresh || it.allStreams.isEmpty(),
                                    showDirectAutoPlayOverlay = if (directAutoPlayFlowEnabledForSession) {
                                        true
                                    } else {
                                        it.showDirectAutoPlayOverlay
                                    }
                                )
                            }
                        }
                    }
                }
                // All addons finished — run auto-select if not yet triggered
                tieredSearchComplete.value = true
                if (!useTieredAutoPlay && !autoSelectTriggered) {
                    autoSelectTriggered = true
                    lastSuccessData?.let { applySuccess(it, isAllLoaded = true) }
                }
                // A timeout also runs applySuccess(isAllLoaded = true). Only normal collection
                // completion proves a later source cannot still supply another picker entry.
                updateUiStateIfChanged { it.copy(sourcesFinished = finalResponseSucceeded && !resolvedAutoPlayTarget) }
                markRemainingSourceChipsAsError()
                if (!useTieredAutoPlay && directAutoPlayFlowEnabledForSession && !resolvedAutoPlayTarget) {
                    directAutoPlayFlowEnabledForSession = false
                    // All addons finished with no instant stream to auto-play: drop the loader and
                    // reveal the manual picker now instead of holding until the hard timeout. Clear
                    // isLoading too, so an empty result set doesn't leave the screen stuck loading.
                    updateUiStateIfChanged {
                        it.copy(
                            isLoading = false,
                            isDirectAutoPlayFlow = false,
                            showDirectAutoPlayOverlay = false,
                            directAutoPlayMessage = null
                        )
                    }
                    externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                }
            }

            // Timeout semantics:
            // - 0 (instant): timeoutElapsed immediately, first addon response
            //   triggers auto-select; if no match -> dismiss overlay at once.
            // - 1-30s (bounded): wait the configured delay, then auto-select
            //   from whatever streams arrived; if no match -> dismiss overlay.
            // - unlimited: check each addon response as it arrives; if a match
            //   is found use it immediately; otherwise keep waiting until all
            //   addons finish or the hard timeout (60s) forces a fallback.
            if (useTieredAutoPlay && !resolvedAutoPlayTarget && !autoPlayHandledForSession) {
                streamLoadInner.invokeOnCompletion { tieredSearchComplete.value = true }
                tieredAutoPlayJob = launch {
                    runTieredAutoPlay(combine(
                        _uiState.map { it.allStreams }.distinctUntilChanged(), tieredSearchComplete, tieredSearchHasPayload
                    ) { streams, complete, fresh -> StreamAutoPlaySnapshot(if (fresh) streams else emptyList(), complete) })
                }
                tieredAutoPlayJob?.join()
                if (mixSourceFailed || (!resolvedAutoPlayTarget && !autoPlayHandledForSession)) {
                    autoPlayHandledForSession = true
                    streamLoadInner.cancel()
                    markRemainingSourceChipsAsError()
                }
            } else {
                val timeoutMs = playerSettings.streamAutoPlayTimeoutSeconds * 1_000L
                if (PlayerSettings.isBoundedTimeout(playerSettings.streamAutoPlayTimeoutSeconds)) {
                    delay(timeoutMs)
                }
                timeoutElapsed = true
                val directDebridLoadedByTimeout = !directDebridAvailable ||
                    lastSuccessData?.any { it.addonName in directDebridSourceNames } == true
                if (!autoSelectTriggered && lastSuccessData != null && directDebridLoadedByTimeout) {
                    applySuccess(lastSuccessData, isAllLoaded = true)
                    if (resolvedAutoPlayTarget) {
                        autoSelectTriggered = true
                    }
                }

                // For instant/bounded timeout: if streams arrived but no auto-play
                // target was resolved, tear down the overlay immediately so the
                // user sees the stream picker.
                // For unlimited: keep the overlay — we continue checking as more
                // addons respond until the hard timeout below.
                if (directFlowActive && !resolvedAutoPlayTarget && lastSuccessData != null && !isUnlimitedTimeout) {
                    // If torrents are still pending cache check, the next emission
                    // will carry the result — don't tear down yet.
                    val hasCheckingTorrents = lastSuccessData?.any { group ->
                        group.streams.any { s ->
                            s.isTorrent() && s.debridCacheStatus?.state == com.nuvio.tv.domain.model.StreamDebridCacheState.CHECKING
                        }
                    } == true
                    if (!hasCheckingTorrents) {
                        autoPlayHandledForSession = true
                        directAutoPlayFlowEnabledForSession = false
                        updateUiStateIfChanged {
                            it.copy(
                                isDirectAutoPlayFlow = false,
                                showDirectAutoPlayOverlay = false,
                                directAutoPlayMessage = null
                            )
                        }
                    }
                }

            }

            // Hard wall-clock fallback: if the upstream stream flow never terminates
            // (e.g. a scraper hangs and keeps the plugin channelFlow open), the direct
            // autoplay overlay would otherwise stay visible indefinitely. Force a
            // teardown so the user lands in the manual stream list with whatever
            // results have already arrived.
            if (directFlowActive) {
                delay(DIRECT_AUTOPLAY_HARD_TIMEOUT_MS)
                // A resolved target that never actually started playback (e.g. a dead
                // Reuse Last Link) leaves the loader up, since every earlier teardown is
                // gated on !resolvedAutoPlayTarget. Only stuck if still foregrounded: a
                // healthy external launch backgrounds us and keeps the VM alive behind
                // the player for the whole episode.
                val hasResolvedOverlay = resolvedAutoPlayTarget &&
                    (_uiState.value.showDirectAutoPlayOverlay || _uiState.value.externalPlayerOverlayVisible)
                if (hasResolvedOverlay) {
                    DirectAutoPlayWatchdogPolicy.awaitForeground(hostInForeground)
                }
                val phantomStuck = DirectAutoPlayWatchdogPolicy.shouldTearDownResolvedTarget(
                    resolvedAutoPlayTarget = resolvedAutoPlayTarget,
                    hostInForeground = hostInForeground.value,
                    showDirectAutoPlayOverlay = _uiState.value.showDirectAutoPlayOverlay,
                    externalPlayerOverlayVisible = _uiState.value.externalPlayerOverlayVisible
                )
                if ((directAutoPlayFlowEnabledForSession && !resolvedAutoPlayTarget) || phantomStuck) {
                    Log.w(TAG, "Direct autoplay hard timeout reached; falling back to manual selection")
                    lastSuccessData?.let {
                        if (!autoSelectTriggered) {
                            autoSelectTriggered = true
                            applySuccess(it, isAllLoaded = true)
                        }
                    }
                    if (!resolvedAutoPlayTarget || phantomStuck) {
                        directAutoPlayFlowEnabledForSession = false
                        updateUiStateIfChanged {
                            it.copy(
                                isLoading = false,
                                isDirectAutoPlayFlow = false,
                                showDirectAutoPlayOverlay = false,
                                externalPlayerOverlayVisible = false,
                                autoPlayPlaybackInfo = null,
                                directAutoPlayMessage = null
                            )
                        }
                        externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                        streamLoadInner.cancel()
                        markRemainingSourceChipsAsError()
                    }
                }
            }
            // Wait for the inner collection to actually finish before
            // marking the load as completed.  Without this join the outer
            // coroutine races past the timeout/hard-timeout blocks and
            // sets streamLoadCompleted = true while addons are still
            // being fetched — which makes OnResume think there is nothing
            // left to do when the user returns from the player.
            streamLoadInner.join()
            // Only mark completed if the coroutine was NOT cancelled.
            // ensureActive() throws CancellationException if the scope
            // was cancelled (e.g. user selected a stream and navigated
            // to the player), preventing a false "completed" flag that
            // would block resumption on return.
            ensureActive()
            streamLoadCompleted = true
        }
    }

    private fun shouldAttemptEmbeddedMetaStreamLookup(): Boolean {
        if (serverStreams.isNativeRequest(videoId)) return false
        val metaId = contentId?.takeIf { it.isNotBlank() } ?: return false
        if (contentType.isBlank()) return false
        if (metaRepository.getCachedMeta(contentType, metaId)?.videos?.any {
                it.id == videoId && it.streams.isNotEmpty()
            } == true) return true
        if (contentType.equals("other", ignoreCase = true)) return true

        val canonicalVideoMetaId = videoId.substringBefore(":")
        return !metaId.equals(canonicalVideoMetaId, ignoreCase = true)
    }

    private suspend fun updateSourceChipsForFetchStart(
        installedAddons: List<com.nuvio.tv.domain.model.Addon>,
        directDebridSourceNames: List<String>,
        serverSourceNames: List<String>,
        includePlugins: Boolean,
        alreadySucceededNames: Set<String> = emptySet()
    ) {
        val addonNames = installedAddons
            .filter { it.supportsStreamResourceForChip(contentType) }
            .map { it.displayName }

        val pluginNames = try {
            if (includePlugins && pluginManager.pluginsEnabled.first()) {
                val groupByRepository = pluginManager.groupStreamsByRepository.first()
                val scrapers = pluginManager.enabledScrapers.first()
                    .filter { it.supportsType(contentType) }
                if (groupByRepository) {
                    val repositoriesById = pluginManager.repositories.first().associateBy { it.id }
                    scrapers
                        .map { scraper ->
                            repositoriesById[scraper.repositoryId]?.name?.takeIf { it.isNotBlank() } ?: scraper.name
                        }
                        .distinct()
                } else {
                    scrapers
                        .map { it.name }
                        .distinct()
                }
            } else {
                emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }

        val orderedNames = (directDebridSourceNames + serverSourceNames + addonNames + pluginNames).distinct()
        if (orderedNames.isEmpty()) {
            updateUiStateIfChanged { it.copy(sourceChips = emptyList()) }
            return
        }

        updateUiStateIfChanged { state ->
            state.copy(
                sourceChips = orderedNames.map { name ->
                    if (name in alreadySucceededNames) {
                        SourceChipItem(name = name, status = SourceChipStatus.SUCCESS)
                    } else {
                        SourceChipItem(name = name, status = SourceChipStatus.LOADING)
                    }
                }
            )
        }
    }

    private fun updateSourceChipsForEmbedded(name: String) {
        updateUiStateIfChanged { state ->
            val chips = if (state.sourceChips.any { it.name == name }) {
                state.sourceChips.map { chip ->
                    if (chip.name == name) chip.copy(status = SourceChipStatus.SUCCESS) else chip
                }
            } else {
                listOf(SourceChipItem(name = name, status = SourceChipStatus.SUCCESS))
            }
            state.copy(sourceChips = chips)
        }
    }

    private fun markRemainingSourceChipsAsError() {
        var markedAnyError = false
        updateUiStateIfChanged { state ->
            val hasPending = state.sourceChips.any { it.status == SourceChipStatus.LOADING }
            if (!hasPending) return@updateUiStateIfChanged state
            markedAnyError = true
            state.copy(
                sourceChips = state.sourceChips.map { chip ->
                    if (chip.status == SourceChipStatus.LOADING) {
                        chip.copy(status = SourceChipStatus.ERROR)
                    } else {
                        chip
                    }
                }
            )
        }
        if (markedAnyError) {
            scheduleErrorChipRemoval()
        }
    }

    private fun scheduleErrorChipRemoval() {
        sourceChipErrorDismissJob?.cancel()
        sourceChipErrorDismissJob = viewModelScope.launch {
            delay(1600L)
            updateUiStateIfChanged { state ->
                val remaining = state.sourceChips.filterNot { it.status == SourceChipStatus.ERROR }
                if (remaining.size == state.sourceChips.size) state else state.copy(sourceChips = remaining)
            }
        }
    }

    private fun com.nuvio.tv.domain.model.Addon.supportsStreamResourceForChip(type: String): Boolean {
        if (baseUrl == com.nuvio.tv.launcher.WatchHub.KEY) {
            return com.nuvio.tv.launcher.WatchHub.lookupId(type, videoId, season, episode) != null
        }
        return resources.any { resource ->
            resource.name == "stream" &&
                (resource.types.isEmpty() || resource.types.any { it.equals(type, ignoreCase = true) }) &&
                run {
                    val prefixes = resource.idPrefixes?.takeIf { it.isNotEmpty() }
                        ?: idPrefixes.takeIf { it.isNotEmpty() }
                    prefixes == null || prefixes.any { prefix -> videoId.startsWith(prefix) }
                }
        }
    }

    private suspend fun getEmbeddedStreamsFromMeta(): AddonStreams? {
        if (tvdbContextReady.await() != null) return null
        val metaId = contentId?.takeIf { it.isNotBlank() } ?: return null
        val cached = metaRepository.getCachedMeta(contentType, metaId)
            ?.takeIf { meta -> meta.videos.any { it.id == videoId && it.streams.isNotEmpty() } }
        val meta = cached ?: run {
            val result = metaRepository.getProviderMeta(type = contentType, id = metaId)
                .first { it !is NetworkResult.Loading }
            (result as? NetworkResult.Success)?.data
        } ?: return null
        val video = meta.videos.firstOrNull { it.id == videoId } ?: return null
        if (video.streams.isEmpty()) return null

        val streams = video.streams.filter { context.offerAllowed(playbackProfileId,it) }.map { stream ->
            stream.copy(
                name = stream.name ?: stream.title ?: stream.description ?: embeddedStreamFallbackName,
                addonName = embeddedStreamGroupName,
                addonLogo = null
            )
        }

        if (streams.isEmpty()) return null
        return AddonStreams(
            addonName = embeddedStreamGroupName,
            addonLogo = null,
            streams = streams
        )
    }

    private fun loadMissingMetaDetailsIfNeeded() {
        val requiresMetadataLookup = genres.isNullOrBlank() || year.isNullOrBlank() || runtime == null
        val metaId = contentId ?: videoId.substringBefore(":")
        if (metaId.isBlank() || contentType.isBlank()) return

        viewModelScope.launch {
            val selection = tvdbContextReady.await()
            val result = if (selection == null) metaRepository.getProviderMeta(type = contentType, id = metaId)
                .first { it !is NetworkResult.Loading } else metaRepository.getPlaybackMeta(playbackProfileId, contentType, metaId, selection)
                    ?.let { NetworkResult.Success(it) } ?: return@launch

            if (result !is NetworkResult.Success) return@launch

            val meta = result.data
            playbackMetaVideos = meta.videos
            if (!requiresMetadataLookup) return@launch
            val metaGenres = meta.genres.takeIf { it.isNotEmpty() }
                ?.joinToString(" • ") { localizedGenreLabel(context, it) }
            val metaYear = meta.releaseInfo
                ?.substringBefore("-")
                ?.takeIf { it.isNotBlank() }
            val metaRuntime = extractRuntimeMinutes(meta)

            _uiState.update { state ->
                val posterValue = state.poster ?: meta.poster
                val backdropValue = state.backdrop ?: meta.backdropUrl
                val logoValue = state.logo ?: meta.logo
                val genresValue = state.genres?.takeIf { it.isNotBlank() } ?: metaGenres
                val yearValue = state.year?.takeIf { it.isNotBlank() } ?: metaYear
                val runtimeValue = state.runtime ?: metaRuntime
                if (state.poster == posterValue &&
                    state.backdrop == backdropValue &&
                    state.logo == logoValue &&
                    state.genres == genresValue &&
                    state.year == yearValue &&
                    state.runtime == runtimeValue
                ) {
                    state
                } else {
                    state.copy(
                        poster = posterValue,
                        backdrop = backdropValue,
                        logo = logoValue,
                        genres = genresValue,
                        year = yearValue,
                        runtime = runtimeValue
                    )
                }
            }
        }
    }

    private fun extractRuntimeMinutes(meta: Meta): Int? {
        if (season != null && episode != null) {
            return meta.videos.firstOrNull { it.season == season && it.episode == episode }?.runtime
        }
        return parseRuntimeMinutes(meta.runtime)
    }

    private fun filterByAddon(addonName: String?) {
        streamFilterExpandJob?.cancel()
        updateUiStateIfChanged { state ->
            if (state.selectedAddonFilter == addonName) {
                return@updateUiStateIfChanged state
            }
            val fullFiltered = groupStreamsByProvider(if (addonName == null) {
                state.allStreams
            } else {
                state.allStreams.filter { it.addonName == addonName }
            })
            streamFilterFullList = fullFiltered
            val paginatedStreams = if (fullFiltered.size > STREAM_FILTER_PAGE_SIZE) {
                fullFiltered.subList(0, STREAM_FILTER_PAGE_SIZE)
            } else {
                fullFiltered
            }
            state.copy(
                selectedAddonFilter = addonName,
                filteredStreams = paginatedStreams
            )
        }
    }

    fun expandFilteredStreamsIfNeeded() {
        val current = _uiState.value.filteredStreams
        val full = streamFilterFullList
        if (current.size >= full.size) return
        val nextEnd = (current.size + STREAM_FILTER_PAGE_SIZE).coerceAtMost(full.size)
        updateUiStateIfChanged {
            it.copy(filteredStreams = full.subList(0, nextEnd))
        }
    }

    suspend fun resolveStreamForPlayback(stream: Stream, saveLastLink: Boolean = true): StreamPlaybackInfo? {
        if (pin != null && !pin.matchesCandidate(stream)) return null
        usenetSelectionStarted = true
        if (stream.usenet == null) UsenetPlayback.cancelPreparation(usenetPrefetchOwner)
        if (saveLastLink && playerSettingsDataStore.playerSettings.first().streamAutoPlayFallbackActive) {
            return resolveAutoPlayStreamForPlayback(stream)
        }
        return resolveForPlayback(stream, saveLastLink) { failure ->
            showDirectDebridPlaybackError(failure.message, failure.refreshStreams)
        }
    }

    /**
     * Resolves [stream] for playback. A debrid result that cannot be played goes to [onDebridFailure]
     * instead of being shown, so the auto-play fallback can try another source before showing it.
     */
    private suspend fun resolveForPlayback(
        stream: Stream,
        saveLastLink: Boolean,
        onDebridFailure: (DebridResolveFailure) -> Unit
    ): StreamPlaybackInfo? {
        pendingUsenetPlayback.release()
        usenetPrepareJob?.let { previous ->
            previous.cancel()
            usenetPrepareJob = null
            updateUiStateIfChanged { it.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null) }
        }
        stream.serverTarget?.let { target -> return prepareServerStream(stream, target) }
        if (stream.usenet != null) {
            val preparing = kotlin.coroutines.coroutineContext[Job]
            usenetPrepareJob = preparing
            updateUiStateIfChanged { it.copy(showDirectAutoPlayOverlay = true,
                directAutoPlayMessage = context.getString(R.string.usenet_opening), playbackErrorMessage = null) }
            return try {
                val resolved = UsenetPlayback.resolve(stream, videoId, season, episode, context, expectedQueueFile = pin?.manifestFile)
                pendingUsenetPlayback.replace(requireNotNull(resolved.url))
                updateUiStateIfChanged { it.copy(showDirectAutoPlayOverlay = it.isDirectAutoPlayFlow, directAutoPlayMessage = null) }
                getStreamForPlayback(resolved, saveLastLink)
            } catch (error: UsenetFailure) {
                onDebridFailure(DebridResolveFailure(error.message.orEmpty(), refreshStreams = false))
                null
            } finally {
                if (usenetPrepareJob === preparing) {
                    usenetPrepareJob = null
                    if (preparing?.isCancelled == true) updateUiStateIfChanged {
                        it.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null)
                    }
                }
            }
        }
        if (stream.youTubeIdToResolve() != null) {
            return resolveYouTubeStreamForPlayback(stream)
        }
        if (!directDebridResolver.shouldResolveToPlayableStream(stream)) {
            Log.d(TAG, "resolveStreamForPlayback: no debrid resolve needed, using direct URL")
            return getStreamForPlayback(stream, saveLastLink)
        }

        Log.d(TAG, "resolveStreamForPlayback: starting debrid resolve for stream=${stream.name} addon=${stream.addonName}")
        val resolveStartMs = System.currentTimeMillis()

        val showLoadingStatus = playerSettingsDataStore.playerSettings.first().showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                directAutoPlayMessage = if (showLoadingStatus) {
                    context.getString(R.string.debrid_resolving_stream)
                } else {
                    null
                },
                playbackErrorMessage = null
            )
        }

        val basePlaybackInfo = getStreamForPlayback(stream)
        val result = directDebridResolver.resolve(stream, season, episode)
        val resolveMs = System.currentTimeMillis() - resolveStartMs
        Log.d(TAG, "resolveStreamForPlayback: debrid resolve completed in ${resolveMs}ms result=${result::class.simpleName}")

        return when (result) {
            is DirectDebridResolveResult.Success -> {
                releaseDebridResolveOverlay()
                cancelStreamsLoad()
                val resolved = basePlaybackInfo.copy(
                    url = result.url,
                    isExternal = false,
                    isTorrent = false,
                    headers = null,
                    filename = result.filename ?: basePlaybackInfo.filename,
                    videoSize = result.videoSize ?: basePlaybackInfo.videoSize
                )
                StreamSidecarSubtitles.set(result.url, stream.subtitles)
                // Save resolved URL to cache for reuse last link
                if (!result.url.isNullOrBlank()) {
                    pendingCacheSaveJob = viewModelScope.launch {
                        saveLastLink { cacheKey ->
                            streamLinkCacheDataStore.save(
                            contentKey = cacheKey,
                            url = result.url,
                            streamName = resolved.streamName,
                            headers = null,
                            filename = resolved.filename,
                            videoHash = resolved.videoHash,
                            videoSize = resolved.videoSize,
                            infoHash = resolved.infoHash,
                            fileIdx = resolved.fileIdx,
                            bingeGroup = resolved.bingeGroup,
                            contentLanguage = contentLanguage,
                            year = year,
                            addonName = resolved.addonName,
                            addonLogo = resolved.addonLogo,
                            streamDescription = resolved.streamDescription
                        )
                        }
                    }
                }
                resolved
            }
            DirectDebridResolveResult.MissingApiKey -> {
                onDebridFailure(DebridResolveFailure(context.getString(R.string.debrid_missing_api_key), refreshStreams = false))
                null
            }
            DirectDebridResolveResult.NotCached -> {
                onDebridFailure(DebridResolveFailure(context.getString(R.string.debrid_not_cached), refreshStreams = false))
                null
            }
            DirectDebridResolveResult.Stale -> {
                onDebridFailure(DebridResolveFailure(context.getString(R.string.debrid_stale_stream), refreshStreams = true))
                null
            }
            DirectDebridResolveResult.Error -> {
                onDebridFailure(DebridResolveFailure(context.getString(R.string.debrid_resolution_failed), refreshStreams = false))
                null
            }
        }
    }

    /**
     * Resolves the stream auto source selection picked, falling back past a debrid result that
     * cannot be played.
     *
     * An expired result, one no longer cached or a failed resolve used to end the auto-play here and
     * show the list. With falling back to the next matching source on, the next stream the selection
     * would pick is resolved instead, up to the configured number of further sources, the way the
     * player falls back when a source fails to start. Only the last failure is shown. The sources
     * tried here are handed to the player, so its own fallback skips them and the count covers both.
     */
    suspend fun resolveAutoPlayStreamForPlayback(stream: Stream): StreamPlaybackInfo? {
        if (pin != null) {
            if (!pin.matchesCandidate(stream)) return null
            return resolveForPlayback(stream, saveLastLink = false) { failQueueLaunch() }.also {
                if (it == null) failQueueLaunch()
            }
        }
        val settings = playerSettingsDataStore.playerSettings.first()
        if (!settings.streamAutoPlayFallbackActive) return resolveStreamForPlayback(stream)
        val run = resolveWithSourceFallback<StreamPlaybackInfo, DebridResolveFailure>(
            first = stream,
            maxSources = settings.streamAutoPlayFallbackMaxSources,
            resolve = { candidate ->
                var failure: DebridResolveFailure? = null
                val playbackInfo = resolveForPlayback(candidate, saveLastLink = true) { failure = it }
                when {
                    playbackInfo != null -> AutoPlayResolveAttempt.Resolved(playbackInfo)
                    // A failure other than a debrid one was already shown where it happened.
                    else -> (failure ?: _uiState.value.playbackErrorMessage?.let { DebridResolveFailure(it, false) })
                        ?.let { AutoPlayResolveAttempt.Failed(it) } ?: AutoPlayResolveAttempt.Ended
                }
            },
            nextCandidate = { failed, triedKeys ->
                nextSourceFallbackCandidate(
                    streams = _uiState.value.allStreams,
                    settings = settings,
                    installedAddonNames = autoPlayInstalledAddonNames,
                    triedKeys = triedKeys,
                    failedAddonName = failed.addonName,
                    failedInfoHash = failed.getEffectiveInfoHash(),
                    failedKey = failed.sourceFallbackKey()
                )?.also { next ->
                    Log.i(
                        TAG,
                        "Auto-selected source from ${failed.addonName} could not be resolved, " +
                            "falling back to ${next.name ?: next.addonName} from ${next.addonName}"
                    )
                }
            }
        )
        val playbackInfo = run.resolved
        if (playbackInfo == null) {
            run.failure?.let { failure -> showDirectDebridPlaybackError(failure.message, failure.refreshStreams) }
            return null
        }
        // A source that needs no debrid resolve does not take down what a failed one showed.
        if (run.attempts > 0) releaseDebridResolveOverlay()
        SourceFallbackHandoff.set(
            url = playbackUrlFor(playbackInfo),
            triedSources = SourceFallbackHandoff.TriedSources(keys = run.triedKeys, attempts = run.attempts)
        )
        return playbackInfo
    }

    private suspend fun prepareServerStream(stream: Stream, target: ServerPlaybackTarget): StreamPlaybackInfo? {
        val session = try {
            serverPlayback.prepare(target)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            updateUiStateIfChanged {
                it.copy(
                    showDirectAutoPlayOverlay = false,
                    directAutoPlayMessage = null,
                    playbackErrorMessage = context.getString(error.serverPlaybackMessageRes())
                )
            }
            return null
        }
        val playbackInfo = getStreamForPlayback(stream).copy(
            url = session.url,
            headers = session.headers.takeIf { it.isNotEmpty() },
            isServerStream = true
        )
        StreamSidecarSubtitles.set(session.url, session.subtitles + stream.subtitles)
        return playbackInfo
    }

    private suspend fun resolveYouTubeStreamForPlayback(stream: Stream): StreamPlaybackInfo? {
        Log.d(TAG, "resolveStreamForPlayback: resolving YouTube stream=${stream.name} addon=${stream.addonName}")
        val showLoadingStatus = playerSettingsDataStore.playerSettings.first().showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                directAutoPlayMessage = if (showLoadingStatus) {
                    context.getString(R.string.youtube_resolving_stream)
                } else {
                    null
                },
                playbackErrorMessage = null
            )
        }

        val resolved = youTubeStreamResolver.resolve(stream)
        if (resolved == null) {
            showDirectDebridPlaybackError(context.getString(R.string.youtube_resolution_failed), refreshStreams = false)
            return null
        }
        if (!_uiState.value.isDirectAutoPlayFlow) {
            updateUiStateIfChanged {
                it.copy(
                    showDirectAutoPlayOverlay = false,
                    directAutoPlayMessage = null
                )
            }
        } else {
            updateUiStateIfChanged {
                it.copy(directAutoPlayMessage = null)
            }
        }
        // The resolved URL stops working after a few hours, so it isn't kept for reusing the last link.
        return getStreamForPlayback(resolved, saveLastLink = false)
    }

    fun onPlaybackErrorShown() {
        updateUiStateIfChanged { it.copy(playbackErrorMessage = null) }
    }

    fun rememberPlayedPlugin(bingeGroup: String?) {
        pluginManager.recordPluginProviderPlay(bingeGroup)
    }

    fun releasePendingUsenetPlayback() = pendingUsenetPlayback.release()

    /** The mobile transfer service owns the prepared local session until its file copy finishes. */
    fun handoffToDownload(url: String?) = pendingUsenetPlayback.handoff(url)

    private fun queueAllows(info: StreamPlaybackInfo): Boolean {
        val ticket = queueTicket ?: return true
        val q = playbackQueue?.state?.value?.takeIf { it.owner == queueOwner }?.queue
        val pending = q?.pending?.takeIf { it.token == ticket && !it.failed }
        val expected = pending?.selection ?: pending?.action?.media
        val actual = com.nuvio.tv.core.playbackqueue.catalogQueueMedia(info.contentType, info.contentId, info.videoId ?: info.contentId,
            info.contentName ?: info.title, info.season, info.episode, info.episodeTitle, info.tvdbContextJson)
        if (expected != null && actual != null && expected.sameSelection(actual)) return true
        pendingUsenetPlayback.release()
        failQueueLaunch()
        return false
    }

    suspend fun onInternalPlayerLaunching(info: StreamPlaybackInfo, resumePercent: Double): Boolean {
        if (!queueAllows(info)) return false
        buildScrobbleItem(info)?.let { trackingScrobbleCoordinator.preparePlayback(it, resumePercent) }
        pendingUsenetPlayback.handoff(info.url)
        streamRepository.setLocalPluginSearchPaused(true)
        updateUiStateIfChanged {
            it.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null)
        }
        return true
    }

    /**
     * Returns true if an external player is currently active (launched but not yet returned).
     * Used to keep the overlay visible while external player is on screen.
     */
    fun isExternalPlayerActive(): Boolean = externalPlaybackTracker.isTracking

    fun isExternalPlayerAutoLaunch(): Boolean = externalPlaybackTracker.isAutoLaunch

    /** True when this screen was reached by an auto-next that the user has since aborted, so its
     *  pending auto-launch should be skipped (fall back to the source list). */
    fun isAutoNextContinuationAborted(): Boolean = externalPlaybackTracker.isAutoNextContinuationAborted()

    fun consumeAbortedAutoNextContinuation() = externalPlaybackTracker.consumeAbortedAutoNextContinuation()

    /** Release the MainActivity auto-next loader once this Stream screen has settled. Hides the
     *  overlay only; it must not abort the chain, or a fast settle would suppress the next advance. */
    fun dismissExternalAutoNextOverlay(forceRelease: Boolean = false) {
        externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = forceRelease)
    }

    /** Set to true when external player is launched, reset on stop. */
    private var externalPlayerLaunched = false
    private var externalPlayerLaunchTimeMs = 0L

    // Foreground gate for the stuck-loader timeout; healthy external playback
    // backgrounds us (ON_STOP). True at init since the screen starts visible.
    private val hostInForeground = MutableStateFlow(true)
    private val usenetPrefetchOwner = Any()
    private var usenetSelectionStarted = false

    init {
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(_uiState, hostInForeground) { state, visible ->
                if (visible) state.allStreams.firstOrNull { it.usenet != null && !it.isNzbIndex } else null
            }.distinctUntilChanged().collectLatest { first ->
                if (first == null) UsenetPlayback.cancelPreparation(usenetPrefetchOwner)
                else if (!usenetSelectionStarted) UsenetPlayback.prepare(usenetPrefetchOwner, first, videoId, season, episode)
            }
        }
    }

    fun onHostStopped() {
        UsenetPlayback.cancelPreparation(usenetPrefetchOwner)
        hostInForeground.value = false
    }
    private var externalOverlayHideJob: kotlinx.coroutines.Job? = null

    fun stopExternalPlayerTracking() {
        if (!externalPlayerLaunched) return
        // Ignore if called during subtitle fetch (MAX_VALUE) or within 500ms of
        // actual player launch — this is a spurious ON_RESUME from DisposableEffect
        // registration, not a real return from external player.
        if (externalPlayerLaunchTimeMs == Long.MAX_VALUE) return
        if (System.currentTimeMillis() - externalPlayerLaunchTimeMs < 500L) return
        externalPlayerLaunched = false
        pendingUsenetPlayback.externalPlayerReturned()
        externalPlayerLaunchTimeMs = 0L
        if (isTorrentStreamStarted) {
            torrentService.stopStream()
            isTorrentStreamStarted = false
        }
        if (com.nuvio.tv.core.player.ZidooPlayerMonitor.isZidooDevice()) {
            externalPlaybackTracker.dismissOverlayOnly()
        } else {
            externalPlaybackTracker.stopTracking()
        }
        streamRepository.setLocalPluginSearchPaused(false)
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = false,
                directAutoPlayMessage = null,
                directAutoPlayProgress = null
            )
        }
        // Secondary cover. The primary flash fix is the tracker's auto-next loader (raised in
        // MainActivity.onStart on return); this just keeps the stream-screen loader up ~0.7s so
        // the episode list can't paint underneath during the handoff. On auto-next, navigation
        // replaces this screen first; on a plain exit the cover lingers ~0.7s then the list shows.
        externalOverlayHideJob?.cancel()
        externalOverlayHideJob = viewModelScope.launch {
            kotlinx.coroutines.delay(700L)
            updateUiStateIfChanged { it.copy(externalPlayerOverlayVisible = false) }
        }
    }

    /** Takes down what the debrid resolve put on screen, keeping the direct auto-play cover itself. */
    private fun releaseDebridResolveOverlay() {
        if (!_uiState.value.isDirectAutoPlayFlow) {
            updateUiStateIfChanged {
                it.copy(
                    showDirectAutoPlayOverlay = false,
                    directAutoPlayMessage = null
                )
            }
        } else {
            updateUiStateIfChanged {
                it.copy(directAutoPlayMessage = null)
            }
        }
    }

    private fun showDirectDebridPlaybackError(message: String, refreshStreams: Boolean) {
        directAutoPlayFlowEnabledForSession = false
        updateUiStateIfChanged {
            it.copy(
                isDirectAutoPlayFlow = false,
                showDirectAutoPlayOverlay = false,
                directAutoPlayMessage = null,
                autoPlayStream = null,
                playbackErrorMessage = message
            )
        }
        if (refreshStreams) {
            loadStreams(forceRefresh = true)
        }
    }

    /**
     * Gets the selected stream for playback
     */
    private fun sourceInfo(stream: Stream) = StreamPlaybackInfo(
            url = stream.getStreamUrl(),
            title = _uiState.value.title,
            streamName = stream.name ?: stream.addonName,
            year = year,
            isExternal = stream.isExternal(),
            sourceAppPackage = stream.sourceAppPackage,
            isTorrent = stream.isTorrent(),
            infoHash = stream.getEffectiveInfoHash(),
            ytId = stream.ytId,
            headers = stream.behaviorHints?.proxyHeaders?.request,
            contentId = contentId ?: videoId.substringBefore(":"),  // Use explicit contentId or extract from videoId
            contentType = contentType,
            contentName = contentName ?: title,
            poster = poster,
            backdrop = backdrop,
            logo = logo,
            videoId = videoId,
            season = season,
            episode = episode,
            episodeTitle = episodeName,
            bingeGroup = stream.behaviorHints?.bingeGroup,
            profileId = playbackProfileId,
            filename = stream.behaviorHints?.filename,
            videoHash = stream.behaviorHints?.videoHash,
            videoSize = stream.behaviorHints?.videoSize,
            addonName = stream.addonName,
            addonLogo = stream.addonLogo,
            streamDescription = stream.description,
            fileIdx = stream.getEffectiveFileIdx(),
            sources = stream.sources,
            contentLanguage = contentLanguage,
            audioDelayMs = stream.behaviorHints?.audioDelayMs,
            audioDelayLanguage = stream.behaviorHints?.audioDelayLanguage,
            clearKeys = stream.behaviorHints?.clearKeys,
            streamType = stream.declaredType
        )

    fun getStreamForPlayback(stream: Stream, saveLastLink: Boolean = true): StreamPlaybackInfo {
        cancelStreamsLoad()
        val playbackInfo = sourceInfo(stream)
        StreamSidecarSubtitles.set(playbackUrlFor(playbackInfo), stream.subtitles)

        val url = playbackInfo.url
        if (saveLastLink && !url.isNullOrBlank() && !playbackInfo.isExternal) {
            pendingCacheSaveJob = viewModelScope.launch {
                saveLastLink { cacheKey ->
                    streamLinkCacheDataStore.save(
                        contentKey = cacheKey,
                        url = url,
                        streamName = playbackInfo.streamName,
                        headers = playbackInfo.headers,
                        filename = playbackInfo.filename,
                        videoHash = playbackInfo.videoHash,
                        videoSize = playbackInfo.videoSize,
                        infoHash = playbackInfo.infoHash,
                        fileIdx = playbackInfo.fileIdx,
                        bingeGroup = playbackInfo.bingeGroup,
                        contentLanguage = contentLanguage,
                        year = year,
                        audioDelayMs = playbackInfo.audioDelayMs,
                        audioDelayLanguage = playbackInfo.audioDelayLanguage,
                        clearKeys = playbackInfo.clearKeys,
                        addonName = playbackInfo.addonName,
                        addonLogo = playbackInfo.addonLogo,
                        streamDescription = playbackInfo.streamDescription
                    )
                }
            }
        }
        return playbackInfo
    }

    suspend fun awaitStreamLinkCacheSave() {
        pendingCacheSaveJob?.join()
    }

    private suspend fun persistBingeGroupForPlayback(playbackInfo: StreamPlaybackInfo) {
        val cid = playbackInfo.contentId?.takeIf { it.isNotBlank() } ?: return
        bingeGroupCacheDataStore.replace(cid, playbackInfo.bingeGroup, playbackInfo.filename, playbackInfo.infoHash)
    }

    fun persistBingeGroupForStream(stream: Stream) {
        val cid = contentId?.takeIf { it.isNotBlank() } ?: return
        val bg = stream.behaviorHints?.bingeGroup
        val fn = stream.behaviorHints?.filename
        val ih = stream.infoHash
        viewModelScope.launch {
            bingeGroupCacheDataStore.replace(cid, bg, fn, ih)
        }
    }

    override fun onCleared() {
        UsenetPlayback.cancelPreparation(usenetPrefetchOwner)
        super.onCleared()
        usenetPrepareJob?.cancel()
        pendingUsenetPlayback.release()
        if (isTorrentStreamStarted && !externalPlaybackTracker.isOwningTorrentStream) {
            torrentService.stopStream()
            isTorrentStreamStarted = false
        }
        externalOverlayHideJob?.cancel()
        streamLoadScope?.cancel()
        streamLoadScope = null
        streamLoadJob = null
        sourceChipErrorDismissJob?.cancel()
    }

    /**
     * Get the resume position (in ms) for the given playback info.
     * Returns 0 if no progress is saved.
     */
    suspend fun getResumePositionMs(playbackInfo: StreamPlaybackInfo): Long {
        val contentId = playbackInfo.contentId ?: return 0L
        val context = com.nuvio.tv.domain.model.TvdbPlaybackContext.decode(playbackInfo.tvdbContextJson)
        val progress = if (context != null) watchProgressRepository.getEpisodeProgress(contentId, context, playbackInfo.profileId)
        else if (playbackInfo.season != null && playbackInfo.episode != null) {
            watchProgressRepository.getProviderEpisodeProgress(
                contentId,
                playbackInfo.season,
                playbackInfo.episode,
                playbackInfo.profileId
            )
        } else {
            watchProgressRepository.getProgress(contentId, playbackInfo.profileId)
        }
        val wp = progress.first() ?: return 0L
        // Don't resume if completed
        if (wp.isCompleted()) return 0L
        return if (context == null) wp.position else wp.resolveResumePosition(wp.duration)
    }

    /**
     * Launch external player via the centralized [ExternalPlaybackTracker].
     * Handles metadata, keep-alive service, Zidoo polling, and ActivityResult - all
     * independently of composable lifecycle.
     *
     * If "Forward subtitles to external player" is enabled, fetches subtitles in
     * preferred language before launching (with overlay feedback).
     */
    suspend fun launchExternalPlayer(
        playbackInfo: StreamPlaybackInfo,
        url: String,
        resumePositionMs: Long = 0L,
        startFromBeginning: Boolean = false,
        autoLaunch: Boolean = false,
        context: android.content.Context
    ) {
        val playbackInfo = attachTvdbContext(playbackInfo)
        if (!queueAllows(playbackInfo)) return
        streamRepository.setLocalPluginSearchPaused(true)
        externalOverlayHideJob?.cancel()
        // Preserve the current message; blanking it made the card's Crossfade flash
        // empty before the subtitle/skip fetch set the next one.
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                externalPlayerOverlayVisible = true
            )
        }

        // Persist only the stream that actually launches. A missing group clears stale reuse state.
        persistBingeGroupForPlayback(playbackInfo)

        var playUrl = url
        if (playbackInfo.isTorrent || url.startsWith("torrent:")) {
            val torrentSettingsData = torrentSettings.settings.first()
            val statsHidden = torrentSettingsData.hideTorrentStats

            updateUiStateIfChanged {
                it.copy(
                    directAutoPlayMessage = context.getString(R.string.player_torrent_starting_engine),
                    directAutoPlayProgress = null
                )
            }
            
            val fileLimit = playbackInfo.videoSize ?: Long.MAX_VALUE
            val preloadTarget = minOf(5_242_880L, fileLimit)

            val preloadCompleted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val statsJob = viewModelScope.launch {
                torrentService.state.collectLatest { torrentState ->
                    when (torrentState) {
                        is TorrentState.Idle -> { /* No-op */ }
                        is TorrentState.Connecting -> {
                            updateUiStateIfChanged {
                                it.copy(
                                    directAutoPlayMessage = context.getString(R.string.player_torrent_connecting_peers),
                                    directAutoPlayProgress = null
                                )
                            }
                        }
                        is TorrentState.Streaming -> {
                            val message = if (statsHidden) {
                                null
                            } else {
                                val speed = formatSpeed(context, torrentState.downloadSpeed)
                                val peerInfo = context.getString(R.string.player_torrent_peer_info, torrentState.seeds, torrentState.peers)
                                val mbLoaded = formatMB(context, torrentState.loadedBytes)
                                context.getString(R.string.player_torrent_loading_status, mbLoaded, peerInfo, speed)
                            }

                            val progress = (torrentState.deliveredBytes.toFloat() / preloadTarget).coerceIn(0f, 1f)

                            updateUiStateIfChanged {
                                it.copy(
                                    directAutoPlayMessage = message,
                                    directAutoPlayProgress = progress
                                )
                            }

                            if (torrentState.deliveredBytes >= preloadTarget) {
                                preloadCompleted.complete(Unit)
                            }
                        }
                        is TorrentState.Error -> {
                            preloadCompleted.completeExceptionally(Exception(torrentState.message))
                        }
                    }
                }
            }

            var call: okhttp3.Call? = null
            var fetchJob: kotlinx.coroutines.Job? = null
            var keepStreamForPlayer = false
            try {
                val trackers = playbackInfo.sources
                    ?.filter { it.startsWith("tracker:") }
                    ?.map { it.removePrefix("tracker:") }
                    ?: emptyList()
                val localUrl = torrentService.startStream(
                    infoHash = playbackInfo.infoHash ?: "",
                    fileIdx = playbackInfo.fileIdx,
                    filename = playbackInfo.filename,
                    trackers = trackers
                )
                playUrl = localUrl
                isTorrentStreamStarted = true

                val client = okhttp3.OkHttpClient.Builder()
                    .dns(com.nuvio.tv.core.network.IPv4FirstDns())
                    .socketFactory(com.nuvio.tv.core.network.NoDelaySocketFactory)
                    .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                val request = okhttp3.Request.Builder()
                    .url(localUrl)
                    .build()
                val activeCall = client.newCall(request)
                call = activeCall

                fetchJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        activeCall.execute().use { response ->
                            if (response.isSuccessful) {
                                val byteStream = response.body?.byteStream()
                                val buffer = ByteArray(16384)
                                while (this@launch.isActive) {
                                    val read = byteStream?.read(buffer) ?: -1
                                    if (read == -1) break
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.d(TAG, "Preload background HTTP request cancelled or failed: ${e.message}")
                    }
                }

                val preloaded = kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                    preloadCompleted.await()
                    true
                } ?: false

                if (!preloaded) {
                    throw Exception(context.getString(R.string.torrent_error_start_timeout, 60))
                }
                keepStreamForPlayer = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start torrent stream for external player", e)
                updateUiStateIfChanged {
                    it.copy(
                        showDirectAutoPlayOverlay = false,
                        externalPlayerOverlayVisible = false,
                        directAutoPlayMessage = null,
                        directAutoPlayProgress = null,
                        playbackErrorMessage = context.getString(
                            R.string.player_error_failed_start_torrent,
                            e.message ?: context.getString(R.string.error_unknown)
                        )
                    )
                }
                externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                streamRepository.setLocalPluginSearchPaused(false)
                return
            } finally {
                call?.cancel()
                fetchJob?.cancel()
                statsJob.cancel()
                if (!keepStreamForPlayer && isTorrentStreamStarted) {
                    torrentService.stopStream()
                    isTorrentStreamStarted = false
                }
            }
        }

        externalPlayerLaunched = true
        // Block stopExternalPlayerTracking during subtitle fetch and player launch.
        // Will be set to real timestamp right before the player intent is sent.
        externalPlayerLaunchTimeMs = Long.MAX_VALUE

        val contentId = playbackInfo.contentId ?: videoId.substringBefore(":")
        val metadata = com.nuvio.tv.core.player.ExternalPlaybackMetadata(
            contentId = contentId,
            contentType = playbackInfo.contentType ?: "movie",
            contentName = playbackInfo.contentName ?: playbackInfo.title,
            poster = playbackInfo.poster,
            backdrop = playbackInfo.backdrop,
            logo = playbackInfo.logo,
            videoId = playbackInfo.videoId ?: contentId,
            season = playbackInfo.season,
            episode = playbackInfo.episode,
            episodeTitle = playbackInfo.episodeTitle,
            year = playbackInfo.year,
            profileId = playbackInfo.profileId,
            tvdbContextJson = playbackInfo.tvdbContextJson,
            queueTicket = queueTicket
        )

        var launched = false
        try {
            val settings = playerSettingsDataStore.playerSettings.first()
            val subtitleInputs = if (settings.externalPlayerForwardSubtitles) {
                fetchSubtitlesForExternalPlayer(metadata, playbackInfo, settings)
            } else {
                null
            }
            if (settings.externalPlayerSendSkipSegments) {
                updateUiStateIfChanged {
                    it.copy(
                        directAutoPlayMessage = if (settings.showPlayerLoadingStatus) {
                            context.getString(R.string.external_player_loading_skip_segments)
                        } else {
                            null
                        },
                        directAutoPlayProgress = null
                    )
                }
            }

            // Set timestamp right before actual launch so the 500ms guard
            // protects against spurious ON_RESUME after the player intent is sent.
            externalPlayerLaunchTimeMs = System.currentTimeMillis()

            launched = externalPlaybackTracker.launchPlayer(
                metadata = metadata,
                url = playUrl,
                title = metadata.buildPlayerTitle(),
                headers = playbackInfo.headers,
                resumePositionMs = resumePositionMs,
                startFromBeginning = startFromBeginning,
                subtitles = subtitleInputs,
                autoLaunch = autoLaunch,
                nextEpisodeSnapshot = playbackMetaVideos?.let { videos ->
                    externalPlaybackTracker.resolveNextEpisodeSnapshot(metadata, videos)
                },
                ownsTorrentStream = isTorrentStreamStarted,
                context = context
            )
            if (launched) {
                pendingUsenetPlayback.handoffExternal(url)
                rememberPlayedPlugin(playbackInfo.bingeGroup)
            }
        } finally {
            if (!launched) {
                pendingUsenetPlayback.release(url)
                abortExternalHandoff()
            }
        }
    }

    private fun abortExternalHandoff() {
        if (externalPlaybackTracker.isOwningTorrentStream) return
        streamRepository.setLocalPluginSearchPaused(false)
        externalPlayerLaunched = false
        pendingUsenetPlayback.externalPlayerReturned()
        externalPlayerLaunchTimeMs = 0L
        if (isTorrentStreamStarted) {
            torrentService.stopStream()
            isTorrentStreamStarted = false
        }
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = false,
                externalPlayerOverlayVisible = false,
                directAutoPlayMessage = null,
                directAutoPlayProgress = null
            )
        }
    }

    /**
     * Fetch subtitles in preferred language for external player.
     * Shows "Loading subtitles..." on overlay during fetch.
     * Returns null on failure (player launches without subtitles).
     */
    private suspend fun fetchSubtitlesForExternalPlayer(
        metadata: com.nuvio.tv.core.player.ExternalPlaybackMetadata,
        playbackInfo: StreamPlaybackInfo,
        settings: PlayerSettings
    ): List<com.nuvio.tv.core.player.SubtitleInput>? {
        val preferred = settings.subtitleStyle.preferredLanguage.trim().lowercase()
        if (preferred == "none") return null

        val preferredLanguages = listOfNotNull(
            preferred,
            settings.subtitleStyle.secondaryPreferredLanguage?.trim()?.lowercase()
                ?.takeIf { it != "none" && it.isNotBlank() }
        ).distinct()

        if (preferredLanguages.isEmpty()) return null

        val showLoadingStatus = settings.showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                directAutoPlayMessage = if (showLoadingStatus) {
                    context.getString(R.string.subtitle_loading_addon)
                } else {
                    null
                }
            )
        }

        return try {
            val addonSubtitles = subtitleRepository.getSubtitles(
                type = metadata.contentType,
                id = metadata.contentId,
                videoId = metadata.videoId,
                videoHash = playbackInfo.videoHash,
                videoSize = playbackInfo.videoSize,
                filename = playbackInfo.filename,
                onProgress = { completed, total, addonName ->
                    val msg = if (completed == 0) {
                        context.getString(R.string.player_loading_subtitles_from, total)
                    } else if (addonName != null) {
                        context.getString(R.string.player_loading_subtitles_addon, addonName, completed, total)
                    } else {
                        context.getString(R.string.player_loading_subtitles_progress, completed, total)
                    }
                    if (showLoadingStatus) {
                        updateUiStateIfChanged { it.copy(directAutoPlayMessage = msg) }
                    }
                }
            )
            val allSubtitles = (
                StreamSidecarSubtitles.forUrl(playbackUrlFor(playbackInfo).orEmpty()) + addonSubtitles
            ).distinctBy { "${it.id}|${it.url}" }

            // Filter to preferred languages only
            val filtered = allSubtitles.filter { subtitle ->
                preferredLanguages.any { lang ->
                    com.nuvio.tv.ui.screens.player.PlayerSubtitleUtils.matchesLanguageCode(
                        subtitle.lang, lang
                    )
                }
            }

            if (filtered.isEmpty()) {
                Log.d(TAG, "No subtitles found for preferred languages: $preferredLanguages")
                null
            } else {
                Log.d(TAG, "Found ${filtered.size} subtitles for external player, downloading to cache...")
                val inputs = filtered.map { subtitle ->
                    com.nuvio.tv.core.player.SubtitleInput(
                        url = subtitle.url,
                        name = "${subtitle.getDisplayLanguage()} - ${subtitle.addonName}",
                        lang = subtitle.lang
                    )
                }
                // Download subtitle files to local cache and convert to content:// URIs
                subtitleFileCache.cacheSubtitles(
                    inputs,
                    episode?.let { com.nuvio.tv.core.player.SubtitleEpisode(season = season, episode = it) },
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch subtitles for external player", e)
            null
        }
    }

    private fun buildScrobbleItem(playbackInfo: StreamPlaybackInfo): TrackingMediaReference? {
        val rawContentId = playbackInfo.contentId ?: return null
        val reference = buildTrackingMediaReference(
            contentType = playbackInfo.contentType ?: "movie",
            parentMetaId = rawContentId,
            videoId = playbackInfo.videoId,
            title = playbackInfo.contentName ?: playbackInfo.title,
            releaseInfo = playbackInfo.year,
            seasonNumber = playbackInfo.season,
            episodeNumber = playbackInfo.episode,
            episodeTitle = playbackInfo.episodeTitle
        )
        return reference.copy(catalog = reference.catalog?.copy(tvdbContext = com.nuvio.tv.domain.model.TvdbPlaybackContext.decode(playbackInfo.tvdbContextJson), providerDefault = playbackInfo.tvdbContextJson == "provider")).takeIf { media ->
            media.hasResolvableIdentity &&
                (media.kind == TrackingMediaKind.MOVIE ||
                    media.kind == TrackingMediaKind.ANIME ||
                    media.episode != null)
        }
    }

}

internal data class PreparedStreamEmission(val groups: List<AddonStreams>, val streams: List<Stream>, val selection: Stream?)

internal fun StreamScreenUiState.withManualSourceOrder(
    order: List<String>,
    preferred: Set<String>,
    saveFullFilter: (List<Stream>) -> Unit
): StreamScreenUiState {
    val groups = StreamAutoPlaySelector.orderAddonStreams(addonStreams, order, preferred)
    val chips = orderedSourceChips(sourceChips, order)
    if (groups == addonStreams) return copy(sourceChips = chips)
    val streams = groups.flatMap { it.streams }
    val filtered = groupStreamsByProvider(
        selectedAddonFilter?.let { name -> streams.filter { it.addonName == name } } ?: streams
    )
    saveFullFilter(filtered)
    return copy(
        addonStreams = groups,
        availableAddons = groups.map { it.addonName },
        sourceChips = chips,
        allStreams = streams,
        filteredStreams = filtered.subList(0, filteredStreams.size.coerceAtMost(filtered.size))
    )
}

internal fun prepareStreamEmission(
    incoming: List<AddonStreams>, installedOrder: List<String>, preferredNames: Set<String>,
    previous: List<Stream>, select: ((List<Stream>) -> Stream?)?
): PreparedStreamEmission {
    val ordered = StreamAutoPlaySelector.orderAddonStreams(incoming, installedOrder, preferredNames)
    val badges = previous.asSequence().filter { it.badges.isNotEmpty() }.associateBy { it.badgeMergeKey() }
    val groups = if (badges.isEmpty()) ordered else ordered.map { group ->
        group.copy(streams = group.streams.map { stream ->
            if (stream.badges.isNotEmpty()) stream
            else badges[stream.badgeMergeKey()]?.let { stream.copy(badges = it.badges) } ?: stream
        })
    }
    val streams = groups.flatMap { it.streams }
    return PreparedStreamEmission(groups, streams, select?.invoke(streams))
}

private fun Stream.badgeMergeKey(): String {
    infoHash?.lowercase()?.let { hash -> return "$addonName|$hash:${fileIdx ?: ""}" }
    // Use the playable URL as primary key - but for streams without a playable URL
    // (e.g. statistic/informational entries that only have externalUrl), fall back
    // to name+title+description to avoid all such streams collapsing to one key.
    val playableUrl = url ?: clientResolve?.let { resolve ->
        resolve.stream?.raw?.filename ?: resolve.infoHash
    }
    if (playableUrl != null) {
        val nameSuffix = name?.takeIf { it.isNotBlank() }?.let { "|$it" } ?: ""
        return "$addonName|$playableUrl$nameSuffix"
    }
    return "$addonName|${name}:${title}:${description?.hashCode() ?: 0}"
}

data class StreamPlaybackInfo(
    val url: String?,
    val title: String,
    val streamName: String,
    val year: String?,
    val isExternal: Boolean,
    val isTorrent: Boolean,
    val infoHash: String?,
    val ytId: String?,
    val headers: Map<String, String>?,
    // Watch progress metadata
    val contentId: String?,
    val contentType: String?,
    val contentName: String?,
    val poster: String?,
    val backdrop: String?,
    val logo: String?,
    val videoId: String?,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val bingeGroup: String?,
    val profileId: Int,
    val filename: String? = null,
    val videoHash: String? = null,
    val videoSize: Long? = null,
    val addonName: String? = null,
    val addonLogo: String? = null,
    val streamDescription: String? = null,
    val fileIdx: Int? = null,
    val sources: List<String>? = null,
    val contentLanguage: String? = null,
    val audioDelayMs: Int? = null,
    val audioDelayLanguage: String? = null,
    /** ClearKey DRM pairs: only the internal player can be handed them. */
    val clearKeys: String? = null,
    val isServerStream: Boolean = false,
    val tvdbContextJson: String? = null,
    /** The link was taken from the reuse-last-link cache, not picked fresh from add-ons. */
    val fromLinkCache: Boolean = false,
    val streamType: String? = null,
    val sourceAppPackage: String? = null
) {
    /** A media server link or ClearKey keys cannot be handed to an external player. */
    val forcesInternalPlayer: Boolean get() = isServerStream || clearKeys != null
}

/** A debrid result that could not be played: what to show, and whether the results are stale. */
private data class DebridResolveFailure(val message: String, val refreshStreams: Boolean)

private fun playbackUrlFor(playbackInfo: StreamPlaybackInfo): String? =
    playbackInfo.url?.takeIf { it.isNotBlank() }
        ?: if (playbackInfo.isTorrent) playbackInfo.infoHash?.let { "torrent://$it" } else null

private fun Stream.isReadyForDebridPreparation(): Boolean =
    getStreamUrl() == null &&
        (isDirectDebrid() || (needsLocalDebridResolve() && debridCacheStatus?.state == StreamDebridCacheState.CACHED))

private fun formatSpeed(context: android.content.Context, bytesPerSec: Long): String {
    return when {
        bytesPerSec >= 1_048_576 -> context.getString(R.string.unit_speed_mb_s, String.format("%.1f", bytesPerSec / 1_048_576.0))
        bytesPerSec >= 1_024 -> context.getString(R.string.unit_speed_kb_s, String.format("%.0f", bytesPerSec / 1_024.0))
        else -> context.getString(R.string.unit_speed_b_s, bytesPerSec)
    }
}

private fun formatMB(context: android.content.Context, bytes: Long): String =
    context.getString(R.string.unit_size_mb, String.format("%.1f", bytes / 1_048_576.0))
