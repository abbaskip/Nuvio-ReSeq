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
import com.nuvio.tv.core.usenet.IndexerCooldownException
import com.nuvio.tv.core.usenet.NzbIndex
import com.nuvio.tv.core.usenet.UsenetPlayback
import com.nuvio.tv.core.usenet.UsenetRelease
import com.nuvio.tv.core.usenet.UsenetSettings
import com.nuvio.tv.core.usenet.UsenetSourceConfiguration
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import com.nuvio.tv.core.usenet.nzbIndexStream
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
import kotlinx.coroutines.withTimeoutOrNull

internal data class NzbIndexPosition(
    val selectedIndex: Int = 0,
    val firstVisibleIndex: Int = 0,
    val scrollOffset: Int = 0
)

/** Scoped to the Search entry so returning from the player keeps the direct results. */
@HiltViewModel
internal class NzbIndexSearchViewModel @Inject constructor(
    sources: UsenetSourceSettings,
    private val settings: UsenetSettings,
    private val index: NzbIndex,
    @param:ApplicationContext private val context: Context,
    private val profiles: ProfileManager,
    private val offline: MobileOfflineMedia
) : ViewModel() {
    private val available = MutableStateFlow(false)
    val enabled = available.asStateFlow()
    var visible by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var loading by mutableStateOf(false)
        private set
    var results by mutableStateOf(emptyList<UsenetRelease>())
        private set
    // The player can dispose the entire dialog. Keep the viewport with its result set.
    var position by mutableStateOf(NzbIndexPosition())
    var message by mutableStateOf<String?>(null)
        private set
    private var search: Job? = null
    private var configuration: UsenetSourceConfiguration? = null

    private var resultProfile: Int? = null
    private var download: Job? = null

    init {
        viewModelScope.launch {
            sources.snapshots.flowOn(Dispatchers.IO).collect { (id, snapshot) ->
                configuration = snapshot.getOrNull()?.takeIf { it.nzbIndexEnabled }
                if (configuration == null || id != resultProfile) close()
                resultProfile = id
                available.value = configuration != null
            }
        }
    }

    fun open(initial: String) {
        if (configuration == null) return
        edit(initial.trim())
        visible = true
        if (query.isNotEmpty()) submit()
    }

    fun close() {
        download?.cancel()
        visible = false
        edit("")
    }

    fun edit(text: String) {
        search?.cancel()
        query = text
        results = emptyList()
        position = NzbIndexPosition()
        message = null
        loading = false
    }

    fun submit() {
        val config = configuration ?: return
        val term = query.trim()
        if (!visible || term.isEmpty() || loading) return
        edit(term)
        loading = true
        search = viewModelScope.launch {
            try {
                if (!config.nzbIndexReady) {
                    message = context.getString(R.string.nzbindex_provider_needed)
                } else {
                    results = withContext(Dispatchers.IO) {
                        var partial = emptyList<UsenetRelease>()
                        withTimeoutOrNull(15_000L) {
                            index.search(term, config) { partial = it }
                        } ?: partial.ifEmpty { throw java.io.IOException() }
                    }
                    if (results.isEmpty()) message = context.getString(R.string.search_no_results_title)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IndexerCooldownException) {
                message = context.getString(R.string.usenet_indexer_search_paused, NzbIndex.NAME,
                    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(e.until)))
            } catch (_: Exception) {
                message = context.getString(R.string.nzbindex_search_failed)
            }
            loading = false
        }
    }

    fun download(release: UsenetRelease) {
        val profile = resultProfile ?: return
        val config = configuration ?: return
        if (!visible || !config.nzbIndexReady || release !in results || profiles.activeProfileId.value != profile ||
            download?.isActive == true) return
        val id = "nzbindex:" + (release.releaseGuid ?: return)
        val video = MobileVideo(profile, "video", id, id, release.title)
        download = viewModelScope.launch {
            message = context.getString(R.string.tv_download_preparing)
            try {
                if (offline.transfers.value[video.key]?.active == true || withContext(Dispatchers.IO) { offline.find(video) != null }) {
                    message = context.getString(R.string.tv_download_exists)
                    return@launch
                }
                val stream = release.nzbIndexStream(context, config, settings.settings.value, null, null)
                val resolved = UsenetPlayback.resolve(stream, context = context)
                val url = requireNotNull(resolved.url)
                try {
                    check(profiles.activeProfileId.value == profile && configuration?.nzbIndexReady == true)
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

    suspend fun play(release: UsenetRelease, onPlay: (String, String) -> Unit) {
        message = null
        try {
            val config = checkNotNull(configuration)
            check(config.nzbIndexReady && release in results)
            val stream = release.nzbIndexStream(context, config, settings.settings.value, null, null)
            val url = requireNotNull(UsenetPlayback.resolve(stream, context = context).url)
            try {
                onPlay(url, release.title)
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
