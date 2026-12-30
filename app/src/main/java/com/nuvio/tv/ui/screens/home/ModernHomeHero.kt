package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.theme.NuvioMotion

import com.nuvio.tv.ui.navigation.LocalTopNavigationContentGutter
import com.nuvio.tv.ui.theme.NuvioTheme

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.ui.util.LocalRecompositionHighlighterEnabled
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.recompositionHighlighter
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import androidx.compose.foundation.Image
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import com.nuvio.tv.ui.components.ImdbRatingSourceLabel
import com.nuvio.tv.ui.components.TrailerPlayer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.toSize
import com.nuvio.tv.core.player.BackgroundTrailerRequest
import com.nuvio.tv.core.player.LocalBackgroundTrailerController
import com.nuvio.tv.core.player.TrailerSurround
import com.nuvio.tv.ui.components.BackgroundTrailerRequestEffect
import com.nuvio.tv.ui.components.artwork.ArtworkBackgroundSpec
import com.nuvio.tv.ui.components.AutoScrollingText
import com.nuvio.tv.ui.components.HeroAgeRatingStatusBadges
import com.nuvio.tv.ui.components.heroAgeRatingBadgeText
import com.nuvio.tv.ui.components.rememberHeroStatusBadgeText

private data class ModernHeroSecondaryMeta(
    val highlightText: String?,
    val ageRating: String?,
    val status: String?,
    val details: List<String>
)

internal data class HeroBackdropSlotPlan(
    val targetSlot: Int,
    val writeSlot: Int?,
    val snapBlendFirst: Float?,
    val targetBlend: Float,
    val isNoOp: Boolean = false
)

internal fun <T : Any> planHeroBackdropSlotTransition(
    activeSlot: Int,
    blend: Float,
    slotAModel: T?,
    slotBModel: T?,
    newModel: T,
    slotALoaded: Boolean = slotAModel != null,
    slotBLoaded: Boolean = slotBModel != null
): HeroBackdropSlotPlan {
    val activeModel = if (activeSlot == 0) slotAModel else slotBModel
    if (activeModel == newModel) {
        val targetBlend = if (activeSlot == 0) 0f else 1f
        return HeroBackdropSlotPlan(
            targetSlot = activeSlot,
            writeSlot = null,
            snapBlendFirst = null,
            targetBlend = targetBlend,
            isNoOp = blend == targetBlend
        )
    }

    val inactiveSlot = if (activeSlot == 0) 1 else 0
    val inactiveModel = if (inactiveSlot == 0) slotAModel else slotBModel
    if (inactiveModel == newModel) {
        return HeroBackdropSlotPlan(
            targetSlot = inactiveSlot,
            writeSlot = null,
            snapBlendFirst = null,
            targetBlend = if (inactiveSlot == 0) 0f else 1f
        )
    }

    val isMidFade = blend > 0f && blend < 1f
    val survivingSlot = if (isMidFade) {
        // When mid-fade, prefer keeping a non-null slot that has actually finished loading so
        // snapping never hides the only drawn image in favor of an unloaded or errored slot.
        val slotAReady = slotAModel != null && slotALoaded
        val slotBReady = slotBModel != null && slotBLoaded
        when {
            slotAReady && !slotBReady -> 0
            slotBReady && !slotAReady -> 1
            slotAModel != null && slotBModel == null -> 0
            slotBModel != null && slotAModel == null -> 1
            else -> if (blend < 0.5f) 0 else 1
        }
    } else {
        if (blend < 0.5f) 0 else 1
    }
    val targetSlot = if (survivingSlot == 0) 1 else 0
    return HeroBackdropSlotPlan(
        targetSlot = targetSlot,
        writeSlot = targetSlot,
        snapBlendFirst = if (isMidFade) (if (survivingSlot == 0) 0f else 1f) else null,
        targetBlend = if (targetSlot == 0) 0f else 1f
    )
}

internal class HeroBackdropSlotLoadState<T : Any> {
    private val lastLoaded = mutableStateListOf<Any?>(null, null)
    private val hasError = booleanArrayOf(false, false)

    fun onSlotAssigned(slot: Int) {
        lastLoaded[slot] = null
        hasError[slot] = false
    }

    fun onSlotSuccess(slot: Int, model: T) {
        lastLoaded[slot] = model
        hasError[slot] = false
    }

    fun onSlotError(slot: Int) {
        lastLoaded[slot] = null
        hasError[slot] = true
    }

    fun isLoaded(slot: Int, model: T): Boolean =
        !hasError[slot] && lastLoaded[slot] == model
}

internal fun isHeroBackdropReadyForTrailerRelease(
    currentDisplayedBackdrop: String?,
    trailerBackdrop: String?,
    loadedImageModel: Any?,
    currentImageModel: Any?
): Boolean = currentDisplayedBackdrop != trailerBackdrop && loadedImageModel == currentImageModel

internal class HeroBackdropSlotController<T : Any>(
    initialModel: T? = null
) {
    var slotAModel by mutableStateOf<T?>(initialModel)
        private set
    var slotBModel by mutableStateOf<T?>(null)
        private set
    var slotAGeneration by mutableIntStateOf(0)
        private set
    var slotBGeneration by mutableIntStateOf(0)
        private set
    var activeSlot: Int = 0
        private set
    var loadedImageModel by mutableStateOf<T?>(null)
        private set
    val activeModel: T? get() = if (activeSlot == 0) slotAModel else slotBModel
    private val loadState = HeroBackdropSlotLoadState<T>()

    fun isSlotLoaded(slot: Int): Boolean =
        (if (slot == 0) slotAModel else slotBModel)?.let { loadState.isLoaded(slot, it) } == true

    fun slotAlpha(slot: Int, blend: Float): Float = when {
        !isSlotLoaded(slot) -> 0f
        slot == 1 -> blend
        blend < 1f && isSlotLoaded(1) -> 1f
        else -> 1f - blend
    }

    fun planTransition(newModel: T, blend: Float): HeroBackdropSlotPlan {
        val currentA = slotAModel
        val currentB = slotBModel
        return planHeroBackdropSlotTransition(
            activeSlot = activeSlot,
            blend = blend,
            slotAModel = currentA,
            slotBModel = currentB,
            newModel = newModel,
            slotALoaded = currentA != null && loadState.isLoaded(0, currentA),
            slotBLoaded = currentB != null && loadState.isLoaded(1, currentB)
        )
    }

    fun applyPlan(plan: HeroBackdropSlotPlan, newModel: T) {
        if (plan.writeSlot == 0) {
            loadState.onSlotAssigned(0)
            slotAModel = newModel
        } else if (plan.writeSlot == 1) {
            loadState.onSlotAssigned(1)
            slotBModel = newModel
        }
        activeSlot = plan.targetSlot
        loadedImageModel = if (loadState.isLoaded(activeSlot, newModel)) newModel else null
    }

    suspend fun applyTransition(
        newModel: T,
        currentBlend: () -> Float,
        isTrailerOverlayVisible: () -> Boolean,
        snapBlend: suspend (Float) -> Unit,
        animateBlend: suspend (Float) -> Unit
    ): HeroBackdropSlotPlan {
        val plan = planTransition(newModel, currentBlend())
        if (plan.snapBlendFirst != null && !isTrailerOverlayVisible()) {
            snapBlend(plan.snapBlendFirst)
        }
        applyPlan(plan, newModel)
        if (plan.isNoOp) return plan
        if (isTrailerOverlayVisible()) {
            snapBlend(plan.targetBlend)
        } else {
            animateBlend(plan.targetBlend)
        }
        return plan
    }

    fun onNewModel(newModel: T, blend: Float): HeroBackdropSlotPlan =
        planTransition(newModel, blend).also { applyPlan(it, newModel) }

    fun onSuccess(slot: Int, model: T) {
        val slotModel = if (slot == 0) slotAModel else slotBModel
        if (slotModel == model) {
            loadState.onSlotSuccess(slot, model)
            if (activeSlot == slot) {
                loadedImageModel = model
            }
        }
    }

    fun onError(slot: Int, model: T) {
        val slotModel = if (slot == 0) slotAModel else slotBModel
        if (slotModel == model) {
            loadState.onSlotError(slot)
            if (activeSlot == slot || loadedImageModel == model) {
                loadedImageModel = null
            }
            if (slot == 0) {
                slotAModel = null
                slotAGeneration++
            } else {
                slotBModel = null
                slotBGeneration++
            }
        }
    }

    fun isReadyForRelease(
        currentDisplayedBackdrop: String?,
        trailerBackdrop: String?,
        currentImageModel: T?
    ): Boolean = isHeroBackdropReadyForTrailerRelease(
        currentDisplayedBackdrop = currentDisplayedBackdrop,
        trailerBackdrop = trailerBackdrop,
        loadedImageModel = loadedImageModel,
        currentImageModel = currentImageModel
    )
}

@Composable
internal fun ModernHeroScene(
    state: () -> ModernHeroSceneState,
    isFullScreen: () -> Boolean,
    bgColor: Color,
    modifier: Modifier,
    requestWidthPx: Int,
    requestHeightPx: Int,
    onTrailerEnded: () -> Unit,
    onFirstFrameRendered: () -> Unit,
    onBackdropFailed: (String) -> Unit = {},
    artworkSpec: ArtworkBackgroundSpec? = null,
    artworkStartInset: Dp = 0.dp
) {
    val artworkSource = remember { HeroArtworkSource() }
    val backgroundTrailerController = LocalBackgroundTrailerController.current
    ModernHeroMediaLayer(
        heroBackdrop = { state().heroBackdrop },
        shouldPlayHeroTrailer = { state().shouldPlayTrailer },
        heroTrailerFirstFrameRendered = { state().trailerFirstFrameRendered },
        heroTrailerUrl = { state().trailerUrl },
        heroTrailerAudioUrl = { state().trailerAudioUrl },
        heroTrailerPlaybackKey = { state().trailerPlaybackKey },
        retainTrailerFrameOnExit = { state().retainTrailerFrameOnExit },
        muted = { state().trailerMuted },
        isFullScreen = isFullScreen,
        onTrailerEnded = onTrailerEnded,
        onFirstFrameRendered = onFirstFrameRendered,
        modifier = if (artworkSpec == null) {
            modifier
        } else {
            modifier.drawBehind {
                if (backgroundTrailerController?.isRenderingFor(HOME_HERO_TRAILER_OWNER) != true) drawRect(bgColor)
            }
        },
        requestWidthPx = requestWidthPx,
        requestHeightPx = requestHeightPx,
        onBackdropFailed = onBackdropFailed,
        artworkSource = artworkSource.takeIf { artworkSpec != null }
    )
    if (artworkSpec != null) {
        ModernHeroArtworkBackground(
            source = artworkSource,
            spec = artworkSpec,
            startInset = artworkStartInset,
            bgColor = bgColor
        )
    } else {
        ModernHeroGradientLayer(
            bgColor = bgColor,
            isFullScreen = isFullScreen,
            modifier = modifier
        )
    }
}

internal fun heroBackdropFadeSpec(requestedAt: Long): TweenSpec<Float> {
    val motion = NuvioMotion.tokens
    val timeLeft = motion.durations.overlay - (SystemClock.uptimeMillis() - requestedAt).toInt()
    return if (timeLeft < motion.durations.quick) {
        tween(motion.durations.quick, easing = motion.easings.decelerate)
    } else {
        tween(timeLeft, easing = motion.easings.standard)
    }
}

@Composable
internal fun HeroBackdropSlots(
    controller: HeroBackdropSlotController<ImageRequest>,
    alignment: Alignment,
    slotAlpha: (Int) -> Float
) {
    for (slot in 0..1) {
        val model = (if (slot == 0) controller.slotAModel else controller.slotBModel) ?: continue
        key(slot, if (slot == 0) controller.slotAGeneration else controller.slotBGeneration, model) {
            AsyncImage(
                model = model,
                contentDescription = null,
                onSuccess = { controller.onSuccess(slot, model) },
                onError = { controller.onError(slot, model) },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = slotAlpha(slot)
                    },
                contentScale = ContentScale.Crop,
                alignment = alignment
            )
        }
    }
}

@Composable
internal fun ModernHeroMediaLayer(
    heroBackdrop: () -> String?,
    shouldPlayHeroTrailer: () -> Boolean,
    heroTrailerFirstFrameRendered: () -> Boolean,
    heroTrailerUrl: () -> String?,
    heroTrailerAudioUrl: () -> String?,
    heroTrailerPlaybackKey: () -> String?,
    retainTrailerFrameOnExit: () -> Boolean,
    muted: () -> Boolean,
    isFullScreen: () -> Boolean,
    onTrailerEnded: () -> Unit,
    onFirstFrameRendered: () -> Unit,
    modifier: Modifier,
    requestWidthPx: Int,
    requestHeightPx: Int,
    onBackdropFailed: (String) -> Unit = {},
    artworkSource: HeroArtworkSource? = null
) {
    val shouldPlay by remember { derivedStateOf { shouldPlayHeroTrailer() } }
    val trailerRendered by remember { derivedStateOf { heroTrailerFirstFrameRendered() } }
    val transitionProgressState = remember { Animatable(0f) }
    val trailerVisible by remember { derivedStateOf { transitionProgressState.value > 0f } }
    var trailerBackdrop by remember { mutableStateOf<String?>(null) }
    var releasingTrailer by remember { mutableStateOf(false) }
    val backgroundTrailerController = LocalBackgroundTrailerController.current
    val retainedRequest = remember { arrayOfNulls<BackgroundTrailerRequest>(1) }
    val retainLastTrailerFrame = remember { booleanArrayOf(true) }
    if (shouldPlay) retainLastTrailerFrame[0] = retainTrailerFrameOnExit()
    val localContext = LocalContext.current

    // The scene already freezes focus during fast navigation. Start the catalog
    // image request immediately, independently of metadata and trailer playback.
    val displayedBackdrop = heroBackdrop()
    val imageModel = remember(
        localContext,
        displayedBackdrop,
        requestWidthPx,
        requestHeightPx
    ) {
        displayedBackdrop?.let {
            ImageRequest.Builder(localContext)
                .data(it)
                .size(width = requestWidthPx, height = requestHeightPx)
                .build()
        }
    }
    val currentImageModel by rememberUpdatedState(imageModel)
    val currentDisplayedBackdrop by rememberUpdatedState(displayedBackdrop)
    // 2-slot A/B ping-pong layers keep the visible AsyncImagePainter alive until the next one has loaded
    // and crossfade strictly inside graphicsLayer draw phase (0 painter teardowns, 0 black flashes).
    val slotController = remember(imageModel == null) { HeroBackdropSlotController<ImageRequest>(initialModel = imageModel) }
    val backdropBlend = remember(imageModel == null) { Animatable(0f) }
    LaunchedEffect(imageModel) {
        if (imageModel == null) return@LaunchedEffect
        val requestedAt = SystemClock.uptimeMillis()
        artworkSource?.onHeroChanging()
        slotController.applyTransition(
            newModel = imageModel,
            currentBlend = { backdropBlend.value },
            isTrailerOverlayVisible = { transitionProgressState.value > 0f },
            snapBlend = { target -> backdropBlend.snapTo(target) },
            animateBlend = { target ->
                withTimeoutOrNull(HERO_BACKDROP_HOLD_MS) {
                    snapshotFlow {
                        slotController.activeModel == null || (
                            slotController.loadedImageModel == imageModel &&
                                (artworkSource == null || artworkSource.readyUrl == imageModel.data)
                            )
                    }.first { it }
                }
                val fade = heroBackdropFadeSpec(requestedAt)
                artworkSource?.onHeroFading(imageModel, fade)
                backdropBlend.animateTo(targetValue = target, animationSpec = fade)
            }
        )
        artworkSource?.onHeroChanged(imageModel)
    }
    if (artworkSource != null) {
        LaunchedEffect(artworkSource, displayedBackdrop) {
            artworkSource.url = displayedBackdrop
        }
        LaunchedEffect(artworkSource, slotController) {
            artworkSource.slots = slotController
        }
    }
    LaunchedEffect(displayedBackdrop) {
        HeroBackdropState.update(displayedBackdrop)
    }
    LaunchedEffect(shouldPlay && trailerRendered) {
        if (shouldPlay && trailerRendered) {
            trailerBackdrop = displayedBackdrop
            transitionProgressState.animateTo(1f, tween(durationMillis = 480))
            return@LaunchedEffect
        }
        if (transitionProgressState.value == 0f) return@LaunchedEffect
        if (!retainLastTrailerFrame[0]) {
            transitionProgressState.snapTo(0f)
            return@LaunchedEffect
        }
        if (backgroundTrailerController == null) {
            transitionProgressState.animateTo(0f, tween(durationMillis = 480))
            return@LaunchedEffect
        }
        releasingTrailer = true
        try {
            withTimeoutOrNull(HERO_TRAILER_HOLD_MS) {
                snapshotFlow {
                    slotController.isReadyForRelease(currentDisplayedBackdrop, trailerBackdrop, currentImageModel)
                }.first { it }
            }
            transitionProgressState.animateTo(0f, tween(durationMillis = NuvioMotion.tokens.durations.overlay))
            delay(HERO_TRAILER_RELEASE_DELAY_MS)
        } finally {
            releasingTrailer = false
        }
    }

    var heroMediaRect by remember { mutableStateOf<Rect?>(null) }
    Box(
        modifier = modifier.onGloballyPositioned { coordinates ->
            val rect = Rect(coordinates.positionInWindow(), coordinates.size.toSize())
            if (heroMediaRect != rect) heroMediaRect = rect
        }
    ) {
        val currentSlotAModel = slotController.slotAModel
        if (currentSlotAModel != null) {
            key(slotController.slotAGeneration) {
                AsyncImage(
                    model = currentSlotAModel,
                    contentDescription = null,
                    onSuccess = { slotController.onSuccess(0, currentSlotAModel) },
                    onError = {
                        slotController.onError(0, currentSlotAModel)
                        val failedBackdrop = currentDisplayedBackdrop
                        if (currentSlotAModel === currentImageModel && failedBackdrop != null) {
                            onBackdropFailed(failedBackdrop)
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                            alpha = (1f - backdropBlend.value) * (1f - transitionProgressState.value)
                        },
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopEnd
                )
            }
        }
        val currentSlotBModel = slotController.slotBModel
        if (currentSlotBModel != null) {
            key(slotController.slotBGeneration) {
                AsyncImage(
                    model = currentSlotBModel,
                    contentDescription = null,
                    onSuccess = { slotController.onSuccess(1, currentSlotBModel) },
                    onError = {
                        slotController.onError(1, currentSlotBModel)
                        val failedBackdrop = currentDisplayedBackdrop
                        if (currentSlotBModel === currentImageModel && failedBackdrop != null) {
                            onBackdropFailed(failedBackdrop)
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                            alpha = backdropBlend.value * (1f - transitionProgressState.value)
                        },
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopEnd
                )
            }
        }
        if (backgroundTrailerController != null) {
            val fullScreenVal = isFullScreen()
            val mediaRect = heroMediaRect
            val trailerUrlVal = if (shouldPlay && (fullScreenVal || mediaRect != null)) heroTrailerUrl() else null
            val audioUrlVal = heroTrailerAudioUrl()
            val mutedVal = muted()
            val latestOnTrailerEnded by rememberUpdatedState(onTrailerEnded)
            val latestOnFirstFrameRendered by rememberUpdatedState(onFirstFrameRendered)
            val request = remember(trailerUrlVal, audioUrlVal, mutedVal, fullScreenVal, mediaRect) {
                trailerUrlVal?.let { url ->
                    BackgroundTrailerRequest(
                        videoUrl = url,
                        audioUrl = audioUrlVal,
                        muted = mutedVal,
                        autoCropLetterbox = fullScreenVal,
                        bounds = if (fullScreenVal) null else mediaRect,
                        overscanZoom = if (fullScreenVal) 1f else MODERN_TRAILER_OVERSCAN_ZOOM,
                        alpha = { if (releasingTrailer) 1f else transitionProgressState.value },
                        onEnded = { latestOnTrailerEnded() },
                        onFirstFrameRendered = { latestOnFirstFrameRendered() }
                    )
                }
            }
            val keepRetainedRequest = retainLastTrailerFrame[0] && (trailerVisible || releasingTrailer)
            if (request != null) {
                retainedRequest[0] = request
            } else if (!keepRetainedRequest) {
                retainedRequest[0] = null
            } else if (releasingTrailer) {
                retainedRequest[0] = retainedRequest[0]?.let { if (it.isPaused) it else it.paused() }
            }
            BackgroundTrailerRequestEffect(
                controller = backgroundTrailerController,
                owner = HOME_HERO_TRAILER_OWNER,
                request = request ?: retainedRequest[0]?.takeIf { keepRetainedRequest }
            )
        } else if (shouldPlay) {
            val trailerUrlVal = heroTrailerUrl()
            val playbackKeyVal = heroTrailerPlaybackKey()
            val audioUrlVal = heroTrailerAudioUrl()
            val mutedVal = muted()
            key(playbackKeyVal ?: trailerUrlVal) {
                TrailerPlayer(
                    trailerUrl = trailerUrlVal,
                    trailerAudioUrl = audioUrlVal,
                    isPlaying = true,
                    onEnded = onTrailerEnded,
                    onFirstFrameRendered = onFirstFrameRendered,
                    muted = mutedVal,
                    cropToFill = true,
                    overscanZoom = MODERN_TRAILER_OVERSCAN_ZOOM,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = transitionProgressState.value
                        }
                )
            }
        }
    }
}

@Composable
internal fun ModernHeroGradientLayer(
    bgColor: Color,
    isFullScreen: () -> Boolean,
    modifier: Modifier
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val topNavigation = LocalTopNavigationContentGutter.current != null
    val trailerController = LocalBackgroundTrailerController.current
    val surround = remember(bgColor, isRtl) { HeroGradientSurround(bgColor, isRtl) }
    if (trailerController != null) {
        DisposableEffect(trailerController, surround) {
            trailerController.registerSurround(surround)
            onDispose { trailerController.unregisterSurround(surround) }
        }
    }
    Box(
        modifier = modifier
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithCache {
                val fullScreen = isFullScreen()
                val fullWidth = fullScreen || topNavigation
                val horizontalFadeEndX = size.width * if (fullWidth) 0.76f else 0.55f
                val colorStops = if (fullWidth) {
                    arrayOf(
                        0.0f to bgColor,
                        0.19f to bgColor.copy(alpha = 0.92f),
                        0.46f to bgColor.copy(alpha = 0.83f),
                        0.67f to bgColor.copy(alpha = 0.62f),
                        0.86f to bgColor.copy(alpha = 0.24f),
                        1.0f to Color.Transparent
                    )
                } else {
                    arrayOf(
                        0.0f to bgColor,
                        0.18f to bgColor.copy(alpha = 0.88f),
                        0.45f to bgColor.copy(alpha = 0.66f),
                        0.68f to bgColor.copy(alpha = 0.35f),
                        0.86f to bgColor.copy(alpha = 0.12f),
                        1.0f to Color.Transparent
                    )
                }
                val horizontalGradient = if (isRtl) {
                    Brush.horizontalGradient(
                        colorStops = colorStops,
                        startX = size.width,
                        endX = size.width - horizontalFadeEndX
                    )
                } else {
                    Brush.horizontalGradient(
                        colorStops = colorStops,
                        startX = 0f,
                        endX = horizontalFadeEndX
                    )
                }

                val bottomStripStartY = size.height * if (fullScreen) 0.64f else 0.82f
                val verticalGradient = Brush.verticalGradient(
                    colorStops = if (fullScreen) {
                        arrayOf(
                            0.0f to Color.Transparent,
                            0.30f to bgColor.copy(alpha = 0.35f),
                            0.60f to bgColor.copy(alpha = 0.75f),
                            1.0f to bgColor
                        )
                    } else {
                        arrayOf(
                            0.0f to Color.Transparent,
                            0.40f to bgColor.copy(alpha = 0.25f),
                            0.75f to bgColor.copy(alpha = 0.65f),
                            1.0f to bgColor
                        )
                    },
                    startY = bottomStripStartY,
                    endY = size.height
                )

                onDrawBehind {
                    if (trailerController?.isDrawing(surround) == true) return@onDrawBehind
                    // 1. Horizontal fade (reversed in RTL)
                    val rectLeft = if (isRtl) size.width - horizontalFadeEndX else 0f
                    drawRect(
                        brush = horizontalGradient,
                        topLeft = Offset(rectLeft, 0f),
                        size = Size(horizontalFadeEndX, size.height)
                    )
                    
                    // 2. Bottom vertical strip
                    drawRect(
                        brush = verticalGradient,
                        topLeft = Offset(0f, bottomStripStartY),
                        size = Size(size.width, size.height - bottomStripStartY)
                    )
                }
            }
    )
}

private class HeroGradientSurround(private val bgColor: Color, private val isRtl: Boolean) : TrailerSurround {
    override fun DrawScope.drawAround(closed: Rect, media: Rect, openFraction: Float) {
        val overlap = if (openFraction > 0f) 1f else 0f
        val gradient = HeroGradient(
            size = Size(media.width + overlap, media.height + overlap),
            bgColor = bgColor,
            isRtl = isRtl,
            fullScreen = false,
            fadeSize = closed.size * (1f - openFraction)
        )
        translate(if (isRtl) media.left else media.left - overlap, media.top) { gradient.draw(this) }
    }
}

private class HeroGradient(
    private val size: Size,
    bgColor: Color,
    isRtl: Boolean,
    fullScreen: Boolean,
    fadeSize: Size = size
) {
    private val horizontalFadeWidth = fadeSize.width * if (fullScreen) 0.65f else 0.45f
    private val horizontalFadeLeft = if (isRtl) size.width - horizontalFadeWidth else 0f
    private val horizontalStops = if (fullScreen) {
        arrayOf(
            0.0f to bgColor,
            0.22f to bgColor.copy(alpha = 0.90f),
            0.46f to bgColor.copy(alpha = 0.80f),
            0.76f to bgColor.copy(alpha = 0.42f),
            1.0f to Color.Transparent
        )
    } else {
        arrayOf(
            0.0f to bgColor,
            0.22f to bgColor.copy(alpha = 0.86f),
            0.46f to bgColor.copy(alpha = 0.56f),
            0.76f to bgColor.copy(alpha = 0.16f),
            1.0f to Color.Transparent
        )
    }
    private val horizontalGradient = Brush.horizontalGradient(
        colorStops = horizontalStops,
        startX = if (isRtl) size.width else 0f,
        endX = if (isRtl) horizontalFadeLeft else horizontalFadeWidth
    )
    private val bottomFadeTop = size.height - fadeSize.height * if (fullScreen) 0.36f else 0.18f
    private val verticalGradient = Brush.verticalGradient(
        colorStops = if (fullScreen) {
            arrayOf(
                0.0f to Color.Transparent,
                0.30f to bgColor.copy(alpha = 0.35f),
                0.60f to bgColor.copy(alpha = 0.75f),
                1.0f to bgColor
            )
        } else {
            arrayOf(
                0.0f to Color.Transparent,
                0.40f to bgColor.copy(alpha = 0.25f),
                0.75f to bgColor.copy(alpha = 0.65f),
                1.0f to bgColor
            )
        },
        startY = bottomFadeTop,
        endY = size.height
    )

    fun draw(scope: DrawScope) = with(scope) {
        // 1. Horizontal fade (reversed in RTL)
        drawRect(
            brush = horizontalGradient,
            topLeft = Offset(horizontalFadeLeft, 0f),
            size = Size(horizontalFadeWidth, this@HeroGradient.size.height)
        )
        // 2. Bottom vertical strip
        drawRect(
            brush = verticalGradient,
            topLeft = Offset(0f, bottomFadeTop),
            size = Size(this@HeroGradient.size.width, this@HeroGradient.size.height - bottomFadeTop)
        )
    }
}

@Composable
internal fun HeroTitleBlock(
    previewProvider: () -> HeroPreview?,
    portraitMode: Boolean,
    showImdbRatings: Boolean,
    mdbListShowOnHero: Boolean = false,
    mdbListRatingOrder: List<String> = com.nuvio.tv.domain.model.MDBListSettings.DEFAULT_RATING_ORDER,
    trailerPlaying: () -> Boolean = { false },
    descriptionAutoScrollEnabled: Boolean = false,
    modifier: Modifier = Modifier,
    logoHeight: Dp = 100.dp
) {
    val latestPreviewProvider = rememberUpdatedState(previewProvider)
    val currentPreview by remember { derivedStateOf { latestPreviewProvider.value() } }
    val displayPreview = currentPreview ?: return

    Box(
        modifier = modifier,
        contentAlignment = Alignment.BottomStart
    ) {
        HeroTitleContent(
            previewProvider = { displayPreview },
            logoHeight = logoHeight,
            portraitMode = portraitMode,
            showImdbRatings = showImdbRatings,
            mdbListShowOnHero = mdbListShowOnHero,
            mdbListRatingOrder = mdbListRatingOrder,
            trailerPlaying = trailerPlaying,
            descriptionAutoScrollEnabled = descriptionAutoScrollEnabled
        )
    }
}

@Composable
private fun HeroTitleContent(
    previewProvider: () -> HeroPreview?,
    logoHeight: Dp,
    portraitMode: Boolean,
    showImdbRatings: Boolean,
    mdbListShowOnHero: Boolean = false,
    mdbListRatingOrder: List<String> = com.nuvio.tv.domain.model.MDBListSettings.DEFAULT_RATING_ORDER,
    trailerPlaying: () -> Boolean = { false },
    descriptionAutoScrollEnabled: Boolean = false
) {
    val preview = previewProvider() ?: return
    val highlighterEnabled = LocalRecompositionHighlighterEnabled.current
    val descriptionMaxLines = 4
    val descriptionScale = if (portraitMode) 0.90f else 1f
    val titleScale = if (portraitMode) 0.92f else 1f
    val metaScale = 1f
    val titleSpacing = NuvioTheme.spacing.sm * titleScale
    val metaSpacing = NuvioTheme.spacing.sm * metaScale
    val imdbMetaSpacing = NuvioTheme.spacing.xs * metaScale
    val context = LocalContext.current
    val density = LocalDensity.current
    val headlineLarge = MaterialTheme.typography.headlineLarge
    val labelMedium = MaterialTheme.typography.labelMedium
    val bodyMedium = MaterialTheme.typography.bodyMedium
    val logoMaxWidthPx = remember(density) { with(density) { 220.dp.roundToPx() } }
    val logoHeightPx = remember(density) { with(density) { 100.dp.roundToPx() } }

    val logoModel = remember(context, preview.logo, logoMaxWidthPx, logoHeightPx) {
        preview.logo?.takeIf { it.isNotBlank() }?.let {
            ImageRequest.Builder(context)
                .data(it)
                .crossfade(false)
                .size(width = logoMaxWidthPx, height = logoHeightPx)
                .build()
        }
    }
    // Same idea as in HeroTitleBlock: only a flip of the result should recompose this content.
    val latestTrailerPlaying = rememberUpdatedState(trailerPlaying)
    val trailerPlayingValue by remember { derivedStateOf { latestTrailerPlaying.value() } }
    val metaAlpha by animateFloatAsState(
        targetValue = if (trailerPlayingValue) 0f else 1f,
        animationSpec = tween(durationMillis = 480),
        label = "heroMetaFade"
    )
    val scaledTitleStyle = remember(headlineLarge, titleScale) {
        headlineLarge.copy(
            fontSize = headlineLarge.fontSize * titleScale,
            lineHeight = headlineLarge.lineHeight * titleScale
        )
    }
    val scaledDescriptionStyle = remember(bodyMedium, descriptionScale) {
        bodyMedium.copy(
            fontSize = bodyMedium.fontSize * descriptionScale,
            lineHeight = bodyMedium.lineHeight * descriptionScale
        )
    }

    Column(
        modifier = if (highlighterEnabled) Modifier.recompositionHighlighter() else Modifier,
        verticalArrangement = Arrangement.spacedBy(titleSpacing)
    ) {
        // A slow or broken logo must never leave a blank title. Key the painter
        // to avoid showing the previous title for a frame when focus changes.
        val logo = logoModel?.let { model ->
            key(model) {
                val painter = rememberAsyncImagePainter(model = model, contentScale = ContentScale.Fit)
                val state by painter.state.collectAsState()
                (state as? AsyncImagePainter.State.Success)?.painter
            }
        }
        if (logo != null) {
            Image(
                painter = logo,
                contentDescription = preview.title,
                modifier = Modifier
                    .height(logoHeight)
                    .widthIn(min = 100.dp, max = 220.dp)
                    .fillMaxWidth(),
                contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart
            )
        } else if (preview.title.isNotBlank()) {
            Text(
                text = preview.title,
                style = scaledTitleStyle,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        val localizedStatus = rememberHeroStatusBadgeText(preview.statusText, preview.isSeries)
        val secondaryMeta = remember(
            preview.secondaryHighlightText,
            preview.ageRatingText,
            localizedStatus,
            preview.languageText
        ) {
            ModernHeroSecondaryMeta(
                highlightText = preview.secondaryHighlightText?.trim()?.takeIf { it.isNotBlank() },
                ageRating = heroAgeRatingBadgeText(preview.ageRatingText),
                status = localizedStatus,
                details = buildList {
                    preview.languageText?.trim()?.takeIf { it.isNotBlank() }?.let(::add)
                }
            )
        }

        val secondaryHighlightText = secondaryMeta.highlightText
        val ageRatingBadge = secondaryMeta.ageRating
        val statusBadge = secondaryMeta.status
        val secondaryDetails = secondaryMeta.details
        val hasSecondaryBadge = ageRatingBadge != null || statusBadge != null
        val hasImdbRatingForLayout = !preview.imdbText.isNullOrBlank()
        val hasMdbListRatings = mdbListShowOnHero && preview.mdbListRatings != null && !preview.mdbListRatings.isEmpty()
        // When MDBList ratings are shown, don't reserve space for standalone IMDb badge.
        val reserveImdbInPrimary = !hasMdbListRatings && !preview.isSeries && !hasSecondaryBadge && hasImdbRatingForLayout
        val reserveImdbInPrimaryWithHighlight = reserveImdbInPrimary && secondaryHighlightText == null
        val reserveImdbInSecondary = !hasMdbListRatings && hasImdbRatingForLayout &&
            (preview.isSeries || hasSecondaryBadge || secondaryHighlightText != null)
        val showImdbInPrimaryWithHighlight = showImdbRatings && reserveImdbInPrimaryWithHighlight
        val showImdbInSecondary = showImdbRatings && reserveImdbInSecondary

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = metaAlpha },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metaSpacing)
        ) {
            val leadingMetaText = remember(preview.contentTypeText, preview.genres, context) {
                buildList {
                    preview.contentTypeText?.takeIf { it.isNotBlank() }?.let(::add)
                    preview.genres.firstOrNull()?.takeIf { it.isNotBlank() }?.let { genre ->
                        add(com.nuvio.tv.ui.util.localizedGenreLabel(context, genre))
                    }
                }.joinToString(separator = " • ")
            }
            val hasLeadingMeta = leadingMetaText.isNotBlank()

            val runtimeText = preview.runtimeText
            val yearText = preview.yearText
            val hasTrailingMeta = !runtimeText.isNullOrBlank() ||
                !yearText.isNullOrBlank() ||
                reserveImdbInPrimaryWithHighlight

            if (hasLeadingMeta) {
                Text(
                    text = leadingMetaText,
                    style = labelMedium,
                    color = NuvioTheme.colors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (hasTrailingMeta) {
                        Modifier.weight(1f, fill = false)
                    } else {
                        Modifier
                    }
                )
            }

            if (hasTrailingMeta) {
                if (hasLeadingMeta) {
                    HeroMetaDivider(metaScale)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(metaSpacing)
                ) {
                    if (!runtimeText.isNullOrBlank()) {
                        Text(
                            text = runtimeText,
                            style = labelMedium,
                            color = NuvioTheme.colors.TextSecondary,
                            maxLines = 1
                        )
                    }
                    if (!runtimeText.isNullOrBlank() && !yearText.isNullOrBlank()) {
                        HeroMetaDivider(metaScale)
                    }
                    if (!yearText.isNullOrBlank()) {
                        Text(
                            text = yearText,
                            style = labelMedium,
                            color = NuvioTheme.colors.TextSecondary,
                            maxLines = 1
                        )
                    }
                    if (reserveImdbInPrimaryWithHighlight) {
                        HeroImdbMeta(
                            imdbText = preview.imdbText.orEmpty(),
                            textStyle = labelMedium,
                            textColor = NuvioTheme.colors.TextSecondary,
                            logoSize = NuvioTheme.spacing.xl * metaScale,
                            spacing = imdbMetaSpacing,
                            visible = showImdbInPrimaryWithHighlight
                        )
                    }
                }
            }
        }

        if (secondaryHighlightText != null || ageRatingBadge != null || reserveImdbInSecondary || statusBadge != null || secondaryDetails.isNotEmpty() || hasMdbListRatings) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = metaAlpha },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metaSpacing)
            ) {
                val semiBoldLabelMedium = remember(labelMedium) { labelMedium.copy(fontWeight = FontWeight.SemiBold) }
        secondaryHighlightText?.let { text ->
                    Text(
                        text = text,
                        style = semiBoldLabelMedium,
                        color = NuvioTheme.colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (secondaryHighlightText != null && (hasSecondaryBadge || reserveImdbInSecondary || secondaryDetails.isNotEmpty() || hasMdbListRatings)) {
                    HeroMetaDivider(
                        scale = metaScale,
                        visible = hasSecondaryBadge || showImdbInSecondary || secondaryDetails.isNotEmpty() || hasMdbListRatings
                    )
                }
                HeroAgeRatingStatusBadges(
                    ageRatingBadge = ageRatingBadge,
                    statusBadge = statusBadge,
                    textStyle = labelMedium,
                    contentColor = NuvioTheme.colors.TextPrimary
                )
                if ((ageRatingBadge != null || statusBadge != null) && (reserveImdbInSecondary || secondaryDetails.isNotEmpty() || hasMdbListRatings)) {
                    HeroMetaDivider(
                        scale = metaScale,
                        visible = showImdbInSecondary || secondaryDetails.isNotEmpty() || hasMdbListRatings
                    )
                }
                if (reserveImdbInSecondary) {
                    HeroImdbMeta(
                        imdbText = preview.imdbText.orEmpty(),
                        textStyle = labelMedium,
                        textColor = NuvioTheme.colors.TextSecondary,
                        logoSize = NuvioTheme.spacing.xl * metaScale,
                        spacing = imdbMetaSpacing,
                        visible = showImdbInSecondary
                    )
                }
                if (reserveImdbInSecondary && secondaryDetails.isNotEmpty()) {
                    HeroMetaDivider(
                        scale = metaScale,
                        visible = showImdbInSecondary
                    )
                }
                secondaryDetails.forEachIndexed { index, value ->
                    Text(
                        text = value,
                        style = labelMedium,
                        color = NuvioTheme.colors.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (index < secondaryDetails.lastIndex) {
                        HeroMetaDivider(metaScale)
                    }
                }
                // MDBList ratings inline after other secondary meta.
                if (showImdbRatings && hasMdbListRatings) {
                    // Divider before MDBList ratings is already handled by the
                    // badge/IMDb/details divider logic above â€” only add one
                    // when IMDb or details were the last visible element.
                    if (showImdbInSecondary || secondaryDetails.isNotEmpty()) {
                        HeroMetaDivider(metaScale)
                    }
                    com.nuvio.tv.ui.components.MDBListRatingsRow(
                        ratings = preview.mdbListRatings!!,
                        maxItems = 3,
                        order = mdbListRatingOrder
                    )
                }
            }
        }

        preview.description?.takeIf { it.isNotBlank() }?.let { description ->
            AutoScrollingText(
                text = description,
                style = scaledDescriptionStyle.copy(textDirection = description.contentTextDirection()),
                color = NuvioTheme.colors.TextPrimary,
                maxLines = descriptionMaxLines,
                autoScrollEnabled = descriptionAutoScrollEnabled,
                paused = trailerPlaying,
                modifier = Modifier.graphicsLayer { alpha = metaAlpha }
            )
        }
    }
}

@Composable
private fun HeroImdbMeta(
    imdbText: String,
    textStyle: androidx.compose.ui.text.TextStyle,
    textColor: Color,
    logoSize: androidx.compose.ui.unit.Dp,
    spacing: androidx.compose.ui.unit.Dp,
    visible: Boolean = true
) {
    Row(
        modifier = Modifier
            .graphicsLayer { alpha = if (visible) 1f else 0f }
            .then(if (visible) Modifier else Modifier.clearAndSetSemantics {}),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing)
    ) {
        ImdbRatingSourceLabel(
            logoModifier = Modifier.size(logoSize),
            textStyle = textStyle,
            textColor = textColor
        )
        Text(
            text = imdbText,
            style = textStyle,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HeroMetaDivider(
    scale: Float,
    visible: Boolean = true
) {
    Box(
        modifier = Modifier
            .size((NuvioTheme.spacing.xs * scale).coerceAtLeast(NuvioTheme.spacing.xxs))
            .clip(RoundedCornerShape(percent = 50))
            .graphicsLayer { alpha = if (visible) 1f else 0f }
            .background(NuvioTheme.colors.TextTertiary.copy(alpha = 0.78f))
    )
}

internal const val HOME_HERO_TRAILER_OWNER = "home_hero"
internal const val HERO_BACKDROP_HOLD_MS = 1000L
private const val HERO_TRAILER_HOLD_MS = 700L
private const val HERO_TRAILER_RELEASE_DELAY_MS = 1000L
