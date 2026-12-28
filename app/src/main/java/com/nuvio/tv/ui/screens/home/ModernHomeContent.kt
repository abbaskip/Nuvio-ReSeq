@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class,
    kotlinx.coroutines.FlowPreview::class
)

package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.components.LocalMediaCardSizes
import com.nuvio.tv.ui.screens.tvmix.CatalogMixSource

import com.nuvio.tv.ui.navigation.LocalMoviesShortcutFocus
import com.nuvio.tv.ui.navigation.LocalTopNavigationHeroFocus
import com.nuvio.tv.ui.navigation.LocalTopRootBack
import com.nuvio.tv.ui.navigation.LocalTopNavigationOverlayHeight
import com.nuvio.tv.ui.navigation.ReportTopNavigationBrowsing
import com.nuvio.tv.ui.navigation.LocalTopNavigationContentGutter
import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import com.nuvio.tv.core.player.LocalBackgroundTrailerController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.metrics.performance.PerformanceMetricsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import coil3.request.CachePolicy
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import kotlin.math.abs
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.nuvio.tv.R
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.domain.model.BackgroundMode
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import com.nuvio.tv.domain.model.FocusedPosterTrailerPlaybackTarget
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.launcher.showAppRowArtwork
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.ContinueWatchingOptionsDialog
import com.nuvio.tv.ui.components.artwork.ArtworkBackgroundSpec
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.ui.util.LocalRecompositionHighlighterEnabled
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.StableRef
import com.nuvio.tv.ui.util.asStable
import com.nuvio.tv.ui.util.recompositionHighlighter
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Height of the wide card as a fraction of its width, matching the 2.5:1 shape of the mobile card.
private const val WIDE_CARD_HEIGHT_RATIO = 0.4f

private val FeaturedActionsHeight = 44.dp

// The menu floats over the same canvas as the sidebar. Use the space below the
// posters for the featured buttons before taking any space from the title.
internal fun modernRowsHeight(
    normalHeight: Dp,
    rowBottom: Dp?,
    showingFeatured: Boolean,
    lastRow: Boolean
): Dp {
    if (!showingFeatured && !lastRow) return normalHeight
    val minimum = (rowBottom ?: 0.dp) + 16.dp
    return (normalHeight - FeaturedActionsHeight).coerceIn(minimum.coerceAtMost(normalHeight), normalHeight)
}

private class ItemIdentitySnapshot(
    var byRow: Map<String, StableList<String>> = emptyMap()
)

internal fun findRelocatedItemIndex(
    previousIdentities: List<String>?,
    currentIdentities: List<String>,
    storedIndex: Int?
): Int? {
    if (storedIndex == null) return null
    val previousIdentity = previousIdentities?.getOrNull(storedIndex) ?: return null
    return currentIdentities.indexOf(previousIdentity).takeIf { it >= 0 }
}

@Composable
fun ModernHomeContent(
    uiState: HomeUiState,
    modernPresentation: ModernHomePresentationState = ModernHomePresentationState(),
    focusState: HomeScreenFocusState,
    // Taken as State: enrichment changes on most focus moves, and taking the values as
    // parameters recomposed all of the home content each time instead of only the hero state.
    enrichingItemId: State<String?>,
    enrichedPreviews: State<Map<String, MetaPreview>>,
    trailerPreviewUrls: Map<String, String> = emptyMap(),
    trailerPreviewAudioUrls: Map<String, String> = emptyMap(),
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingDetails: (ContinueWatchingItem) -> Unit = { item ->
        onNavigateToDetail(item.contentId(), item.contentType(), "")
    },
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit = {},
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit = {},
    showContinueWatchingManualPlayOption: Boolean = false,
    onRequestTrailerPreview: (String, String, String?, String) -> Unit,
    onLoadMoreCatalog: (String, String, String) -> Unit,
    onRemoveContinueWatching: (String, Int?, Int?, Boolean) -> Unit,
    onMarkContinueWatchingWatched: (ContinueWatchingItem) -> Unit = {},
    isCatalogItemWatched: (MetaPreview) -> Boolean = { false },
    onCatalogItemLongPress: (MetaPreview, String, CatalogMixSource?) -> Unit = { _, _, _ -> },
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    onItemFocus: (MetaPreview) -> Unit = {},
    onPreloadAdjacentItem: (MetaPreview) -> Unit = {},
    onSaveFocusState: (Int, Int, String?, Map<String, String>, Map<String, Int>, Map<String, String>, Int, Int) -> Unit,
    onFocusedRowKeyChanged: (String?) -> Unit = {},
    scrollToTopTrigger: Int = 0,
    onRequestLazyCatalogLoad: (String) -> Unit = {},
    onRowItemFocusedCallback: (String, Int, Boolean) -> Unit = { _, _, _ -> },
    blockLeftOnFirstExpandedItem: Boolean = false,
    featuredItem: MetaPreview? = null,
    preferFeaturedOnEntry: Boolean = false,
    onOpenFlickPick: (() -> Unit)? = null,
    onPlayFeatured: ((MetaPreview) -> Unit)? = null,
    onRequestFeaturedTrailer: (MetaPreview) -> Unit = {},
    onFeaturedRotationAllowed: (Boolean) -> Unit = {},
    artworkStartInset: Dp = 0.dp
) {
    val onRowItemFocusedPassedDown = rememberUpdatedState(onRowItemFocusedCallback)
    val defaultBringIntoViewSpec = LocalBringIntoViewSpec.current
    val sidebarExpanded = LocalSidebarExpanded.current
    val isSidebarExpanded = remember(sidebarExpanded) { derivedStateOf { sidebarExpanded } }
    val lifecycleOwner = LocalLifecycleOwner.current
    val useLandscapePosters = uiState.modernLandscapePostersEnabled
    val alwaysShowLandscapeClearlogo = uiState.alwaysShowLandscapeClearlogo
    val fullScreenBackdrop = uiState.modernHeroFullScreenBackdropEnabled
    val backgroundMode = uiState.homeBackgroundMode
    val trailerPlaybackTarget = uiState.focusedPosterBackdropTrailerPlaybackTarget
    val effectiveAutoplayEnabled =
        uiState.focusedPosterBackdropTrailerEnabled &&
            (useLandscapePosters || uiState.focusedPosterBackdropExpandEnabled)
    val landscapeExpandedCardMode =
        useLandscapePosters &&
            effectiveAutoplayEnabled &&
            trailerPlaybackTarget == FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD
    val effectiveExpandEnabled =
        (uiState.focusedPosterBackdropExpandEnabled && !useLandscapePosters) ||
            landscapeExpandedCardMode
    val shouldActivateFocusedPosterFlow =
        effectiveExpandEnabled ||
            (effectiveAutoplayEnabled &&
                trailerPlaybackTarget != FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD)
    val deviceRows = com.nuvio.tv.launcher.LocalApps.current.rows
    val focusedShortcut = remember { mutableStateOf<com.nuvio.tv.launcher.TvTile?>(null) }
    val presentation = remember(modernPresentation, deviceRows) {
        if (deviceRows.none { it.first >= -1 }) return@remember modernPresentation
        val original = modernPresentation.rows.list
        val prefix = original.takeWhile {
            it.key == MODERN_CONTINUE_WATCHING_ROW_KEY || it.key == MODERN_UPCOMING_ROW_KEY
        }.size
        // Keep lazy indices, D-pad boundaries and saved row keys in the same coordinate system.
        val inserts = deviceRows.filter { it.first >= -1 }.groupBy { (slot, _) ->
            if (slot < 0) 0 else prefix + slot.coerceAtMost(original.size - prefix)
        }
        val rows = buildList {
            for (index in 0..original.size) {
                inserts[index]?.forEach { (_, feed) ->
                    add(HeroCarouselRow("device:" + feed.key, feed.title, -3, com.nuvio.tv.ui.util.StableList()))
                }
                original.getOrNull(index)?.let { add(it) }
            }
        }
        modernPresentation.copy(rows = rows.asStable(), lookups = buildCarouselRowLookups(rows))
    }
    val carouselRows = presentation.rows

    val hasCollections = remember(uiState.homeRows) {
        uiState.homeRows.any { it is HomeRow.CollectionRow }
    }
    val hasCatalogs = uiState.catalogRows.isNotEmpty()
    if (featuredItem == null && onOpenFlickPick == null && deviceRows.isEmpty() && hasCollections && !hasCatalogs && uiState.installedAddonsCount > 0 && uiState.isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator()
        }
        return
    }

    if (carouselRows.list.isEmpty() && featuredItem == null && onOpenFlickPick == null) {
        if (uiState.heroSectionEnabled && uiState.heroItems.isNotEmpty()) {
            Box(modifier = Modifier.fillMaxSize()) {
                com.nuvio.tv.ui.components.HeroCarousel(
                    items = uiState.heroItems.asStable(),
                    showImdbRatings = uiState.homeImdbRatingsVisibility.showRatings,
                    descriptionAutoScrollEnabled = uiState.heroDescriptionAutoScrollEnabled,
                    onItemClick = { item ->
                        onNavigateToDetail(item.id, item.apiType, "")
                    },
                    onItemFocus = { item -> onItemFocus(item) }
                )
            }
        }
        return
    }

    val carouselLookups = presentation.lookups
    val rowIndexByKey = carouselLookups.rowIndexByKey
    val rowByKey = carouselLookups.rowByKey
    val rowKeyByGlobalRowIndex = carouselLookups.rowKeyByGlobalRowIndex
    val activeRowKeys = carouselLookups.activeRowKeys
    val activeCatalogItemIds = carouselLookups.activeCatalogItemIds

    val verticalRowListState = rememberLazyListState(
        initialFirstVisibleItemIndex = focusState.verticalScrollIndex,
        initialFirstVisibleItemScrollOffset = focusState.verticalScrollOffset
    )
    val isVerticalRowsScrollingState = remember(verticalRowListState) {
        derivedStateOf { verticalRowListState.isScrollInProgress }
    }

    val rowListStates = remember { mutableStateMapOf<String, LazyListState>() }
    val loadMoreRequestedTotals = remember { mutableStateMapOf<String, Int>() }

    val focusedItemByRow = remember { mutableStateMapOf<String, Int>() }
    val itemIdentitySnapshot = remember { ItemIdentitySnapshot() }
    val stableFocusedItemByRow = remember { StableRef<MutableMap<String, Int>>(focusedItemByRow) }
    val stableRowListStates = remember { StableRef<MutableMap<String, LazyListState>>(rowListStates) }
    val stableLoadMoreRequestedTotals = remember { StableRef<MutableMap<String, Int>>(loadMoreRequestedTotals) }
    // Every focus move writes focusedItemByRow, so reading it observably here recomposed this
    // whole composable on each D-pad press. The restore below only cares whether the map is still
    // empty when this runs, and the map is never cleared, so the read does not need observing.
    if (focusState.hasSavedFocus && Snapshot.withoutReadObservation { focusedItemByRow.isEmpty() }) {
        // Every row is saved, so restore every row, not only the one that held focus.
        val rowsByKey = carouselRows.list.associateBy { it.key }
        focusState.focusedItemKeyByRow.forEach { (rowKey, savedItemKey) ->
            if (savedItemKey.isBlank()) return@forEach
            val row = rowsByKey[rowKey] ?: return@forEach
            val itemIndex = row.items.list.indexOfFirst { it.key == savedItemKey }
            if (itemIndex >= 0) focusedItemByRow[rowKey] = itemIndex
        }
    }

    val focusHolder = remember {
        object {
            var activeRowKey: String? = null
            var activeItemIndex: Int = 0
        }
    }
    val activeRowKey = remember { mutableStateOf<String?>(null) }
    val activeItemIndex = remember { mutableIntStateOf(0) }
    var initialAutoSelectedKey by remember { mutableStateOf<String?>(null) }
    val pendingRowFocusKey = remember { mutableStateOf<String?>(null) }
    val pendingRowFocusIndex = remember { mutableStateOf<Int?>(null) }
    val pendingRowFocusNonce = remember { mutableIntStateOf(0) }
    val restoredFromSavedState = remember { mutableStateOf(false) }
    val optionsItem = remember { mutableStateOf<ContinueWatchingItem?>(null) }
    val lastFocusedContinueWatchingIndex = remember { mutableIntStateOf(-1) }
    val lastHeroNavigationAtMs = remember { mutableLongStateOf(0L) }
    val isFastScrolling = remember { mutableStateOf(false) }
    val isRapidHorizontalNav = remember { mutableStateOf(false) }
    val focusedCatalogSelection = remember { mutableStateOf<FocusedCatalogSelection?>(null) }
    var lastRequestedTrailerFocusKey by remember { mutableStateOf<String?>(null) }
    val expandedCatalogFocusKey = remember { mutableStateOf<String?>(null) }
    val focusedHeroMediaNonce = remember { mutableIntStateOf(0) }
    var endedCollectionHeroVideoPlaybackKey by remember { mutableStateOf<String?>(null) }
    var endedHeroTrailerFocusKey by remember { mutableStateOf<String?>(null) }
    val expansionInteractionNonce = remember { mutableIntStateOf(0) }

    // Only sidebar navigation rewinds the row. A playing hero handles Back below.
    val backOpensTopMenu = LocalTopRootBack.current != null
    val backScrollScope = rememberCoroutineScope()
    val contentHasFocus = remember { mutableStateOf(false) }
    ReportTopNavigationBrowsing(contentHasFocus)
    val featuredActionFocus = remember { FocusRequester() }
    val topNavigationHeroFocus = LocalTopNavigationHeroFocus.current
    var browsedSection by rememberSaveable { mutableStateOf(false) }
    var featuredButtonsFocused by remember { mutableStateOf(false) }
    var featuredTrailerEnded by remember(featuredItem?.id) { mutableStateOf(false) }
    val showFeatured = remember(featuredItem, preferFeaturedOnEntry, isSidebarExpanded, topNavigationHeroFocus) {
        derivedStateOf {
            featuredItem != null && topNavigationHeroFocus?.returnToRows != true &&
                (featuredButtonsFocused || !contentHasFocus.value ||
                isSidebarExpanded.value || preferFeaturedOnEntry && !browsedSection)
        }
    }
    val playFeaturedTrailer = featuredButtonsFocused && !sidebarExpanded && uiState.focusedPosterBackdropTrailerEnabled
    val allowRotation = topNavigationHeroFocus?.returnToRows != true &&
        (!contentHasFocus.value || !browsedSection) && !featuredButtonsFocused
    val reportRotation by rememberUpdatedState(onFeaturedRotationAllowed)
    LaunchedEffect(allowRotation) { reportRotation(allowRotation) }
    LaunchedEffect(featuredItem?.id, playFeaturedTrailer) {
        if (playFeaturedTrailer && featuredItem != null) onRequestFeaturedTrailer(featuredItem)
        else featuredTrailerEnded = false
    }
    val shouldRewindRow = remember(backOpensTopMenu) {
        derivedStateOf {
            if (backOpensTopMenu || !contentHasFocus.value) return@derivedStateOf false
            val rowKey = activeRowKey.value ?: return@derivedStateOf false
            val itemIndex = focusedItemByRow[rowKey] ?: 0
            itemIndex > 0
        }
    }
    IsolatedReadScope {
        BackHandler(enabled = shouldRewindRow.value) {
            val rowKey = activeRowKey.value ?: return@BackHandler
            val listState = rowListStates[rowKey]
            focusedItemByRow[rowKey] = 0
            pendingRowFocusKey.value = rowKey
            pendingRowFocusIndex.value = 0
            pendingRowFocusNonce.intValue++
            backScrollScope.launch {
                listState?.scrollToItem(0, 0)
            }
        }
    }

    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > 0) {
            verticalRowListState.scrollToItem(0, 0)
        }
    }

    val currentView = LocalView.current
    val metricsHolder = PerformanceMetricsState.getHolderForHierarchy(currentView)
    LaunchedEffect(verticalRowListState) {
        snapshotFlow { verticalRowListState.isScrollInProgress }
            .collect { scrolling ->
                metricsHolder.state?.putState("HomeScrolling", scrolling.toString())
            }
    }
    val currentEnrichingItemId by rememberUpdatedState(enrichingItemId)
    LaunchedEffect(Unit) {
        snapshotFlow { currentEnrichingItemId.value != null }
            .collect { enriching ->
                metricsHolder.state?.putState("HeroEnriching", enriching.toString())
            }
    }

    // Both effects restart when the settled selection or scroll state changes. Hosting them in their
    // own scope keeps those changes from recomposing the whole home content on every focus move.
    IsolatedReadScope {
        LaunchedEffect(
            focusedCatalogSelection.value?.focusKey,
            expansionInteractionNonce.intValue,
            shouldActivateFocusedPosterFlow,
            trailerPlaybackTarget,
            uiState.focusedPosterBackdropExpandDelaySeconds,
            verticalRowListState.isScrollInProgress,
            // Re-run when the sidebar takes/returns focus so a pending expand cannot
            // complete while the user is on the Home button (#2815).
            isSidebarExpanded.value
        ) {
            // Always clear first so sidebar open / selection change collapses immediately.
            expandedCatalogFocusKey.value = null
            endedHeroTrailerFocusKey = null
            if (!shouldActivateFocusedPosterFlow) return@LaunchedEffect
            if (isSidebarExpanded.value) return@LaunchedEffect
            if (verticalRowListState.isScrollInProgress) return@LaunchedEffect
            val selection = focusedCatalogSelection.value ?: return@LaunchedEffect
            if (selection.payload !is ModernPayload.Catalog) return@LaunchedEffect
            val expansionDelayMs = (uiState.focusedPosterBackdropExpandDelaySeconds.coerceAtLeast(0) * 1000L).coerceAtLeast(150L)
            delay(expansionDelayMs)
            if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
            if (shouldActivateFocusedPosterFlow &&
                !isSidebarExpanded.value &&
                !verticalRowListState.isScrollInProgress &&
                focusedCatalogSelection.value?.focusKey == selection.focusKey
            ) {
                expandedCatalogFocusKey.value = selection.focusKey
            }
        }

        LaunchedEffect(
            focusedCatalogSelection.value?.focusKey,
            effectiveAutoplayEnabled,
            verticalRowListState.isScrollInProgress
        ) {
            if (!effectiveAutoplayEnabled) {
                lastRequestedTrailerFocusKey = null
                return@LaunchedEffect
            }
            if (verticalRowListState.isScrollInProgress) return@LaunchedEffect
            val selection = focusedCatalogSelection.value ?: run {
                lastRequestedTrailerFocusKey = null
                return@LaunchedEffect
            }
            val payload = selection.payload as? ModernPayload.Catalog ?: run {
                lastRequestedTrailerFocusKey = null
                return@LaunchedEffect
            }
            if (selection.focusKey == lastRequestedTrailerFocusKey) return@LaunchedEffect
            delay(150)
            if (focusedCatalogSelection.value?.focusKey != selection.focusKey) return@LaunchedEffect
            onRequestTrailerPreview(
                payload.itemId,
                payload.trailerTitle,
                payload.trailerReleaseInfo,
                payload.trailerApiType
            )
            lastRequestedTrailerFocusKey = selection.focusKey
        }
    }

    val currentItemIdentitiesByRow = carouselLookups.itemIdentitiesByRow.map
    if (itemIdentitySnapshot.byRow !== currentItemIdentitiesByRow) {
        // Runs when the rows change, not when focus does: reading focusedItemByRow observably here
        // would subscribe this whole composable to every focus move.
        Snapshot.withoutReadObservation {
            currentItemIdentitiesByRow.forEach { (rowKey, currentIdentities) ->
                val storedIndex = focusedItemByRow[rowKey]
                val relocatedIndex = findRelocatedItemIndex(
                    previousIdentities = itemIdentitySnapshot.byRow[rowKey]?.list,
                    currentIdentities = currentIdentities.list,
                    storedIndex = storedIndex
                )
                if (relocatedIndex != null && relocatedIndex != storedIndex) {
                    focusedItemByRow[rowKey] = relocatedIndex
                    // The hero reads its own index, synced by an effect keyed on the row size, so it
                    // would land a frame late and show whatever took the old index meanwhile.
                    if (rowKey == activeRowKey.value) {
                        focusHolder.activeItemIndex = relocatedIndex
                        activeItemIndex.intValue = relocatedIndex
                        rowListStates[rowKey]?.let { state ->
                            if (relocatedIndex < state.firstVisibleItemIndex ||
                                (relocatedIndex == state.firstVisibleItemIndex && state.firstVisibleItemScrollOffset > 0)
                            ) {
                                state.requestScrollToItem(relocatedIndex)
                            }
                        }
                    }
                    // Focus restored on return can still be waiting for its card, as when playback
                    // returns to Home before Continue Watching moves the watched card to the front.
                    if (pendingRowFocusKey.value == rowKey && pendingRowFocusIndex.value == storedIndex) {
                        pendingRowFocusIndex.value = relocatedIndex
                        pendingRowFocusNonce.intValue++
                    }
                }
            }
        }
        itemIdentitySnapshot.byRow = currentItemIdentitiesByRow
    }

    LaunchedEffect(carouselRows, focusState.hasSavedFocus) {
        rowListStates.keys.retainAll(activeRowKeys)
        loadMoreRequestedTotals.keys.retainAll(activeRowKeys)
        val staleSelection = focusedCatalogSelection.value?.let { selection ->
            when (val payload = selection.payload) {
                is ModernPayload.Catalog -> !payload.itemId.startsWith("__placeholder_") && payload.itemId !in activeCatalogItemIds.set
                is ModernPayload.CollectionFolder -> carouselRows.list.none { row ->
                    row.items.list.any { item ->
                        (item.payload as? ModernPayload.CollectionFolder)?.focusKey == selection.focusKey
                    }
                }
                is ModernPayload.ContinueWatching -> true
            }
        } ?: false
        if (staleSelection) {
            focusedCatalogSelection.value = null
            expandedCatalogFocusKey.value = null
        }
        val currentSelection = focusedCatalogSelection.value
        val currentCatalogPayload = currentSelection?.payload as? ModernPayload.Catalog
        if (currentSelection != null && currentCatalogPayload != null && currentCatalogPayload.itemId.startsWith("__placeholder_")) {
            val activeKey = focusHolder.activeRowKey
            val activeIdx = focusHolder.activeItemIndex
            val activeRow = activeKey?.let { rowByKey.map[it] }
            val realItem = activeRow?.items?.list?.getOrNull(activeIdx)
            val realPayload = realItem?.payload as? ModernPayload.Catalog
            if (realPayload != null && !realPayload.itemId.startsWith("__placeholder_")) {
                focusedCatalogSelection.value = FocusedCatalogSelection(
                    focusKey = realPayload.focusKey,
                    payload = realPayload
                )
                lastRequestedTrailerFocusKey = null
                expandedCatalogFocusKey.value = null
            }
        }

        carouselRows.list.forEach { row ->
            if (row.items.list.isNotEmpty() && row.key !in focusedItemByRow) {
                focusedItemByRow[row.key] = 0
            }
        }

        if (!restoredFromSavedState.value && focusState.hasSavedFocus) {
            val savedRowKey = focusState.focusedRowKey ?: when {
                focusState.focusedRowIndex == -1 && uiState.continueWatchingEnabled && uiState.continueWatchingItems.isNotEmpty() -> "continue_watching"
                focusState.focusedRowIndex >= 0 -> rowKeyByGlobalRowIndex.map[focusState.focusedRowIndex]
                else -> null
            }

            val resolvedRow = savedRowKey?.let { rowByKey.map[it] } ?: carouselRows.list.firstOrNull()
            if (resolvedRow != null) {
                val savedItemKey = focusState.focusedItemKeyByRow[resolvedRow.key]
                val resolvedIndex = if (savedItemKey != null) {
                    resolvedRow.items.list.indexOfFirst { it.key == savedItemKey }.coerceAtLeast(0)
                } else {
                    focusState.focusedItemIndex
                        .coerceAtLeast(0)
                        .coerceAtMost((resolvedRow.items.list.size - 1).coerceAtLeast(0))
                }

                focusHolder.activeRowKey = resolvedRow.key
                focusHolder.activeItemIndex = resolvedIndex
                activeRowKey.value = resolvedRow.key
                activeItemIndex.intValue = resolvedIndex
                focusedItemByRow[resolvedRow.key] = resolvedIndex
                pendingRowFocusKey.value = resolvedRow.key
                pendingRowFocusIndex.value = resolvedIndex
                pendingRowFocusNonce.intValue++
                restoredFromSavedState.value = true
                return@LaunchedEffect
            }
        }

        val hadActiveRow = focusHolder.activeRowKey != null
        val existingActive = focusHolder.activeRowKey?.let { rowByKey[it] }
        val firstRow = carouselRows.list.firstOrNull()

        val resolvedActive = when {
            existingActive != null -> existingActive
            hadActiveRow -> null // Wait for data to reappear
            else -> firstRow.takeUnless { preferFeaturedOnEntry && !browsedSection }
        }

        if (resolvedActive != null) {
            val resolvedIndex = focusedItemByRow[resolvedActive.key]
                ?.coerceIn(0, (resolvedActive.items.size - 1).coerceAtLeast(0))
                ?: 0
            focusHolder.activeRowKey = resolvedActive.key
            focusHolder.activeItemIndex = resolvedIndex
            activeRowKey.value = resolvedActive.key
            activeItemIndex.intValue = resolvedIndex
            focusedItemByRow[resolvedActive.key] = resolvedIndex
            if (!focusState.hasSavedFocus && !hadActiveRow && !preferFeaturedOnEntry) {
                initialAutoSelectedKey = resolvedActive.key
                pendingRowFocusKey.value = resolvedActive.key
                pendingRowFocusIndex.value = resolvedIndex
                pendingRowFocusNonce.intValue++
            }
        }

        if (!restoredFromSavedState.value && carouselRows.list.isNotEmpty()) {
            restoredFromSavedState.value = true
        }
    }

    LaunchedEffect(focusState.verticalScrollIndex, focusState.verticalScrollOffset) {
        val targetIndex = focusState.verticalScrollIndex
        val targetOffset = focusState.verticalScrollOffset
        if (verticalRowListState.firstVisibleItemIndex == targetIndex &&
            verticalRowListState.firstVisibleItemScrollOffset == targetOffset
        ) {
            return@LaunchedEffect
        }
        if (targetIndex > 0 || targetOffset > 0) {
            verticalRowListState.scrollToItem(targetIndex, targetOffset)
        }
    }

    // These derive from each other inside the derivations instead of through remember keys, so
    // nothing here reads them during composition of this whole function. The focused row and item
    // change on every D-pad press, and reading them here used to recompose all of the home content.
    val activeRowState = remember(carouselRows, rowByKey) {
        derivedStateOf {
            val activeKey = activeRowKey.value
            if (activeKey == null) null
            else rowByKey[activeKey]
        }
    }
    val clampedActiveItemIndexState = remember(activeRowState) {
        derivedStateOf {
            activeRowState.value?.let { row ->
                activeItemIndex.intValue.coerceIn(0, (row.items.size - 1).coerceAtLeast(0))
            } ?: 0
        }
    }
    // Written from the scope below the same way rememberUpdatedState would be, for the dispose save.
    val latestActiveRowHolder = remember { mutableStateOf<HeroCarouselRow?>(null) }

    IsolatedReadScope {
        val activeRow = activeRowState.value

        LaunchedEffect(activeRow?.key, activeRow?.items?.size) {
            val row = activeRow ?: return@LaunchedEffect
            val savedIdx = focusedItemByRow[row.key] ?: 0
            val clampedIndex = savedIdx.coerceIn(0, (row.items.size - 1).coerceAtLeast(0))
            if (focusHolder.activeItemIndex != clampedIndex) {
                focusHolder.activeItemIndex = clampedIndex
                activeItemIndex.intValue = clampedIndex
            }
            focusedItemByRow[row.key] = clampedIndex
        }

        LaunchedEffect(lastHeroNavigationAtMs.longValue) {
            if (isRapidHorizontalNav.value) {
                delay(MODERN_HERO_RAPID_NAV_MS)
                isRapidHorizontalNav.value = false
            }
        }

        latestActiveRowHolder.value = activeRow
    }

    val latestCarouselRows by rememberUpdatedState(carouselRows)
    val latestVerticalRowListState by rememberUpdatedState(verticalRowListState)
    val latestRowIndexByKey = rememberUpdatedState(rowIndexByKey)
    val latestSavedScrollAnchors by rememberUpdatedState(focusState.catalogRowScrollAnchors)
    DisposableEffect(Unit) {
        onDispose {
            val row = latestActiveRowHolder.value
            val focusedRowKey = row?.key
            // Only save focus state if home screen actually had focus (focusedRowKey is not null)
            // This prevents saving invalid state like row -1 when sidebar was open
            if (focusedRowKey == null) {
                // Home screen didn't have focus, don't overwrite the saved state
                return@onDispose
            }
            
            val focusedRowIndex = focusedRowKey?.let { latestRowIndexByKey.value.map[it] } ?: -1
            val focusedItemIndex = activeItemIndex.intValue
            
            val focusedItemKeyByRow = latestCarouselRows
                .associate { rowState ->
                    val focusedIdx = focusedItemByRow[rowState.key] ?: 0
                    val itemKey = rowState.items.list.getOrNull(focusedIdx)?.key ?: ""
                    rowState.key to itemKey
                }

            val catalogRowScrollStates = latestCarouselRows
                .associate { rowState ->
                    val scrollIndex = rowListStates[rowState.key]?.firstVisibleItemIndex
                        ?: (focusedItemByRow[rowState.key] ?: 0)
                    rowState.key to scrollIndex
                }

            // A row not composed since the return has no state: keep the anchor it came back with.
            val liveRowKeys = latestCarouselRows.map { it.key }.toSet()
            val catalogRowScrollAnchors = latestSavedScrollAnchors.filterKeys { it in liveRowKeys } + latestCarouselRows
                .mapNotNull { rowState ->
                    val state = rowListStates[rowState.key] ?: return@mapNotNull null
                    // The card last measured there: an off-screen row is not re-measured when items land in front.
                    val anchorKey = (state.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.index == state.firstVisibleItemIndex }?.key as? String)
                        ?.takeIf { key -> rowState.items.list.any { it.key == key } }
                        ?: rowState.items.list.getOrNull(state.firstVisibleItemIndex)?.key
                        ?: return@mapNotNull null
                    rowState.key to anchorKey
                }
                .toMap()

            onSaveFocusState(
                latestVerticalRowListState.firstVisibleItemIndex,
                latestVerticalRowListState.firstVisibleItemScrollOffset,
                focusedRowKey,
                focusedItemKeyByRow,
                catalogRowScrollStates,
                catalogRowScrollAnchors,
                focusedRowIndex,
                focusedItemIndex
            )
        }
    }

    val portraitBaseWidth = uiState.posterCardWidthDp.dp
    val portraitBaseHeight = uiState.posterCardHeightDp.dp
    val portraitModernPosterScale = 1.08f
    val landscapeModernPosterScale = 1.34f
    val portraitCatalogCardWidth = portraitBaseWidth * 0.84f * portraitModernPosterScale
    val portraitCatalogCardHeight = portraitBaseHeight * 0.84f * portraitModernPosterScale
    val thumbnailWidth = LocalMediaCardSizes.current.thumbnailWidthDp.dp
    val landscapeCatalogCardWidth = thumbnailWidth * 1.24f * landscapeModernPosterScale
    val landscapeCatalogCardHeight = landscapeCatalogCardWidth / 1.77f
    // Poster style reuses the portrait catalog dimensions so its artwork matches the catalogs below it.
    val continueWatchingStyle = uiState.continueWatchingCardStyle
    val watchingSize = uiState.modernWatchingSize(thumbnailWidth)
    val continueWatchingCardWidth = watchingSize.width
    val continueWatchingCardHeight = watchingSize.height

    val localConfiguration = LocalConfiguration.current
    val screenWidth = localConfiguration.screenWidthDp.dp
    val screenHeight = localConfiguration.screenHeightDp.dp

    val backgroundTrailerController = LocalBackgroundTrailerController.current
    val topNavigationGutter = LocalTopNavigationContentGutter.current
    val rootBackgroundColor = NuvioTheme.colors.Background
    val tvLayout = com.nuvio.tv.ui.navigation.LocalTvLayoutPreferences.current
    val wallpaperEnabled = com.nuvio.tv.ui.wallpaper.LocalHomeWallpaper.current.source !=
        com.nuvio.tv.domain.model.WallpaperSource.NONE
    val appTileFocus = com.nuvio.tv.ui.wallpaper.LocalHomeAppTileFocus.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (preferFeaturedOnEntry && event.type == KeyEventType.KeyDown) browsedSection = true
                false
            }
            .drawBehind {
                if (backgroundMode == BackgroundMode.NORMAL && backgroundTrailerController?.isRenderingFor(HOME_HERO_TRAILER_OWNER) != true) drawRect(rootBackgroundColor)
            }
    ) {
            val posterCardCornerRadius = remember(uiState.posterCardCornerRadiusDp) { uiState.posterCardCornerRadiusDp.dp }
            val rowHorizontalPadding = topNavigationGutter ?: 52.dp

            val movieLabel = stringResource(R.string.type_movie)
            val seriesLabel = stringResource(R.string.type_series)
            val featuredPreview = remember(featuredItem, useLandscapePosters, uiState.showFullReleaseDate, movieLabel, seriesLabel) {
                featuredItem?.toCatalogHeroPreview(useLandscapePosters, movieLabel, seriesLabel, uiState.showFullReleaseDate)
            }
            val resolvedHeroState = remember(activeRowState, clampedActiveItemIndexState, enrichedPreviews, showFeatured, featuredPreview) {
                derivedStateOf {
                    if (showFeatured.value) return@derivedStateOf featuredPreview
                    val active = activeRowState.value?.items?.getOrNull(clampedActiveItemIndexState.value)
                        ?: return@derivedStateOf null
                    val enriched = active.metaPreview?.id?.let { enrichedPreviews.value[it] }
                    active.heroPreview.withEnrichment(enriched)
                }
            }

            val expandedFocusedSelectionState = remember {
                derivedStateOf {
                    focusedCatalogSelection.value
                        ?.takeIf { it.focusKey == expandedCatalogFocusKey.value }
                        ?.takeIf { it.payload is ModernPayload.Catalog }
                }
            }

            val heroTrailerUrlsState = remember(trailerPreviewUrls, trailerPreviewAudioUrls) {
                derivedStateOf {
                    val expandedFocusedSelection = expandedFocusedSelectionState.value
                        ?.takeIf { it.focusKey != endedHeroTrailerFocusKey }
                    val itemId = (expandedFocusedSelection?.payload as? ModernPayload.Catalog)?.itemId
                    val url = itemId?.let { trailerPreviewUrls[it] }
                    val audioUrl = itemId?.let { trailerPreviewAudioUrls[it] }
                    url to audioUrl
                }
            }
            // Derived so that this composable only recomposes when the collection video actually
            // changes. Reading focusedCatalogSelection directly here recomposed all of the home
            // content each time a catalog card settled focus, where both values stay null.
            val collectionHeroVideoUrlState = remember {
                derivedStateOf {
                    (focusedCatalogSelection.value?.payload as? ModernPayload.CollectionFolder)?.heroVideoUrl
                }
            }
            val collectionHeroVideoPlaybackKeyState = remember {
                derivedStateOf {
                    val focusKey = focusedCatalogSelection.value?.focusKey
                    val url = collectionHeroVideoUrlState.value?.takeIf { it.isNotBlank() }
                    if (focusKey != null && url != null) "$focusKey::${focusedHeroMediaNonce.intValue}::$url" else null
                }
            }
            val collectionHeroVideoUrl = collectionHeroVideoUrlState.value
            val collectionHeroVideoPlaybackKey = collectionHeroVideoPlaybackKeyState.value
            val isScrollStoppedState = remember(verticalRowListState) {
                derivedStateOf { !verticalRowListState.isScrollInProgress }
            }
            val shouldPlayCatalogHeroTrailerState = remember(
                isScrollStoppedState,
                effectiveAutoplayEnabled,
                trailerPlaybackTarget,
                heroTrailerUrlsState,
                isSidebarExpanded,
                isRapidHorizontalNav
            ) {
                derivedStateOf {
                    isScrollStoppedState.value &&
                        effectiveAutoplayEnabled &&
                        !isSidebarExpanded.value &&
                        !isRapidHorizontalNav.value &&
                        trailerPlaybackTarget != FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD &&
                        !heroTrailerUrlsState.value.first.isNullOrBlank()
                }
            }
            val shouldPlayCollectionHeroVideoState = remember(
                isScrollStoppedState,
                collectionHeroVideoUrl,
                collectionHeroVideoPlaybackKey,
                endedCollectionHeroVideoPlaybackKey,
                isSidebarExpanded
            ) {
                derivedStateOf {
                    isScrollStoppedState.value &&
                        !isSidebarExpanded.value &&
                        !collectionHeroVideoUrl.isNullOrBlank() &&
                        collectionHeroVideoPlaybackKey != null &&
                        endedCollectionHeroVideoPlaybackKey != collectionHeroVideoPlaybackKey
                }
            }
            val heroMediaDataState = remember(shouldPlayCollectionHeroVideoState, collectionHeroVideoUrl, heroTrailerUrlsState, collectionHeroVideoPlaybackKey) {
                derivedStateOf {
                    val shouldPlayCollectionHeroVideo = shouldPlayCollectionHeroVideoState.value
                    val (heroTrailerUrl, heroTrailerAudioUrl) = heroTrailerUrlsState.value
                    val url = if (shouldPlayCollectionHeroVideo) collectionHeroVideoUrl else heroTrailerUrl
                    val audioUrl = if (shouldPlayCollectionHeroVideo) null else heroTrailerAudioUrl
                    val playbackKey = if (shouldPlayCollectionHeroVideo) collectionHeroVideoPlaybackKey else heroTrailerUrl
                    Triple(url, audioUrl, playbackKey)
                }
            }
            val shouldPlayHeroTrailerState = remember(shouldPlayCatalogHeroTrailerState, shouldPlayCollectionHeroVideoState) {
                derivedStateOf { shouldPlayCatalogHeroTrailerState.value || shouldPlayCollectionHeroVideoState.value }
            }
            val heroMediaMutedState = remember(uiState.focusedPosterBackdropTrailerMuted) {
                derivedStateOf { uiState.focusedPosterBackdropTrailerMuted }
            }
            val featuredTrailerUrl = featuredItem?.id?.let { trailerPreviewUrls[it] }?.takeIf { it.isNotBlank() }
            val featuredAudioUrl = featuredItem?.id?.let { trailerPreviewAudioUrls[it] }
            val featuredTrailerKey = featuredTrailerUrl?.let { "featured:${featuredItem.id}:$it" }
            val displayedMediaKey = if (showFeatured.value) featuredTrailerKey.takeIf { playFeaturedTrailer && !featuredTrailerEnded } else heroMediaDataState.value.third
            var heroTrailerFirstFrameRendered by remember(displayedMediaKey) { mutableStateOf(false) }
            val latestPlayFeaturedTrailer by rememberUpdatedState(playFeaturedTrailer)
            val latestFeaturedMedia by rememberUpdatedState(Triple(featuredTrailerUrl, featuredAudioUrl, featuredTrailerKey))
            val latestFirstFrame by rememberUpdatedState(heroTrailerFirstFrameRendered)
            val latestFeaturedTrailerEnded by rememberUpdatedState(featuredTrailerEnded)

            val liveHeroSceneState = remember(
                resolvedHeroState,
                shouldPlayHeroTrailerState,
                heroMediaDataState,
                heroMediaMutedState,
                fullScreenBackdrop,
                wallpaperEnabled,
                showFeatured
            ) {
                derivedStateOf {
                    val preview = resolvedHeroState.value
                    val featured = showFeatured.value
                    val playFeatured = featured && latestPlayFeaturedTrailer && !latestFeaturedTrailerEnded && latestFeaturedMedia.first != null
                    val (heroMediaUrl, heroMediaAudioUrl, heroMediaPlaybackKey) =
                        if (playFeatured) latestFeaturedMedia else if (featured) Triple(null, null, null) else heroMediaDataState.value
                    ModernHeroSceneState(
                        heroBackdrop = preview?.heroBackdrop(wallpaperEnabled, featured),
                        preview = preview,
                        shouldPlayTrailer = if (featured) playFeatured else shouldPlayHeroTrailerState.value,
                        trailerFirstFrameRendered = latestFirstFrame,
                        trailerUrl = heroMediaUrl,
                        trailerAudioUrl = heroMediaAudioUrl,
                        trailerPlaybackKey = heroMediaPlaybackKey,
                        trailerMuted = heroMediaMutedState.value,
                        fullScreenBackdrop = fullScreenBackdrop,
                        retainTrailerFrameOnExit = !featured
                    )
                }
            }
            // Freeze only the visible card while scrolling. Keep trailer playback and the
            // current row snapshot live, even if the catalog is rebuilt during a scroll.
            val latestScene by rememberUpdatedState(liveHeroSceneState)
            val settledScene = remember { mutableStateOf<ModernHeroSceneState?>(null) }
            val navigating = remember(verticalRowListState) {
                derivedStateOf { verticalRowListState.isScrollInProgress || isRapidHorizontalNav.value }
            }
            LaunchedEffect(navigating) {
                snapshotFlow { if (navigating.value) null else latestScene.value }
                    .collect { if (it?.preview != null) settledScene.value = it }
            }
            val heroSceneStateLambda = remember(navigating, showFeatured) {
                {
                    val live = latestScene.value
                    val frozen = settledScene.value.takeIf { navigating.value && !showFeatured.value }
                    if (frozen == null) live
                    else live.copy(
                        preview = frozen.preview,
                        heroBackdrop = frozen.heroBackdrop
                    )
                }
            }
            val isFullScreenLambda = remember { { latestScene.value.fullScreenBackdrop } }

            val localDensity = LocalDensity.current
            val rowsViewportHeightFraction = if (useLandscapePosters) 0.49f else 0.52f
            val normalRowsHeight = screenHeight * rowsViewportHeightFraction
            val showingFeatured = showFeatured.value
            // Measure the leading row, including its heading, labels and focus inset.
            // A sliver of the next row is a preview, not the end of the list.
            val rowsViewportHeight by remember(verticalRowListState, normalRowsHeight, localDensity, showingFeatured) {
                derivedStateOf(structuralEqualityPolicy()) {
                    // Don't resize the backdrop or the lazy list on every scroll frame.
                    if (verticalRowListState.isScrollInProgress) return@derivedStateOf normalRowsHeight
                    val info = verticalRowListState.layoutInfo
                    val row = info.visibleItemsInfo.firstOrNull { it.offset >= -it.size / 2 }
                    modernRowsHeight(
                        normalHeight = normalRowsHeight,
                        rowBottom = row?.let { with(localDensity) { (it.size + it.offset.coerceAtLeast(0)).toDp() } },
                        showingFeatured = showingFeatured,
                        lastRow = row?.index == info.totalItemsCount - 1
                    )
                }
            }
            val rowTitleLineHeight = MaterialTheme.typography.titleMedium.lineHeight
            val rowTitleHeight = remember(rowTitleLineHeight, localDensity) {
                with(localDensity) {
                    runCatching { rowTitleLineHeight.toDp() }
                        .getOrDefault(NuvioTheme.spacing.xl)
                }
            }
            val heroBackdropHeight = remember(screenHeight, rowsViewportHeight, rowTitleHeight) { (screenHeight - rowsViewportHeight + rowTitleHeight + 14.dp).coerceAtMost(screenHeight) }
            val verticalRowBringIntoViewSpec = remember(localDensity, defaultBringIntoViewSpec) {
                val topInsetPx = with(localDensity) { MODERN_ROW_HEADER_FOCUS_INSET.toPx() }
                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                object : BringIntoViewSpec {
                    override val scrollAnimationSpec: AnimationSpec<Float> = defaultBringIntoViewSpec.scrollAnimationSpec
                    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                        val currentLeadingEdge = offset
                        if (abs(currentLeadingEdge - topInsetPx) < 1f) return 0f
                        val distance = currentLeadingEdge - topInsetPx
                        if (distance < 0f && !verticalRowListState.canScrollBackward) return 0f
                        return distance
                    }
                }
            }
            val contentFocusRequester = LocalContentFocusRequester.current
            val fullWidthBackdrop = fullScreenBackdrop || topNavigationGutter != null
            val backdropWidthFraction = if (fullWidthBackdrop) 1f else MODERN_HERO_MEDIA_WIDTH_FRACTION
            val heroMediaWidthPx = remember(screenWidth, localDensity, backdropWidthFraction) {
                with(localDensity) { (screenWidth * backdropWidthFraction).roundToPx() }.coerceAtLeast(1)
            }
            val heroMediaHeightPx = remember(heroBackdropHeight, screenHeight, localDensity, fullScreenBackdrop) {
                with(localDensity) {
                    if (fullScreenBackdrop) screenHeight.roundToPx()
                    else heroBackdropHeight.roundToPx()
                }.coerceAtLeast(1)
            }

            val heroOffset = if (fullWidthBackdrop) 0.dp else NuvioTheme.spacing.huge
            val heroMediaModifier = remember(heroBackdropHeight, screenHeight, fullScreenBackdrop, backdropWidthFraction, heroOffset) {
                val position = if (fullWidthBackdrop) Modifier.align(Alignment.TopStart)
                    else Modifier.align(Alignment.TopEnd).offset(x = heroOffset)
                position.fillMaxWidth(backdropWidthFraction)
                    .height(if (fullScreenBackdrop) screenHeight else heroBackdropHeight)
            }

            val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val artworkSpec = remember(backgroundMode, fullScreenBackdrop, screenWidth, screenHeight, heroBackdropHeight, artworkStartInset, isRtl) {
                heroArtworkSpec(
                    mode = backgroundMode,
                    fullScreen = fullScreenBackdrop,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    backdropHeight = heroBackdropHeight,
                    startInset = artworkStartInset,
                    isRtl = isRtl
                )
            }

            val onTrailerEndedLambda = remember(shouldPlayCollectionHeroVideoState, collectionHeroVideoPlaybackKey, showFeatured, featuredItem?.id) {
                {
                    if (showFeatured.value) {
                        featuredTrailerEnded = true
                    } else if (shouldPlayCollectionHeroVideoState.value && collectionHeroVideoPlaybackKey != null) {
                        endedCollectionHeroVideoPlaybackKey = collectionHeroVideoPlaybackKey
                    } else {
                        endedHeroTrailerFocusKey = expandedCatalogFocusKey.value
                    }
                }
            }
            val onFirstFrameRenderedLambda = remember(displayedMediaKey) { { heroTrailerFirstFrameRendered = true } }

            val deviceFeed by remember(deviceRows) {
                derivedStateOf {
                    val active = activeRowKey.value
                    deviceRows.firstOrNull { "device:" + it.second.key == active }?.second
                }
            }
            val feed = deviceFeed.takeUnless { showingFeatured }
            val appTileFocused = !showingFeatured && appTileFocus?.value != null
            val shortcut = focusedShortcut.value?.takeIf { tile -> feed?.tiles?.any { it.id == tile.id } == true }
                ?: feed?.tiles?.firstOrNull()
            val useDeviceArt = feed != null && showAppRowArtwork(
                feed.key, shortcut?.art, wallpaperEnabled, showShortcutIcons = !tvLayout.topNavigation
            )
            val failedBackdrop = remember { mutableStateOf<String?>(null) }
            if (wallpaperEnabled) {
                IsolatedReadScope {
                    val scene = heroSceneStateLambda()
                    val heroUnavailable = (scene.heroBackdrop == null || scene.heroBackdrop == failedBackdrop.value) &&
                        !scene.trailerFirstFrameRendered
                    com.nuvio.tv.ui.wallpaper.WallpaperBackground(
                        visible = feed != null || appTileFocused || heroUnavailable
                    )
                }
            }
            if (feed != null) {
                com.nuvio.tv.launcher.DeviceHero(feed, focusedShortcut, rowHorizontalPadding,
                    Modifier.align(Alignment.TopStart).fillMaxWidth().height(screenHeight - rowsViewportHeight),
                    showArtwork = useDeviceArt)
            } else if (!appTileFocused) {
                // A pending request must not consume Back. Both hero sizes use the same first frame.
                BackHandler(
                    enabled = (contentHasFocus.value || featuredButtonsFocused) &&
                        heroTrailerFirstFrameRendered && liveHeroSceneState.value.shouldPlayTrailer,
                    onBack = onTrailerEndedLambda
                )
                ModernHeroSection(
                    heroSceneState = heroSceneStateLambda,
                    isFullScreen = isFullScreenLambda,
                    heroMediaWidthPx = heroMediaWidthPx,
                    heroMediaHeightPx = heroMediaHeightPx,
                    modifier = heroMediaModifier,
                    onTrailerEnded = onTrailerEndedLambda,
                    onFirstFrameRendered = onFirstFrameRenderedLambda,
                    onBackdropFailed = { failedBackdrop.value = it },
                    artworkSpec = artworkSpec, artworkStartInset = artworkStartInset
                )

                val actionsHeight = if (showingFeatured) FeaturedActionsHeight else 0.dp
                // Tall or labelled cards can leave less room than the buttons need.
                // Fit the logo in the remaining space without clipping the posters.
                val logoReduction = (actionsHeight - (normalRowsHeight - rowsViewportHeight)).coerceAtLeast(0.dp)
                val heroMetadataModifier = remember(rowHorizontalPadding, rowsViewportHeight, actionsHeight) {
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            start = rowHorizontalPadding,
                            end = NuvioTheme.spacing.xxxl,
                            // A long synopsis should ellipsize before it pushes the logo into the menu.
                            top = if (showingFeatured) NuvioTheme.spacing.xxxl else 0.dp,
                            bottom = rowsViewportHeight + NuvioTheme.spacing.lg + actionsHeight
                        )
                        .fillMaxWidth(MODERN_HERO_TEXT_WIDTH_FRACTION)
                }

                HeroTitleBlock(
                    previewProvider = { heroSceneStateLambda().preview },
                    logoHeight = 100.dp - logoReduction,
                    portraitMode = !useLandscapePosters,
                    showImdbRatings = uiState.homeImdbRatingsVisibility.showRatings,
                    mdbListShowOnHero = uiState.mdbListShowOnHero,
                    mdbListRatingOrder = uiState.mdbListRatingOrder,
                    descriptionAutoScrollEnabled = uiState.heroDescriptionAutoScrollEnabled,
                    modifier = heroMetadataModifier
                )

            }

            if (featuredItem != null) {
                DisposableEffect(topNavigationHeroFocus) {
                    topNavigationHeroFocus?.firstAction = featuredActionFocus
                    onDispose {
                        if (topNavigationHeroFocus != null && topNavigationHeroFocus.firstAction === featuredActionFocus) {
                            topNavigationHeroFocus.firstAction = null
                        }
                    }
                }
                val actionFocus = if (topNavigationHeroFocus != null) {
                    Modifier.focusProperties { up = topNavigationHeroFocus.menu }
                } else Modifier
                val shortcutFocus = LocalMoviesShortcutFocus.current.takeIf { onOpenFlickPick != null }
                val detailsFocus = if (shortcutFocus != null) {
                    actionFocus.focusProperties { right = shortcutFocus }
                } else actionFocus
                Row(
                    modifier = Modifier.align(Alignment.BottomStart)
                        .padding(start = rowHorizontalPadding, bottom = rowsViewportHeight + 6.dp)
                        .zIndex(1f)
                        .onFocusChanged { featuredButtonsFocused = it.hasFocus }
                        .focusGroup()
                        .graphicsLayer { alpha = if (showFeatured.value) 1f else 0f },
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (onPlayFeatured != null) {
                        Button(
                            onClick = { onPlayFeatured(featuredItem) },
                            modifier = actionFocus.focusRequester(featuredActionFocus)
                        ) {
                            Text(stringResource(R.string.tv_featured_play))
                        }
                    }
                    Button(
                        onClick = {
                            onNavigateToDetail(featuredItem.id, featuredItem.apiType, featuredItem.sourceAddonBaseUrl.orEmpty())
                        },
                        modifier = if (onPlayFeatured == null) detailsFocus.focusRequester(featuredActionFocus) else detailsFocus
                    ) {
                        Text(stringResource(R.string.tv_featured_details))
                    }
                }
            }
            if (onOpenFlickPick != null) {
                FlickPickShortcut(
                    onOpenFlickPick,
                    Modifier.align(Alignment.TopEnd).padding(end = 22.dp, top = LocalTopNavigationOverlayHeight.current + 10.dp).zIndex(1f)
                )
            }

            val latestOnFocusedRowKeyChanged by rememberUpdatedState(onFocusedRowKeyChanged)
            val onActiveRowKeyChangeLambda = remember {
                { key: String? ->
                    focusHolder.activeRowKey = key
                    activeRowKey.value = key
                    // saveFocusState only runs on dispose, which a system Home press never
                    // triggers, so report the focused row as it changes instead.
                    latestOnFocusedRowKeyChanged(key)
                }
            }
            val onActiveItemIndexChangeLambda = remember { { index: Int -> focusHolder.activeItemIndex = index; activeItemIndex.intValue = index } }
            val onHeroNavigation = remember {
                { sameRow: Boolean ->
                    val now = android.os.SystemClock.uptimeMillis()
                    isRapidHorizontalNav.value = isRapidHeroMove(sameRow, lastHeroNavigationAtMs.longValue, now)
                    lastHeroNavigationAtMs.longValue = now
                }
            }
            val onLastFocusedContinueWatchingIndexChangeLambda = remember { { index: Int -> lastFocusedContinueWatchingIndex.intValue = index } }
            val onFocusedCatalogSelectionChangeLambda = remember { { selection: FocusedCatalogSelection? -> focusedCatalogSelection.value = selection } }
            val onFocusedHeroMediaNonceChangeLambda = remember { { nonce: Int -> focusedHeroMediaNonce.intValue = nonce } }
            val onExpansionInteractionNonceChangeLambda = remember { { nonce: Int -> expansionInteractionNonce.intValue = nonce } }
            val onFastScrollingChangedLambda = remember { { scrolling: Boolean -> isFastScrolling.value = scrolling } }
            val onExpandedCatalogFocusKeyChangeLambda = remember { { key: String? -> expandedCatalogFocusKey.value = key } }
            val onBackdropInteractionLambda = remember { { expansionInteractionNonce.intValue++; Unit } }
            val onContinueWatchingOptionsLambda = remember { { item: ContinueWatchingItem -> optionsItem.value = item } }
            val onPendingRowFocusClearedLambda = remember {
                {
                    pendingRowFocusKey.value = null
                    pendingRowFocusIndex.value = null
                }
            }
            val onRowItemFocusedInternalLambda = remember(onRowItemFocusedPassedDown) {
                { rowKey: String, index: Int, isCw: Boolean ->
                    onRowItemFocusedPassedDown.value.invoke(rowKey, index, isCw)
                }
            }
            val stableExpandedTrailerPreviewUrl = remember(heroTrailerUrlsState) { { heroTrailerUrlsState.value.first } }
            val stableExpandedTrailerPreviewAudioUrl = remember(heroTrailerUrlsState) { { heroTrailerUrlsState.value.second } }
            val stableEnrichedPreviews = remember(enrichedPreviews) { derivedStateOf { enrichedPreviews.value.asStable() } }
            val stableTrailerPreviewUrls = remember(trailerPreviewUrls) { trailerPreviewUrls.asStable() }
            val stableTrailerPreviewAudioUrls = remember(trailerPreviewAudioUrls) { trailerPreviewAudioUrls.asStable() }

            val stableOnRequestLazyCatalogLoad = remember(onRequestLazyCatalogLoad) {
                { catalogKey: String -> onRequestLazyCatalogLoad(catalogKey) }
            }
            val stableOnItemFocus = remember(onItemFocus) { { item: MetaPreview -> onItemFocus(item) } }
            val stableOnPreloadAdjacentItem = remember(onPreloadAdjacentItem) { { item: MetaPreview -> onPreloadAdjacentItem(item) } }

            ModernHomeRowsList(
                onShortcutFocused = { focusedShortcut.value = it },
                carouselRows = carouselRows,
                verticalRowListState = verticalRowListState,
                focusedItemByRow = stableFocusedItemByRow,
                rowListStates = stableRowListStates,
                loadMoreRequestedTotals = stableLoadMoreRequestedTotals,
                focusState = focusState,
                activeRowKey = activeRowKey,
                activeItemIndex = activeItemIndex,
                isFastScrolling = isFastScrolling,
                onFastScrollingChanged = onFastScrollingChangedLambda,
                contentFocusRequester = contentFocusRequester,
                rowsViewportHeight = rowsViewportHeight,
                hasActionsAbove = featuredItem != null || onOpenFlickPick != null,
                catalogBottomPadding = NuvioTheme.spacing.none,
                verticalRowBringIntoViewSpec = verticalRowBringIntoViewSpec,
                onRowItemFocusedInternal = onRowItemFocusedInternalLambda,
                onNavigateToDetail = onNavigateToDetail,
                onNavigateToFolderDetail = onNavigateToFolderDetail,
                onLoadMoreCatalog = onLoadMoreCatalog,
                onContinueWatchingClick = onContinueWatchingClick,
                onContinueWatchingOptions = onContinueWatchingOptionsLambda,
                onRequestLazyCatalogLoad = stableOnRequestLazyCatalogLoad,
                onBackdropInteraction = onBackdropInteractionLambda,
                onItemFocus = stableOnItemFocus,
                onPreloadAdjacentItem = stableOnPreloadAdjacentItem,
                onExpandedCatalogFocusKeyChange = onExpandedCatalogFocusKeyChangeLambda,
                isCatalogItemWatched = isCatalogItemWatched,
                onCatalogItemLongPress = onCatalogItemLongPress,
                enrichedPreviews = stableEnrichedPreviews,
                trailerPreviewUrls = stableTrailerPreviewUrls,
                trailerPreviewAudioUrls = stableTrailerPreviewAudioUrls,
                useLandscapePosters = useLandscapePosters,
                alwaysShowLandscapeClearlogo = alwaysShowLandscapeClearlogo,
                showLabels = uiState.posterLabelsEnabled,
                posterCardCornerRadius = posterCardCornerRadius,
                focusedPosterBackdropTrailerMuted = uiState.focusedPosterBackdropTrailerMuted,
                effectiveExpandEnabled = effectiveExpandEnabled,
                effectiveAutoplayEnabled = effectiveAutoplayEnabled && !showFeatured.value,
                trailerPlaybackTarget = trailerPlaybackTarget,
                expandedCatalogFocusKey = expandedCatalogFocusKey,
                expandedTrailerPreviewUrl = stableExpandedTrailerPreviewUrl,
                expandedTrailerPreviewAudioUrl = stableExpandedTrailerPreviewAudioUrl,
                portraitCatalogCardWidth = portraitCatalogCardWidth,
                portraitCatalogCardHeight = portraitCatalogCardHeight,
                landscapeCatalogCardWidth = landscapeCatalogCardWidth,
                landscapeCatalogCardHeight = landscapeCatalogCardHeight,
                continueWatchingCardWidth = continueWatchingCardWidth,
                continueWatchingCardHeight = continueWatchingCardHeight,
                blurUnwatchedEpisodes = uiState.blurUnwatchedEpisodes,
                useEpisodeThumbnails = uiState.useEpisodeThumbnailsInCw,
                continueWatchingCardStyle = continueWatchingStyle,
                continueWatchingCornerRadius = uiState.posterCardCornerRadiusDp.dp,
                pendingRowFocusKey = pendingRowFocusKey,
                pendingRowFocusIndex = pendingRowFocusIndex,
                pendingRowFocusNonce = pendingRowFocusNonce,
                onPendingRowFocusCleared = onPendingRowFocusClearedLambda,
                onActiveRowKeyChange = onActiveRowKeyChangeLambda,
                onActiveItemIndexChange = onActiveItemIndexChangeLambda,
                onHeroNavigation = onHeroNavigation,
                lastFocusedContinueWatchingIndex = lastFocusedContinueWatchingIndex,
                onLastFocusedContinueWatchingIndexChange = onLastFocusedContinueWatchingIndexChangeLambda,
                focusedCatalogSelection = focusedCatalogSelection,
                onFocusedCatalogSelectionChange = onFocusedCatalogSelectionChangeLambda,
                focusedHeroMediaNonce = focusedHeroMediaNonce,
                onFocusedHeroMediaNonceChange = onFocusedHeroMediaNonceChangeLambda,
                onExpansionInteractionNonceChange = onExpansionInteractionNonceChangeLambda,
                blockLeftOnFirstExpandedItem = blockLeftOnFirstExpandedItem,
                isVerticalRowsScrollingState = isVerticalRowsScrollingState,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .then(if (artworkSpec == null) Modifier else Modifier.clipBesideSidebar(artworkStartInset))
                    .onFocusChanged { contentHasFocus.value = it.hasFocus }
            )
    }

    val selectedOptionsItem = optionsItem.value
    if (selectedOptionsItem != null) {
        ContinueWatchingOptionsDialog(
            item = selectedOptionsItem,
            onDismiss = { optionsItem.value = null },
            onRemove = {
                val targetIndex = if (uiState.continueWatchingItems.size <= 1) null
                else (lastFocusedContinueWatchingIndex.intValue).coerceAtMost(uiState.continueWatchingItems.size - 2).coerceAtLeast(0)
                pendingRowFocusKey.value = if (targetIndex != null) "continue_watching" else null
                pendingRowFocusIndex.value = targetIndex
                pendingRowFocusNonce.intValue++
                onRemoveContinueWatching(
                    selectedOptionsItem.contentId(),
                    selectedOptionsItem.season(),
                    selectedOptionsItem.episode(),
                    selectedOptionsItem is ContinueWatchingItem.NextUp
                )
                optionsItem.value = null
            },
            onDetails = {
                onContinueWatchingDetails(selectedOptionsItem)
                optionsItem.value = null
            },
            onStartFromBeginning = {
                onContinueWatchingStartFromBeginning(selectedOptionsItem)
                optionsItem.value = null
            },
            showPlayManually = showContinueWatchingManualPlayOption,
            onPlayManually = {
                onContinueWatchingPlayManually(selectedOptionsItem)
                optionsItem.value = null
            },
            onMarkWatched = {
                val targetIndex = if (uiState.continueWatchingItems.size <= 1) null
                else lastFocusedContinueWatchingIndex.intValue.coerceAtMost(uiState.continueWatchingItems.lastIndex)
                pendingRowFocusKey.value = if (targetIndex != null) "continue_watching" else null
                pendingRowFocusIndex.value = targetIndex
                pendingRowFocusNonce.intValue++
                onMarkContinueWatchingWatched(selectedOptionsItem)
                optionsItem.value = null
            }
        )
    }
}
@Composable
private fun ModernHeroSection(
    heroSceneState: () -> ModernHeroSceneState,
    isFullScreen: () -> Boolean,
    heroMediaWidthPx: Int,
    heroMediaHeightPx: Int,
    modifier: Modifier,
    onTrailerEnded: () -> Unit,
    onFirstFrameRendered: () -> Unit,
    onBackdropFailed: (String) -> Unit,
    artworkSpec: ArtworkBackgroundSpec?,
    artworkStartInset: Dp
) {
    val highlighterEnabled = LocalRecompositionHighlighterEnabled.current
    val bgColor = NuvioTheme.colors.Background
    ModernHeroScene(
        state = heroSceneState,
        isFullScreen = isFullScreen,
        bgColor = bgColor,
        modifier = modifier.then(if (highlighterEnabled) Modifier.recompositionHighlighter() else Modifier),
        requestWidthPx = heroMediaWidthPx,
        requestHeightPx = heroMediaHeightPx,
        onTrailerEnded = onTrailerEnded,
        onFirstFrameRendered = onFirstFrameRendered,
        onBackdropFailed = onBackdropFailed,
        artworkSpec = artworkSpec,
        artworkStartInset = artworkStartInset
    )
}

/**
 * Runs [content] in its own recompose scope. Snapshot state read inside it recomposes only this
 * block when it changes, instead of the composable that calls it. ModernHomeContent is large, and
 * several of its effects key on focus state that changes on every D-pad press.
 */
@Composable
private fun IsolatedReadScope(content: @Composable () -> Unit) {
    content()
}

internal fun HomeUiState.modernWatchingSize(thumbnailWidth: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.DpSize {
    val continueWatchingStyle = continueWatchingCardStyle
    val portraitBaseWidth = posterCardWidthDp.dp
    val portraitCatalogCardWidth = portraitBaseWidth * 0.84f * 1.08f
    val portraitCatalogCardHeight = posterCardHeightDp.dp * 0.84f * 1.08f
    val continueWatchingScale = 1.34f
    val continueWatchingCardWidth = when (continueWatchingStyle) {
        ContinueWatchingCardStyle.POSTER -> portraitCatalogCardWidth
        ContinueWatchingCardStyle.WIDE -> thumbnailWidth * 2.1f
        ContinueWatchingCardStyle.CARD -> thumbnailWidth * 1.24f * continueWatchingScale
    }
    val continueWatchingCardHeight = when (continueWatchingStyle) {
        ContinueWatchingCardStyle.POSTER -> portraitCatalogCardHeight
        ContinueWatchingCardStyle.WIDE -> continueWatchingCardWidth * WIDE_CARD_HEIGHT_RATIO
        ContinueWatchingCardStyle.CARD -> continueWatchingCardWidth / 1.77f
    }
    return androidx.compose.ui.unit.DpSize(continueWatchingCardWidth, continueWatchingCardHeight)
}


@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun FlickPickShortcut(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val requester = LocalMoviesShortcutFocus.current
    Button(onClick = onClick, modifier = if (requester == null) modifier else modifier.focusRequester(requester)) {
        Text(stringResource(R.string.tv_flick_pick_shortcut))
    }
}
