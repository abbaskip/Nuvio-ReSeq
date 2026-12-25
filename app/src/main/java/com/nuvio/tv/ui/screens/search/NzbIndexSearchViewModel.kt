package com.nuvio.tv.ui.screens.search

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
    @param:ApplicationContext private val context: Context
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

    init {
        viewModelScope.launch {
            var profile: Int? = null
            sources.snapshots.flowOn(Dispatchers.IO).collect { (id, snapshot) ->
                configuration = snapshot.getOrNull()?.takeIf { it.nzbIndexEnabled }
                if (configuration == null || id != profile) close()
                profile = id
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
