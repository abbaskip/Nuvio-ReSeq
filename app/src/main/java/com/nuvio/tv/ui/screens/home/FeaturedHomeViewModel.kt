package com.nuvio.tv.ui.screens.home

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.FeaturedHeroPreferences
import com.nuvio.tv.domain.model.MediaHomeSection
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.featured
import com.nuvio.tv.domain.model.orderedByKeys
import com.nuvio.tv.domain.model.isPlaceholder
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.ui.screens.flickpick.FlickPickHomeLists
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withTimeoutOrNull

internal fun featuredCollections(
    section: MediaHomeSection,
    collections: List<Collection>,
    layout: TvLayoutPreferences
): List<Collection> {
    val shows = section == MediaHomeSection.SHOWS
    val order = if (shows) layout.showsOrder else layout.moviesOrder
    val ranked = collections.distinctBy(Collection::id).filter { collection ->
        val placement = layout.collectionVisibility[collection.id]
        section.matches(collection) && (if (shows) placement?.shows else placement?.movies) != false
    }.orderedByKeys(order) { "collection_${it.id}" }
    val preferred = layout.featured(section).collectionId
    return if (preferred == null) ranked else ranked.sortedBy { it.id != preferred }
}

@HiltViewModel
internal class FeaturedHomeViewModel @Inject constructor(
    private val layout: LayoutPreferenceDataStore,
    private val collections: CollectionsDataStore,
    private val lists: FlickPickHomeLists,
    private val progress: WatchProgressRepository
) : ViewModel() {
    private data class SelectionConfig(val preferences: FeaturedHeroPreferences, val collections: List<Collection>)

    private data class Snapshot(val config: SelectionConfig, val title: MetaPreview?, val expiresAt: Long)

    private var snapshot: Snapshot? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    fun featured(section: MediaHomeSection, canRotate: StateFlow<Boolean>): StateFlow<MetaPreview?> =
        combine(layout.tvLayoutPreferences, collections.collections) { preferences, available ->
            SelectionConfig(preferences.featured(section), featuredCollections(section, available, preferences))
        }.distinctUntilChanged().transformLatest { config ->
            if (!config.preferences.enabled || config.collections.isEmpty()) {
                snapshot = null
                emit(null)
                return@transformLatest
            }
            var current = snapshot?.takeIf { it.config == config }
            emit(current?.title)
            while (true) {
                val previous = current?.title
                current?.let { delay((it.expiresAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)) }
                if (previous != null) canRotate.first { it }
                val title = select(section, config, previous)
                if (previous != null && title?.id != previous.id) canRotate.first { it }
                val interval = if (title == null) 60_000L
                    else config.preferences.rotationMinutes.coerceIn(1, 1440) * 60_000L
                current = Snapshot(config, title, SystemClock.elapsedRealtime() + interval)
                snapshot = current
                emit(title)
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private suspend fun select(
        section: MediaHomeSection,
        config: SelectionConfig,
        previous: MetaPreview?
    ): MetaPreview? {
        val watched = if (config.preferences.unwatchedOnly) progress.watchedItems.first()
            .asSequence().filter { section.matches(it.contentType) }
            .map { it.contentId.removePrefix("imdb:") }.toSet() else emptySet()
        for (collection in config.collections) {
            val choices = try {
                withTimeoutOrNull(12_000L) {
                    lists.collectionPages(collection, section).map { page ->
                        page.filter { title ->
                            val backdrop = title.background?.takeUnless { it.isBlank() || it.isPlaceholder() }
                                ?: title.landscapePoster
                            !backdrop.isNullOrBlank() && !backdrop.isPlaceholder() &&
                                title.id.removePrefix("imdb:") !in watched && title.imdbId !in watched
                        }
                    }.firstOrNull { it.isNotEmpty() }
                }
            } catch (_: IOException) {
                null
            }
            if (!choices.isNullOrEmpty()) {
                return choices.filterNot { it.id == previous?.id }.randomOrNull() ?: choices.first()
            }
        }
        return null
    }
}
