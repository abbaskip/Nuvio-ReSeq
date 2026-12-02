package com.nuvio.tv.ui.screens.tvmix

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.player.EpisodeShufflePlayback
import com.nuvio.tv.core.playbackqueue.*
import com.nuvio.tv.core.player.TvMixSession
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.TvMixStore
import com.nuvio.tv.data.tvdb.reconcileTvdbVideoProgress
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import javax.inject.Inject

data class TvMixUiState(
    val mixId: String? = null,
    val selection: TvMixSelection? = null,
    val loading: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val continuePrompt: Boolean = false,
    val finishedShow: TvMixShow? = null,
    val finishedShowProfileId: Int? = null,
    val autoStart: Boolean = false
)

@HiltViewModel
class TvMixViewModel @Inject constructor(
    private val store: TvMixStore,
    private val profiles: ProfileManager,
    private val metadata: MetaRepository,
    private val shuffle: EpisodeShufflePlayback,
    private val progress: WatchProgressRepository,
    private val discovery: com.nuvio.tv.data.repository.DiscoveryRepository,
    val session: TvMixSession,
    private val continueWatching: com.nuvio.tv.data.cw.ContinueWatchingRepository
) : ViewModel() {
    val mixes = store.mixes.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _state = MutableStateFlow(TvMixUiState())
    val state = _state.asStateFlow()
    private var request: Job? = null
    private var previous: Pair<String, String>? = null
    private var lastPlayed: Pair<String, String>? = null
    private var preferredBingeGroup: String? = null
    private val failedSourceShows = mutableSetOf<String>()
    private var catalogMix: Pair<Int, TvMix>? = null

    fun temporaryMix(id: String) = catalogMix?.takeIf { it.first == profiles.activeProfileId.value && it.second.id == id }?.second

    fun prepareCatalogMix(name: String, items: List<MetaPreview>): String? {
        val shows = items.asSequence().filter { isSeriesLikeType(it.apiType) && it.id.isNotBlank() }
            .distinctBy { it.id }.map { TvMixShow(it.id, it.name, it.rawPosterUrl ?: it.poster, it.apiType, it.imdbId, it.sourceAddonBaseUrl) }
            .toList()
        if (shows.isEmpty()) return null
        val mix = TvMix("session-" + UUID.randomUUID(), name, shows)
        catalogMix = profiles.activeProfileId.value to mix
        return mix.id
    }

    private var canPrompt = false
    fun setPromptVisible(visible: Boolean) {
        canPrompt = visible
        if (!visible && state.value.finishedShow != null) dismissFinishedShow()
    }
    init {
        viewModelScope.launch { profiles.activeProfileId.drop(1).collect {
            catalogMix = null
            request?.cancel(); session.end(); previous = null; lastPlayed = null; preferredBingeGroup = null; failedSourceShows.clear(); _state.value = TvMixUiState()
        } }
    }

    fun open(id: String) {
        if (_state.value.mixId == id) return
        if (catalogMix?.second?.id != id) catalogMix = null
        if (id.startsWith("session-") && temporaryMix(id) == null) {
            end()
            _state.value = TvMixUiState(mixId = id, error = "This temporary mix has ended. Reopen its catalog to play again.")
            return
        }
        session.end(); previous = null; lastPlayed = null; preferredBingeGroup = null; failedSourceShows.clear()
        _state.value = TvMixUiState(mixId = id)
        remix()
    }

    fun remix() {
        failedSourceShows.clear()
        selectNext()
    }

    private fun selectNext(skipShow: String? = null, onlyShow: String? = null) {
        val id = _state.value.mixId ?: return
        val profileId = profiles.activeProfileId.value
        previous = _state.value.selection?.key ?: previous
        request?.cancel()
        _state.update { it.copy(selection = null, loading = true, error = null, finishedShow = null, finishedShowProfileId = null) }
        request = viewModelScope.launch {
            try {
                val (selected, prompt) = drawMix(id, profileId, previous, lastPlayed,
                    skipShow, onlyShow, failedSourceShows.toSet(), canPrompt)
                if (profiles.activeProfileId.value == profileId) _state.update { it.copy(
                    selection = selected.takeIf { prompt == null }, loading = false, finishedShow = prompt,
                    finishedShowProfileId = profileId.takeIf { prompt != null },
                    error = if (selected == null && prompt == null) {
                        if (failedSourceShows.isNotEmpty()) "No playable sources found for the remaining shows in this mix. Try again or change sources."
                        else "No eligible episodes available. Try another selection or change the mix."
                    } else null,
                    autoStart = it.autoStart && selected != null && prompt == null
                ) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.update { it.copy(loading = false, autoStart = false, error = "Could not load this mix. Try again.") } }
        }
    }

    private suspend fun drawMix(id: String, profileId: Int, previous: Pair<String, String>?,
        lastPlayed: Pair<String, String>?, skipShow: String?, onlyShow: String?, failedSourceShows: Set<String>,
        allowPrompt: Boolean, expectedDefinition: String? = null, points: Map<String, OrderedMixPoint> = emptyMap()): Pair<TvMixSelection?, TvMixShow?> {
        val mix = temporaryMix(id) ?: store.observe(profileId).first().firstOrNull { it.id == id }
        if (expectedDefinition != null && mix?.queueDefinition() != expectedDefinition) return null to null
        val ordered = mutableMapOf<Pair<String, String>, TvMixSelection>()
        var prompt: TvMixShow? = null
        val draw = mix?.let { selectTvMixEpisode(it.shows.filterNot { show ->
            (onlyShow != null && show.id != onlyShow) || show.id == skipShow ||
                show.id in failedSourceShows || show.imdbId in failedSourceShows
        }, previous, lastPlayed = lastPlayed) { show ->
            if (prompt != null) return@selectTvMixEpisode null
            val mode = mix.modeFor(show)
            if (mode == TvMixPlayMode.IN_ORDER && show.awaitingRestart) {
                if (allowPrompt) prompt = show
                return@selectTvMixEpisode null
            }
            // A failed provider is bounded; cancellation/profile switching still cancels the selection.
            withTimeoutOrNull(20_000) {
                try {
                    val lookup = lookupId(show.id, show.imdbId, show.type)
                    // Saved entries contain a cover/name, not the source catalog's full
                    // metadata. Skip the catalog-sufficient shortcut and resolve episodes.
                    val result = metadata.getMetaFromAllAddons(show.type, lookup)
                        .first { result -> result !is NetworkResult.Loading }
                    val meta = (result as? NetworkResult.Success)?.data ?: return@withTimeoutOrNull null
                    if (meta.id in failedSourceShows) return@withTimeoutOrNull null
                    val state = shuffle.observe(profileId, meta.id, meta.apiType).first()
                    if (mode == TvMixPlayMode.IN_ORDER) {
                        val projection = continueWatching.observeProjection().first { it.profileId == profileId }
                        val pick = orderedMixEpisode(show, meta, projection, state.watched.isNotEmpty() ||
                            state.progress.isNotEmpty(), !progress.hasActiveTrackingProgressProvider() ||
                                progress.observeRemoteProgressLoaded().first())
                            ?: return@withTimeoutOrNull null
                        val point = points[show.id]?.takeIf { it.restartAt == show.restartRequestedAt }
                        val selection = if (point == null) pick else advanceOrderedMixPoint(point, pick) ?: return@withTimeoutOrNull null
                        ordered[selection.key] = selection
                        return@withTimeoutOrNull meta to listOf(selection.video)
                    }
                    val reconciled = reconcileTvdbVideoProgress(meta.videos, state.progress)
                    val native = meta.videos.any { video -> video.episodeIdentity != null }
                    val watched = if (native) reconciled.filterValues { p -> p.isCompleted() }.keys else state.watched
                    val unwatched = mode == TvMixPlayMode.SHUFFLE_UNWATCHED
                    val remote = if (unwatched && !native) meta.videos.filter { video ->
                        video.episode?.let { ep -> progress.isWatchedByVideoId(video.id, ep) } == true
                    }.mapNotNull { video -> video.season?.let { season -> season to video.episode!! } }.toSet() else emptySet()
                    val picker = RandomEpisodePicker(meta.id, meta.videos, watched + remote, reconciled)
                    meta to picker.eligibleVideos(!unwatched)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
        } }
        val selected = draw?.let { ordered[it.key] ?: it }
        return selected to prompt
    }

    internal suspend fun drawQueued(profile: Int, action: QueueAction, checkpoint: Continuation?): QueuePick? {
        if (profiles.activeProfileId.value != profile) return null
        val anchor = checkpoint?.anchor
        val seed = action.media
        if (action.mode == QueueMode.MIX) {
            val last = anchor?.let { it.contentId to it.videoId }
            val definition = action.mixDefinition ?: return null
            val id = seed.contentId.removePrefix("tvmix:")
            val pick = drawMix(id, profile, last, last, null, null, emptySet(), false, definition, checkpoint?.orderedShows.orEmpty()).first ?: return null
            val media = pick.video.asQueueMedia(pick.meta) ?: return null
            val mix = (temporaryMix(id) ?: store.observe(profile).first().singleOrNull { it.id == id })?.takeIf { it.queueDefinition() == definition } ?: return null
            val ordered = pick.orderedShowId?.let { show -> OrderedMixPoint(show, media, pick.finalEpisode,
                mix.shows.firstOrNull { it.id == show }?.restartRequestedAt) }
            return QueuePick(media, ordered)
        }
        val result = metadata.getMetaFromAllAddons(seed.type, seed.contentId).first { it !is NetworkResult.Loading }
        val meta = (result as? NetworkResult.Success)?.data ?: return null
        val videos = meta.videos.filter { it.hasResolvedSource && (action.seasonLimit == null || it.displaySeason == action.seasonLimit) }
        val state = shuffle.observe(profile, meta.id, meta.apiType).first()
        val reconciled = reconcileTvdbVideoProgress(videos, state.progress)
        val watched = if (videos.any { it.episodeIdentity != null }) reconciled.filterValues { it.isCompleted() }.keys else state.watched
        val picker = RandomEpisodePicker(meta.id, videos, watched, reconciled)
        val eligible = picker.eligibleVideos(action.includeWatched)
        val pick = if (action.mode == QueueMode.SHUFFLE) {
            val remaining = eligible.filterNot { it.id in checkpoint?.consumed.orEmpty() }
            (remaining.ifEmpty { eligible }).filterNot { it.id == anchor?.videoId }.randomOrNull() ?: eligible.singleOrNull()
        } else eligible.sortedWith(episodeSequenceComparator).firstOrNull()
        return pick?.asQueueMedia(meta)?.let { QueuePick(it) }
    }

    private fun Video.asQueueMedia(meta: Meta) = catalogQueueMedia(meta.apiType, meta.id, id, meta.name,
        season, episode, title, tvdbPlaybackContext()?.encode() ?: "provider")

    fun play(): TvMixSelection? {
        val s = _state.value
        val selected = s.selection ?: return null
        val definition = s.mixId?.let(::temporaryMix) ?: mixes.value.firstOrNull { it.id == s.mixId }
        session.playing.value = TvMixSession.Playing(profiles.activeProfileId.value, s.mixId ?: return null, selected,
            continuation = s.autoStart || s.continuePrompt, preferredBingeGroup = preferredBingeGroup,
            mixDefinition = definition?.queueDefinition(),
            orderedRestartAt = definition?.shows?.firstOrNull { it.id == selected.orderedShowId }?.restartRequestedAt)
        preferredBingeGroup = null
        _state.update { it.copy(continuePrompt = false, autoStart = false) }
        return selected
    }

    fun completed(autoplay: Boolean, bingeGroup: String? = null) {
        val playing = session.playing.value ?: return
        previous = playing.selection.key
        lastPlayed = playing.selection.key
        preferredBingeGroup = bingeGroup
        session.end()
        _state.update { it.copy(mixId = playing.mixId, selection = null, continuePrompt = !autoplay, autoStart = autoplay) }
        val pick = playing.selection
        val showId = pick.orderedShowId
        if (showId == null || (!pick.finalEpisode && !pick.restarting)) {
            remix()
            return
        }
        request?.cancel()
        request = viewModelScope.launch {
            updateMixShow(playing.profileId, playing.mixId, showId) {
                it.copy(awaitingRestart = pick.finalEpisode, restartRequestedAt = null)
            }
            if (profiles.activeProfileId.value != playing.profileId || state.value.mixId != playing.mixId) return@launch
            val show = if (pick.finalEpisode && canPrompt) {
                val mix = temporaryMix(playing.mixId) ?: store.observe(playing.profileId).first().firstOrNull { it.id == playing.mixId }
                mix?.shows?.firstOrNull { it.id == showId }
            } else null
            if (show != null) _state.update { it.copy(finishedShow = show, finishedShowProfileId = playing.profileId, autoStart = false) }
            else selectNext(skipShow = showId.takeIf { pick.finalEpisode })
        }
    }

    fun dismissFinishedShow() {
        val show = state.value.finishedShow ?: return
        selectNext(skipShow = show.id)
    }

    fun resolveFinishedShow(restart: Boolean) {
        val prompt = state.value
        val mixId = prompt.mixId ?: return
        val show = prompt.finishedShow ?: return
        if (prompt.finishedShowProfileId != profiles.activeProfileId.value) return
        write { profile ->
            updateMixShow(profile, mixId, show.id) {
                if (restart) it.copy(awaitingRestart = false, restartRequestedAt = System.currentTimeMillis()) else null
            }
            if (profile == profiles.activeProfileId.value && state.value.mixId == mixId) {
                failedSourceShows.clear()
                _state.update { it.copy(autoStart = restart, continuePrompt = false) }
                selectNext(onlyShow = show.id.takeIf { restart })
            }
        }
    }

    private suspend fun updateMixShow(profile: Int, mixId: String, showId: String, change: (TvMixShow) -> TvMixShow?) {
        val mix = temporaryMix(mixId)
        if (mix != null && profile == profiles.activeProfileId.value) {
            catalogMix = profile to mix.copy(shows = mix.shows.mapNotNull { if (it.id == showId) change(it) else it })
        } else if (!mixId.startsWith("session-")) {
            store.updateShow(profile, mixId, showId, change)
        }
    }

    fun setMode(mixId: String, showId: String?, mode: TvMixPlayMode?, saved: () -> Unit) = write { profile ->
        if (showId != null) updateMixShow(profile, mixId, showId) { it.copy(modeOverride = mode) }
        else {
            val newMode = requireNotNull(mode)
            if (mixId.startsWith("session-")) {
                val mix = temporaryMix(mixId) ?: return@write
                if (state.value.mixId != mixId || profiles.activeProfileId.value != profile) return@write
                catalogMix = profile to mix.withDefault(newMode)
            } else store.updateDefault(profile, mixId, newMode)
        }
        if (profile == profiles.activeProfileId.value && state.value.mixId == mixId) {
            saved()
            remix()
        }
    }

    /** A source timeout skips the show without marking its episode played or watched. */
    fun sourceUnavailable(expected: TvMixSession.Playing): Boolean {
        if (session.playing.value !== expected || profiles.activeProfileId.value != expected.profileId ||
            _state.value.mixId != expected.mixId) return false
        failedSourceShows += expected.selection.meta.id
        previous = expected.selection.key
        preferredBingeGroup = expected.preferredBingeGroup
        session.end()
        _state.update { it.copy(mixId = expected.mixId, selection = null, continuePrompt = false, autoStart = true) }
        selectNext()
        return true
    }

    fun end() {
        catalogMix = null
        request?.cancel(); session.end(); previous = null; lastPlayed = null; preferredBingeGroup = null; failedSourceShows.clear(); _state.value = TvMixUiState()
    }

    fun save(mix: TvMix, onSaved: () -> Unit = {}) = write { profile -> store.save(profile, mix); onSaved() }
    fun delete(id: String, onDeleted: () -> Unit) = write { profile -> store.delete(profile, id); onDeleted() }
    fun add(item: MetaPreview, mixId: String?, name: String, onSaved: () -> Unit) = write { profile ->
        val id = lookupId(item.id, item.imdbId, item.apiType)
        val show = TvMixShow(id, item.name, item.rawPosterUrl ?: item.poster, item.apiType,
            id.takeIf { it.startsWith("tt") } ?: item.imdbId, item.sourceAddonBaseUrl)
        if (mixId == null) store.save(profile, TvMix(UUID.randomUUID().toString(), name.trim()).adding(show))
        else store.add(profile, mixId, show)
        onSaved()
    }
    private suspend fun lookupId(id: String, imdb: String?, type: String): String {
        // Native/server/addon IDs select their own metadata and episode ordering.
        // IMDb is an alias for duplicate detection; only Discovery's TMDB IDs need normalization.
        if (!id.startsWith("tmdb:")) return id
        if (!imdb.isNullOrBlank()) return imdb
        val numeric = id.substringAfter(':').substringBefore(':').toIntOrNull() ?: return id
        return withTimeoutOrNull(5_000) { discovery.imdbId(numeric, type in listOf("series", "tv", "anime")) }?.takeIf(String::isNotBlank) ?: id
    }
    private fun write(action: suspend (Int) -> Unit) {
        if (_state.value.saving) return
        val profile = profiles.activeProfileId.value
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try { action(profile) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (profiles.activeProfileId.value == profile) _state.update { it.copy(error = "Could not save changes. Please try again.") } }
            finally { if (profiles.activeProfileId.value == profile) _state.update { it.copy(saving = false) } }
        }
    }
}
