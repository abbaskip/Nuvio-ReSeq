package com.nuvio.tv.ui.screens.search

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.mobile.MobileDownloadService
import com.nuvio.tv.mobile.MobileOfflineMedia
import com.nuvio.tv.mobile.MobileVideo
import com.nuvio.tv.R
import com.nuvio.tv.core.usenet.DirectUsenetSearch
import com.nuvio.tv.core.usenet.SearchIndexer
import com.nuvio.tv.core.usenet.directId
import com.nuvio.tv.core.usenet.searchIndexers
import com.nuvio.tv.core.usenet.UsenetPlayback
import com.nuvio.tv.core.usenet.UsenetRelease
import com.nuvio.tv.core.usenet.UsenetSettings
import com.nuvio.tv.core.usenet.UsenetSourceConfiguration
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import com.nuvio.tv.core.usenet.directStream
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class UsenetSearchPosition(
    val selectedIndex: Int = 0,
    val firstVisibleIndex: Int = 0,
    val scrollOffset: Int = 0
)

/** Scoped to the Search entry so returning from the player keeps the direct results. */
@HiltViewModel
internal class UsenetSearchViewModel @Inject constructor(
    sources: UsenetSourceSettings,
    private val settings: UsenetSettings,
    private val direct: DirectUsenetSearch,
    @param:ApplicationContext private val context: Context,
    private val profiles: ProfileManager,
    private val offline: MobileOfflineMedia
) : ViewModel() {
    private val available = MutableStateFlow(false)
    val enabled = available.asStateFlow()
    var indexers by mutableStateOf(emptyList<SearchIndexer>())
        private set
    // An empty subset represents the explicit "All indexers" choice.
    var selected by mutableStateOf(emptySet<SearchIndexer>())
        private set
    var visible by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var loading by mutableStateOf(false)
        private set
    var results by mutableStateOf(emptyList<UsenetRelease>())
        private set
    // The player can dispose the entire dialog. Keep the viewport with its result set.
    var position by mutableStateOf(UsenetSearchPosition())
    var message by mutableStateOf<String?>(null)
        private set
    private var search: Job? = null
    private var configuration: UsenetSourceConfiguration? = null

    private var resultProfile: Int? = null
    private var download: Job? = null

    init {
        viewModelScope.launch {
            sources.snapshots.flowOn(Dispatchers.IO).collect { (id, snapshot) ->
                val next = snapshot.getOrNull()
                if (id != resultProfile || next != configuration) {
                    close()
                    selected = emptySet()
                    indexers = next?.searchIndexers().orEmpty()
                }
                configuration = next
                resultProfile = id
                available.value = indexers.isNotEmpty()
            }
        }
    }

    fun toggle(source: SearchIndexer?) {
        if (!visible || (source != null && source !in indexers)) return
        val next = when {
            source == null -> emptySet()
            source in selected -> selected - source
            else -> selected + source
        }
        if (next != selected) {
            selected = next
            edit(query)
        }
    }

    fun open(initial: String) {
        if (indexers.isEmpty()) return
        edit(initial.trim())
        visible = true
        // Let people choose where to send a pre-filled query before consuming any API hits.
        if (query.isNotEmpty() && indexers.size == 1) submit()
    }

    fun close() {
        visible = false
        edit("")
    }

    fun edit(text: String) {
        search?.cancel()
        download?.cancel()
        query = text
        results = emptyList()
        position = UsenetSearchPosition()
        message = null
        loading = false
    }

    fun submit() {
        val config = configuration ?: return
        val term = query.trim()
        if (!visible || term.isEmpty() || loading) return
        edit(term)
        if (profiles.activeProfileId.value != resultProfile) return
        if (config.providers.none { it.enabled }) {
            message = context.getString(R.string.usenet_direct_provider_needed)
            return
        }
        val selection = selected
        loading = true
        search = viewModelScope.launch {
            try {
                val response = direct.search(term, config, selection)
                results = response.releases
                val failed = response.failures
                message = when {
                    failed.size == 1 && failed.first().pausedUntil != null -> context.getString(
                        R.string.usenet_indexer_search_paused, failed.first().name,
                        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(requireNotNull(failed.first().pausedUntil)))
                    )
                    failed.isNotEmpty() -> context.getString(R.string.usenet_direct_failed, failed.joinToString { it.name })
                    results.isEmpty() -> context.getString(R.string.search_no_results_title)
                    else -> null
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = context.getString(R.string.usenet_direct_failed, selection.ifEmpty { indexers.toSet() }.joinToString { it.name })
            }
            loading = false
        }
    }

    fun download(release: UsenetRelease) {
        val profile = resultProfile ?: return
        val config = configuration ?: return
        if (!visible || release !in results || profiles.activeProfileId.value != profile ||
            download?.isActive == true) return
        val id = release.directId()
        val video = MobileVideo(profile, "video", id, id, release.title)
        download = viewModelScope.launch {
            message = context.getString(R.string.tv_download_preparing)
            try {
                if (offline.transfers.value[video.key]?.active == true || withContext(Dispatchers.IO) { offline.find(video) != null }) {
                    message = context.getString(R.string.tv_download_exists)
                    return@launch
                }
                val stream = release.directStream(context, config, settings.settings.value, null, null)
                val resolved = UsenetPlayback.resolve(stream, context = context)
                val url = requireNotNull(resolved.url)
                try {
                    check(profiles.activeProfileId.value == profile && configuration == config && release in results)
                    MobileDownloadService.enqueue(context, video, url, resolved.behaviorHints?.proxyHeaders?.request.orEmpty(), replace = false)
                } catch (error: Exception) {
                    UsenetPlayback.release(url)
                    throw error
                }
                message = context.getString(R.string.tv_download_started)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = context.getString(R.string.tv_download_failed)
            }
        }
    }

    suspend fun play(release: UsenetRelease, onPlay: (String, String, String) -> Unit) {
        message = null
        try {
            val config = checkNotNull(configuration)
            val profile = requireNotNull(resultProfile)
            check(visible && release in results && profiles.activeProfileId.value == profile)
            val stream = release.directStream(context, config, settings.settings.value, null, null)
            val url = requireNotNull(UsenetPlayback.resolve(stream, context = context).url)
            try {
                check(profiles.activeProfileId.value == profile && configuration == config && release in results)
                onPlay(url, release.title, release.indexerName)
            } catch (e: Exception) {
                UsenetPlayback.release(url)
                throw e
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = context.getString(R.string.nzbindex_play_failed)
        }
    }
}
