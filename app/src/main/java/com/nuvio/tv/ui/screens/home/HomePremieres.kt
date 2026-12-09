package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.data.cw.ContinueWatchingRepository
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.livetv.calendar.CalendarItem
import com.nuvio.tv.livetv.calendar.CalendarSources
import com.nuvio.tv.livetv.calendar.CalendarWindow
import com.nuvio.tv.livetv.calendar.isSavedCalendarSeries
import com.nuvio.tv.livetv.calendar.seriesAliases
import com.nuvio.tv.livetv.calendar.isPremiere
import com.nuvio.tv.ui.screens.detail.SeriesNextToWatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

// Reuse the public airing feed. It contains no account or Library data and needs one request for all shows.
@Singleton
class HomePremiereFeed @Inject internal constructor(private val sources: CalendarSources) {
    private val lock = Mutex()
    private var zone: ZoneId? = null
    private var fetchedAt = 0L
    private var rows = emptyList<CalendarItem>()

    internal suspend fun current(now: Long, localZone: ZoneId): List<CalendarItem> = lock.withLock {
        if (zone == localZone && now - fetchedAt in 0 until REFRESH) return@withLock rows
        val day = java.time.Instant.ofEpochMilli(now).atZone(localZone).toLocalDate().toEpochDay()
        try {
            rows = sources.premiereSchedule(CalendarWindow(day - 7, day + 7), localZone)
            fetchedAt = now
            zone = localZone
        } catch (_: IOException) {
            if (zone != localZone) return@withLock emptyList()
        }
        rows
    }

    internal fun observe() = flow {
        while (true) {
            val now = System.currentTimeMillis()
            val results = current(now, ZoneId.systemDefault())
            emit(results to now)
            val nextAir = results.mapNotNull { it.time }.filter { it > now }.minOrNull()
            delay(minOf(REFRESH, nextAir?.minus(now) ?: REFRESH).coerceAtLeast(1L))
        }
    }

    private companion object { const val REFRESH = 15 * 60_000L }
}

internal fun CalendarItem.matchesNext(info: NextUpInfo): Boolean {
    if (!isPremiere) return false
    val ordered = info.tvdbContext
    return if (ordered == null) season == info.season && episode == info.episode
        else airedTvdbId != null && airedTvdbId in ordered.episodeIds
}

internal data class PremiereOffers(
    val profile: Int,
    val source: String,
    val byAlias: Map<String, List<CalendarItem>>,
    val newSeries: List<Pair<CalendarItem, ContinueWatchingItem.NextUp>>
)

private suspend fun HomeViewModel.premiereOffers(
    airings: List<CalendarItem>, now: Long, library: List<LibraryEntry>, settled: ContinueWatchingRepository.SettledProgress,
    showUnaired: Boolean, dismissed: Set<String>
): PremiereOffers {
    val profile = settled.lease.profileId
    val source = settled.lease.source
    val entries = library.filter(LibraryEntry::isSavedCalendarSeries)
    val libraryAliases = buildMap { for (entry in entries) for (alias in entry.seriesAliases()) put(alias, entry) }
    val rows = airings.filter {
        val date = it.time ?: LocalDate.ofEpochDay(it.day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        date in (now - 7 * DAY_MS)..(now + if (showUnaired) 7 * DAY_MS else 0L)
    }
    val byAlias = mutableMapOf<String, MutableList<CalendarItem>>()
    val newShows = mutableMapOf<String, Pair<LibraryEntry, CalendarItem>>()
    for (row in rows) {
        val entry = row.seriesAliases.firstNotNullOfOrNull(libraryAliases::get)
        for (id in row.seriesAliases + entry?.seriesAliases().orEmpty()) byAlias.getOrPut(id) { mutableListOf() }.add(row)
        if (row.season == 1 && entry != null) newShows[entry.id] = entry to row
    }
    val projection = continueWatchingRepository.projection.value
    if (newShows.isEmpty() || profile != profileManager.activeProfileId.value ||
        projection == null || projection.profileId != profile || projection.source != source) return PremiereOffers(profile, source, byAlias, emptyList())
    val started = buildSet {
        addAll(settled.seeds.map { it.contentId })
        addAll(settled.items.map { it.contentId })
        addAll(settled.watched.filter { it.episode != null }.map { it.contentId })
        addAll(projection.completed.keys)
        addAll(projection.members.keys)
        addAll(projection.hiddenByProvider)
        addAll(projection.removals.keys)
        addAll(dismissed)
        if (source == WatchProgressSource.NUVIO_SYNC.name) {
            addAll(watchedHistory?.getAllItems(profile).orEmpty().filter { it.episode != null }.map { it.contentId })
        } else addAll(watchProgressRepository.cachedWatchedShowIds(profile))
    }
    val cards = newShows.values.mapNotNull { (entry, row) ->
        if ((row.seriesAliases + entry.seriesAliases()).any { it in started || watchProgressRepository.isDroppedShow(it) }) return@mapNotNull null
        val card = firstPremiereCard(entry, row, now) ?: return@mapNotNull null
        row to card
    }
    return PremiereOffers(profile, source, byAlias, cards)
}

private const val DAY_MS = 86_400_000L

private suspend fun HomeViewModel.firstPremiereCard(entry: LibraryEntry, row: CalendarItem, now: Long): ContinueWatchingItem.NextUp? {
    // Schedule coordinates identify an airing. Only ReSeq's episode catalogue can supply the playable video ID.
    val seed = WatchProgress(entry.id, entry.type, entry.name, entry.poster, entry.background, entry.logo,
        entry.id, null, null, null, 0L, 0L, 0L, addonBaseUrl = entry.addonBaseUrl)
    val meta = resolveCwMeta(seed)?.takeUnless { it.tvdbPending } ?: return null
    return resolvedFirstPremiere(appContext, entry, row, meta, now)
}

internal suspend fun resolvedFirstPremiere(appContext: android.content.Context, entry: LibraryEntry, row: CalendarItem,
    meta: CwMetaSummary, now: Long): ContinueWatchingItem.NextUp? {
    if (row.season != 1 || !row.isPremiere || meta.tvdbPending) return null
    val videos = meta.videos.map { it.asTvdbVideo() }
    val choice = SeriesNextToWatch(appContext).resolve(entry.id, entry.type, entry.name, videos, meta.tvdbOrder,
        null, emptyMap(), emptySet(), false) { emptyMap() }
    val video = videos.firstOrNull { it.id == choice.nextVideoId && it.season == choice.nextSeason &&
        it.episode == choice.nextEpisode && it.hasResolvedSource } ?: return null
    val date = LocalDate.ofEpochDay(row.day)
    val at = row.time ?: date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val info = NextUpInfo(contentId = entry.id, contentType = entry.type, name = entry.name, poster = entry.poster ?: meta.poster,
        backdrop = entry.background ?: meta.backdropUrl, logo = entry.logo ?: meta.logo, videoId = video.id,
        season = video.season ?: return null, episode = video.episode ?: return null, episodeTitle = video.title,
        episodeDescription = video.overview?.takeIf(String::isNotBlank) ?: meta.description ?: entry.description,
        thumbnail = video.thumbnail, released = video.released ?: date.toString(), hasAired = at <= now,
        airDateLabel = if (at > now) formatEpisodeAirDateLabel(date) else null,
        lastWatched = 0L, sortTimestamp = if (at <= now) at else 0L, releaseTimestamp = at, isReleaseAlert = at <= now, isPremiere = true,
        seedSeason = 1, seedEpisode = 0, displaySeason = video.displaySeason, displayEpisode = video.displayEpisode,
        tvdbEpisodeId = video.episodeIdentity?.trackingEpisodeId, tvdbContext = video.tvdbPlaybackContext())
    if (!row.matchesNext(info)) return null
    val card = ContinueWatchingItem.NextUp(info)
    return if (meta.tvdbOrder) projectTvdbContinueWatching(card, videos) as? ContinueWatchingItem.NextUp else card
}

internal fun applyPremieres(
    original: Pair<List<ContinueWatchingItem>, List<ContinueWatchingItem>>,
    suggestions: PremiereOffers,
    mode: ContinueWatchingSortMode
): Pair<List<ContinueWatchingItem>, List<ContinueWatchingItem>> {
    fun mark(item: ContinueWatchingItem): ContinueWatchingItem {
        if (item !is ContinueWatchingItem.NextUp || item.chooseEpisode || item.shufflePlayback) return item
        return if (suggestions.byAlias[item.info.contentId].orEmpty().any { it.matchesNext(item.info) })
            item.copy(info = item.info.copy(isPremiere = true)) else item
    }
    val current = original.first + original.second
    val present = current.mapTo(mutableSetOf()) { if (it is ContinueWatchingItem.NextUp) it.info.contentId else (it as ContinueWatchingItem.InProgress).progress.contentId }
    val occupiedAirings = present.flatMapTo(mutableSetOf()) { suggestions.byAlias[it].orEmpty() }
    val additions = suggestions.newSeries.filter { (row, card) ->
        card.info.contentId !in present && row !in occupiedAirings && row.seriesAliases.none(present::contains)
    }.map { it.second }
    return if (additions.isEmpty()) original.first.map(::mark) to original.second.map(::mark)
        else splitUpcomingItems(sortContinueWatchingItems(current.map(::mark) + additions, mode), mode)
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun HomeViewModel.withPremiereCards(base: StateFlow<HomeUiState>, feed: HomePremiereFeed): StateFlow<HomeUiState> {
    val scopedLibrary = profileManager.resolvedActiveProfileId.flatMapLatest { id ->
        combine(libraryRepository.libraryItems, tvdbOrderStore?.selectionChanges(id) ?: flowOf(Unit)) { entries, _ -> id to entries }
    }
    val offers = combine(homeContentActive, initialCwResolved, layoutPreferenceDataStore.continueWatchingEnabled,
        watchProgressRepository.observeRemoteProgressLoaded()) { a, ready, enabled, historyReady ->
        a && ready && enabled && historyReady
    }.distinctUntilChanged().flatMapLatest { active ->
        if (!active) flowOf(null) else combine(feed.observe(), scopedLibrary,
            continueWatchingRepository.settledProgress, layoutPreferenceDataStore.showUnairedNextUp, traktSettingsDataStore.dismissedNextUpKeys
        ) { clock, library, settled, unaired, dismissed ->
            try {
                if (library.first != settled.lease.profileId) null
                else premiereOffers(clock.first, clock.second, library.second, settled, unaired, dismissed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("HomePremieres", "Premiere lookup unavailable", error)
                null
            }
        }.onStart { emit(null) }
    }.flowOn(Dispatchers.IO)
    val rows = base.map { it.continueWatchingItems to it.upcomingItems }.distinctUntilChanged()
    val decorated = combine(rows, offers, layoutPreferenceDataStore.continueWatchingSortMode) { original, suggestions, mode ->
        val lease = continueWatchingRepository.projection.value?.lease
        if (suggestions == null || suggestions.profile != profileManager.activeProfileId.value ||
            lease == null || suggestions.profile != lease.profileId || suggestions.source != lease.source) return@combine null
        val updated = applyPremieres(original, suggestions, mode)
        Triple(original, suggestions, updated)
    }.flowOn(Dispatchers.Default).onStart { emit(null) }
    return combine(base, decorated) { state, update ->
        if (update == null || !state.continueWatchingEnabled || update.second.profile != profileManager.activeProfileId.value ||
            update.second.source != continueWatchingRepository.projection.value?.source ||
            update.first != (state.continueWatchingItems to state.upcomingItems)) state
        else state.copy(continueWatchingItems = update.third.first, upcomingItems = update.third.second)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), base.value)
}
