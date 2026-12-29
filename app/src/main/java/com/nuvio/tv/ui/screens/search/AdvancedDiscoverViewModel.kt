package com.nuvio.tv.ui.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbCredentialStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.SavedDiscoveriesDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.local.WatchedSeriesStateHolder
import com.nuvio.tv.data.local.EpisodeShuffleStore
import com.nuvio.tv.ui.screens.flickpick.FlickPickHistory
import com.nuvio.tv.ui.screens.flickpick.randomDiscoveryMatch
import com.nuvio.tv.data.remote.api.TmdbGenre
import com.nuvio.tv.data.remote.api.TmdbLanguage
import com.nuvio.tv.data.repository.DiscoveryException
import com.nuvio.tv.data.repository.DiscoveryFailure
import com.nuvio.tv.data.repository.DiscoveryRepository
import com.nuvio.tv.domain.model.DiscoveryRecommendations
import com.nuvio.tv.domain.model.DiscoveryQuery
import com.nuvio.tv.domain.model.DiscoveryValidationError
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.SavedDiscovery
import com.nuvio.tv.domain.repository.WatchProgressRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID
import javax.inject.Inject

private const val MAX_PAGES_PER_AND_SEARCH_LOAD = 10
private const val MATCHES_PER_AND_SEARCH_LOAD = 20

data class AdvancedDiscoverUiState(
    val draft: DiscoveryQuery = DiscoveryQuery(),
    val applied: DiscoveryQuery? = null,
    val genres: List<TmdbGenre> = emptyList(),
    val languages: List<TmdbLanguage> = emptyList(),
    val referenceLoading: Boolean = false,
    val referenceError: DiscoveryFailure? = null,
    val items: List<MetaPreview> = emptyList(),
    val loading: Boolean = false,
    val filteringWatched: Boolean = false,
    val page: Int = 0,
    val hasMore: Boolean = false,
    val totalResults: Int = 0,
    val error: DiscoveryFailure? = null,
    val validationError: DiscoveryValidationError? = null,
    val saved: List<SavedDiscovery> = emptyList(),
    val selectedSavedId: String? = null,
    val saving: Boolean = false,
    val picking: Boolean = false,
    val pickEmpty: Boolean = false,
    val pickError: DiscoveryFailure? = null,
    val picked: Pair<MetaPreview, Int>? = null,
    val saveFailed: Boolean = false,
    val savedSuccessfully: Boolean = false,
    val resultRevision: Int = 0,
    val suggestedName: String? = null,
    val spokenRequest: String? = null,
    val reasons: Map<String, String> = emptyMap(),
    val cardWidthDp: Int = 126,
    val cardCornerRadiusDp: Int = 12
)

@HiltViewModel
class AdvancedDiscoverViewModel @Inject internal constructor(
    private val repository: DiscoveryRepository,
    private val savedDiscoveries: SavedDiscoveriesDataStore,
    private val settings: TmdbSettingsDataStore,
    private val profileManager: ProfileManager,
    private val watchProgress: WatchProgressRepository,
    private val watchedSeries: WatchedSeriesStateHolder,
    credentials: TmdbCredentialStore,
    layout: LayoutPreferenceDataStore,
    private val offers: FlickPickHistory,
    private val shuffleStore: EpisodeShuffleStore
) : ViewModel() {
    private val _state = MutableStateFlow(AdvancedDiscoverUiState())
    val state = _state.asStateFlow()
    private data class Results(val query: DiscoveryQuery = DiscoveryQuery(), val items: List<MetaPreview> = emptyList())
    private val results = MutableStateFlow(Results())
    private var recommendations: DiscoveryRecommendations? = null
    private var spokenGeneration = 0L
    private var request: Job? = null
    private var references: Job? = null
    private var pickRequest: Job? = null
    private val aliasPermits = Semaphore(3)

    init {
        viewModelScope.launch {
            var previousProfile: Int? = null
            combine(profileManager.activeProfileId, credentials.changes) { id, _ -> id to credentials.revision(id) }
                .distinctUntilChanged().collectLatest { (profileId, _) ->
                    spokenGeneration++
                    recommendations = null
                    request?.cancel()
                    pickRequest?.cancel()
                    references?.cancel()
                    val previous = _state.value
                    _state.value = if (previousProfile == profileId) AdvancedDiscoverUiState(
                        draft = previous.draft, saved = previous.saved, selectedSavedId = previous.selectedSavedId,
                        cardWidthDp = previous.cardWidthDp, cardCornerRadiusDp = previous.cardCornerRadiusDp
                    ) else AdvancedDiscoverUiState()
                    previousProfile = profileId
                    results.value = Results()
                    reloadReferences()
            }
        }
        viewModelScope.launch { savedDiscoveries.discoveries.collect { saved -> _state.update { it.copy(saved = saved) } } }
        viewModelScope.launch { layout.posterCardWidthDp.collect { width -> _state.update { it.copy(cardWidthDp = width) } } }
        viewModelScope.launch { layout.posterCardCornerRadiusDp.collect { radius -> _state.update { it.copy(cardCornerRadiusDp = radius) } } }
        viewModelScope.launch {
            combine(results, watchProgress.observeWatchedMovieIds(), watchedSeries.fullyWatchedSeriesIds) { loaded, movies, shows ->
                loaded to if (loaded.query.television) shows else movies
            }.collectLatest { (loaded, watched) ->
                _state.update { it.copy(filteringWatched = loaded.query.hideWatched && loaded.items.isNotEmpty()) }
                val visible = if (loaded.query.hideWatched) filterWatched(loaded.items, watched, loaded.query.mediaType) else loaded.items
                currentCoroutineContext().ensureActive()
                _state.update { it.copy(items = visible, filteringWatched = false) }
            }
        }
    }

    internal suspend fun searchSpoken(service: com.nuvio.tv.core.gemini.GeminiDiscovery, question: String, owner: Int) {
        val generation = ++spokenGeneration
        val response = service.recommendTitles(question, state.value.draft.television, owner)
        val query = DiscoveryQuery(television = response.television)
        val titles = try {
            repository.resolveRecommendations(query, settings.settings.first().language, response.titles)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (known: DiscoveryException) {
            throw known
        } catch (error: Exception) {
            android.util.Log.w("AdvancedDiscover", "Title lookup failed: ${error.javaClass.simpleName}")
            throw java.io.IOException("The AI suggestions arrived, but the catalog lookup failed. Try again.")
        }
        currentCoroutineContext().ensureActive()
        if (generation != spokenGeneration || profileManager.activeProfileId.value != owner) return
        request?.cancel()
        edit(query)
        recommendations = DiscoveryRecommendations(question, titles, response.name)
        _state.update { it.copy(applied = query, selectedSavedId = null, spokenRequest = question, suggestedName = response.name,
            reasons = titles.associate { title -> title.item.id to title.reason }, page = 1, hasMore = false,
            totalResults = titles.size, loading = false, error = null, resultRevision = it.resultRevision + 1) }
        results.value = Results(query, titles.map { it.item })
    }

    fun edit(query: DiscoveryQuery) {
        cancelPick()
        val changedType = query.television != _state.value.draft.television
        _state.update { it.copy(draft = query, validationError = null, savedSuccessfully = false) }
        if (changedType) reloadReferences()
    }

    fun changeType(television: Boolean) = edit(_state.value.draft.copy(
        television = television, genres = emptySet(), excludedGenres = emptySet(), seriesStatus = ""
    ))

    fun reset() {
        spokenGeneration++
        recommendations = null
        request?.cancel()
        edit(DiscoveryQuery())
        results.value = Results()
        _state.update { it.copy(selectedSavedId = null, applied = null, spokenRequest = null, suggestedName = null, reasons = emptyMap(),
            items = emptyList(), page = 0, totalResults = 0, hasMore = false, loading = false, error = null) }
    }

    fun showResults() {
        cancelPick()
        val query = _state.value.draft
        val error = query.validationError()
        _state.update { it.copy(validationError = error) }
        if (error != null) return
        request?.cancel()
        spokenGeneration++
        results.value = Results(query)
        val scope = recommendations
        _state.update { it.copy(applied = query, spokenRequest = scope?.prompt, suggestedName = scope?.name,
            reasons = scope?.titles.orEmpty().associate { title -> title.item.id to title.reason }, items = emptyList(), page = 0, hasMore = false,
            totalResults = 0, error = null, loading = false, resultRevision = it.resultRevision + 1) }
        loadMore()
    }

    fun cancelPick() {
        pickRequest?.cancel()
        _state.update { it.copy(picking = false, picked = null, pickEmpty = false, pickError = null) }
    }

    fun takePick(): Pair<MetaPreview, Int>? {
        val result = _state.value.picked ?: return null
        _state.update { it.copy(picked = null) }
        return result.takeIf { it.second == profileManager.activeProfileId.value }
    }

    fun sendToFlickPick() {
        val current = _state.value
        if (current.picking || current.picked != null) return
        val query = current.draft
        val error = query.validationError()
        _state.update { it.copy(validationError = error) }
        if (error != null) return
        val profile = profileManager.activeProfileId.value
        _state.update { it.copy(picking = true, pickError = null, pickEmpty = false) }
        pickRequest = viewModelScope.launch {
            try {
                val language = settings.settings.first().language
                val recent = offers.recent(profile, query.television)
                val watched = when {
                    !query.hideWatched -> emptySet()
                    query.television -> watchedSeries.fullyWatchedSeriesIds.first()
                    else -> watchProgress.observeWatchedMovieIds().first()
                }.mapTo(hashSetOf()) { it.removePrefix("imdb:") }
                var fallback: MetaPreview? = null
                val fresh = randomDiscoveryMatch({ page -> resultPage(query, language, page) }) { item ->
                    if (item.id in watched) return@randomDiscoveryMatch null
                    val imdb = repository.resolveImdbId(item.id.removePrefix("tmdb:").toInt(), query.television)
                    if (imdb != null && imdb in watched) return@randomDiscoveryMatch null
                    val resolved = item.copy(imdbId = imdb)
                    val index = recent.indexOf(item.id)
                    if (index < 0) return@randomDiscoveryMatch resolved
                    if (index > (fallback?.let { recent.indexOf(it.id) } ?: -1)) fallback = resolved
                    null
                }
                val chosen = fresh ?: fallback
                val playable = if (chosen != null && query.television) {
                    val playbackId = chosen.imdbId ?: chosen.id
                    shuffleStore.carryToPlaybackId(profile, chosen.id, playbackId)
                    chosen.copy(id = playbackId)
                } else chosen
                if (chosen != null) offers.record(profile, chosen.id, query.television)
                currentCoroutineContext().ensureActive()
                if (profile == profileManager.activeProfileId.value) _state.update {
                    it.copy(picking = false, picked = playable?.let { title -> title to profile }, pickEmpty = playable == null)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _state.update { it.copy(picking = false, pickError = failure(e)) } }
        }
    }

    fun loadMore() {
        val current = _state.value
        val query = current.applied ?: return
        if (current.loading || (current.page > 0 && !current.hasMore)) return
        // An error is retried only by the explicit Retry button, never by grid auto-pagination.
        if (current.error != null) return
        _state.update { it.copy(loading = true, error = null) }
        request = viewModelScope.launch {
            try {
                val language = settings.settings.first().language
                // A page of title candidates or partially matching keyword tags can have no match for every term.
                val hasMultipleRequiredTerms = (query.matchAllTitles && query.titleTerms.size > 1) ||
                    (query.matchAllKeywords && query.keywordTerms.size > 1)
                val pageLimit = if (hasMultipleRequiredTerms) MAX_PAGES_PER_AND_SEARCH_LOAD else 1
                val initialCount = results.value.items.size
                for (offset in 1..pageLimit) {
                    val nextPage = current.page + offset
                    val page = resultPage(query, language, nextPage)
                    currentCoroutineContext().ensureActive()
                    if (page.items.isNotEmpty()) {
                        val merged = (results.value.items + page.items).distinctBy { it.id }
                        results.value = Results(query, merged)
                    }
                    val newCount = results.value.items.size - initialCount
                    val keepSearching = page.hasMore && offset < pageLimit && newCount < MATCHES_PER_AND_SEARCH_LOAD
                    _state.update { it.copy(page = nextPage, hasMore = page.hasMore,
                        totalResults = page.totalResults, loading = keepSearching) }
                    if (!keepSearching) break
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                _state.update { it.copy(loading = false, error = failure(e)) }
            }
        }
    }

    private suspend fun resultPage(query: DiscoveryQuery, language: String, page: Int) =
        recommendations?.let { repository.refineRecommendations(it.titles, query, language) }
            ?: repository.discover(query, language, page)

    fun retry() {
        _state.update { it.copy(error = null) }
        loadMore()
    }

    fun reloadReferences() {
        references?.cancel()
        val television = _state.value.draft.television
        _state.update { it.copy(genres = emptyList(), referenceLoading = true, referenceError = null) }
        references = viewModelScope.launch {
            try {
                val language = settings.settings.first().language
                val genres = repository.genres(television, language)
                currentCoroutineContext().ensureActive()
                _state.update { it.copy(genres = genres) }
                val languages = repository.languages()
                currentCoroutineContext().ensureActive()
                _state.update { it.copy(languages = languages, referenceLoading = false) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                _state.update { it.copy(referenceLoading = false, referenceError = failure(e)) }
            }
        }
    }

    fun openSaved(saved: SavedDiscovery) {
        recommendations = saved.recommendations
        edit(saved.query)
        _state.update { it.copy(selectedSavedId = saved.id) }
        showResults()
    }

    fun canSyncSearch() = savedDiscoveries.canSync()

    fun save(name: String, replaceSelected: Boolean, syncNew: Boolean = false) {
        val current = _state.value
        if (current.saving || name.isBlank()) return
        val error = current.draft.validationError()
        _state.update { it.copy(validationError = error) }
        if (error != null) return
        val profileId = profileManager.activeProfileId.value
        val scope = recommendations
        val id = current.selectedSavedId?.takeIf { replaceSelected }
            ?: (if (syncNew) com.nuvio.tv.data.local.SYNCED_SEARCH else "") + UUID.randomUUID()
        _state.update { it.copy(saving = true, saveFailed = false, savedSuccessfully = false) }
        viewModelScope.launch {
            try {
                savedDiscoveries.save(SavedDiscovery(id, name.trim(), current.draft, scope), profileId)
                if (profileManager.activeProfileId.value == profileId) _state.update {
                    it.copy(selectedSavedId = id, saving = false, savedSuccessfully = true)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (profileManager.activeProfileId.value == profileId) _state.update { it.copy(saving = false, saveFailed = true) }
            }
        }
    }

    fun deleteSaved(saved: SavedDiscovery) {
        val profileId = profileManager.activeProfileId.value
        viewModelScope.launch {
            try {
                savedDiscoveries.delete(saved.id, profileId)
                if (profileManager.activeProfileId.value == profileId) _state.update {
                    it.copy(selectedSavedId = it.selectedSavedId.takeUnless { id -> id == saved.id })
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.update { it.copy(saveFailed = true) } }
        }
    }

    private suspend fun filterWatched(items: List<MetaPreview>, watched: Set<String>, mediaType: String): List<MetaPreview> = coroutineScope {
        val imdbIds = watched.map { it.removePrefix("imdb:") }.filter { it.startsWith("tt") }.toSet()
        items.map { item -> async {
            if (item.id in watched) return@async null
            // Trackers normally supply TMDB aliases. Local IMDb-only history needs an ID lookup,
            // only when Hide watched is enabled, using the same profile-local key and bounded concurrency.
            val imdbId = if (imdbIds.isNotEmpty()) aliasPermits.withPermit {
                item.id.removePrefix("tmdb:").toIntOrNull()?.let { repository.imdbId(it, mediaType == "tv") }
            } else null
            item.takeUnless { imdbId != null && imdbId in imdbIds }
        } }.awaitAll().filterNotNull()
    }

    private fun failure(e: Exception) = (e as? DiscoveryException)?.failure ?: DiscoveryFailure.NETWORK
}
