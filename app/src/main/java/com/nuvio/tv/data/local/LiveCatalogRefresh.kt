package com.nuvio.tv.data.local

import com.nuvio.tv.core.gemini.AiRecommendations
import com.nuvio.tv.data.repository.DiscoveryRepository
import com.nuvio.tv.data.repository.filterWatched
import com.nuvio.tv.domain.model.DiscoveryQuery
import com.nuvio.tv.domain.model.LiveCatalog
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.repository.WatchProgressRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject

internal data class CatalogMatches(val items: List<MetaPreview>, val reasons: Map<String, String>)

internal class LiveCatalogRefresh @Inject constructor(
    private val ai: AiRecommendations,
    private val repository: DiscoveryRepository,
    private val settings: TmdbSettingsDataStore,
    private val watchProgress: WatchProgressRepository,
    private val watchedSeries: WatchedSeriesStateHolder
) {
    fun configured(profile: Int) = ai.configured(profile)

    suspend fun load(profile: Int, rule: LiveCatalog): CatalogMatches {
        val query = rule.query
        val response = ai.recommendTitles(rule.prompt, query.television, profile)
        check(response.television == query.television)
        val language = settings.settings.first().language
        // Match names and years first. Filters such as runtime need the subsequent detail lookup.
        val base = DiscoveryQuery(television = query.television)
        val titles = repository.resolveRecommendations(base, language, response.titles)
        // Keep the AI's order for a plain request, just as Advanced Discover does.
        val items = if (query.copy(hideWatched = false) == base) {
            titles.map { it.item }
        } else repository.refineRecommendations(titles, query, language).items
        val visible = if (!query.hideWatched) items else {
            val watched = if (query.television) {
                check(watchedSeries.awaitLoaded(profile))
                watchedSeries.fullyWatchedSeriesIds.value
            } else watchProgress.observeWatchedMovieIds().first()
            repository.filterWatched(items, watched, query.mediaType)
        }
        return CatalogMatches(visible, titles.associate { it.item.id to it.reason })
    }
}
