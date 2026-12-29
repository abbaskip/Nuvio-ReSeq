package com.nuvio.tv.mobile

import android.os.Bundle
import com.nuvio.tv.livetv.sports.SportsAddonSource
import com.nuvio.tv.livetv.sports.playSportsAddon
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.data.simkl.SimklRewatchConsentRepository
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import com.nuvio.tv.core.runtime.PluginRuntimeHooks
import com.nuvio.tv.core.player.LocalTrailerPlayerPool
import com.nuvio.tv.core.player.TrailerPlayerPool
import com.nuvio.tv.core.storage.DatabaseVersions
import com.nuvio.tv.core.sync.StartupSyncService
import com.nuvio.tv.data.local.ThemeDataStore
import com.nuvio.tv.domain.model.AppFont
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.ThemeSelection
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.components.DatabaseCompatibilityNotice
import com.nuvio.tv.ui.components.StartupLoadingState
import com.nuvio.tv.ui.components.StartupSplashScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MobileActivity : androidx.fragment.app.FragmentActivity() {
    @Inject internal lateinit var casting: MobileCasting
    @Inject lateinit var rewatchConsent: SimklRewatchConsentRepository
    @Inject lateinit var themes: ThemeDataStore
    @Inject lateinit var offlineWatches: com.nuvio.tv.data.repository.OfflineWatchQueue
    @Inject internal lateinit var trailerNetwork: MobileTrailerNetwork
    @Inject lateinit var trailerPlayerPool: TrailerPlayerPool
    @Inject lateinit var profileLocks: com.nuvio.tv.data.local.ProfileLockStateDataStore
    @Inject lateinit var profileManager: com.nuvio.tv.core.profile.ProfileManager
    @Inject lateinit var trackerRegistrationHistory: dagger.Lazy<com.nuvio.tv.ui.components.TrackerRegistrationHistory>
    @Inject lateinit var driveSync: dagger.Lazy<com.nuvio.tv.livetv.sync.LiveTvDriveSync>
    @Inject lateinit var sync: StartupSyncService
    @Inject lateinit var reseqCloud: com.nuvio.tv.core.sync.ReSeqCloudSync
    @Inject lateinit var externalPlayer: com.nuvio.tv.core.player.ExternalPlaybackTracker
    @Inject lateinit var projection: com.nuvio.tv.core.tracking.TrackingProgressRefreshCoordinator
    private val externalLauncher = registerForActivityResult(MobileExternalPlayerContract()) { result ->
        if (ready) {
            externalPlayer.onActivityResult(result)
            lifecycleScope.launch { projection.refreshProjection() }
        }
    }
    @Inject lateinit var sports: dagger.Lazy<com.nuvio.tv.livetv.sports.SportsRepository>
    private var ready = false
    private var firstResume = true

    @javax.inject.Inject lateinit var customCatalogs: com.nuvio.tv.data.local.CustomCatalogStore

    override fun onCreate(savedInstanceState: Bundle?) {
        MobileCrashTrace.install(applicationContext)
        installSplashScreen()
        super.onCreate(savedInstanceState)
        DatabaseVersions.blockingIssue(this)?.let {
            DatabaseCompatibilityNotice.show(this, it)
            return
        }
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                customCatalogs.syncWhileVisible()
            }
        }
        ready = true
        casting.initialize()
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            driveSync.get().startSourceOrderSync()
        }
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                combine(profileManager.activeProfileId, trailerNetwork.hasNetwork,
                    com.nuvio.tv.core.player.PlayerSessionTracker.isSessionOpen) { profile, online, playing ->
                    profile.takeIf { online && !playing }
                }.collectLatest { profile ->
                    if (profile == null) return@collectLatest
                    while (true) {
                        offlineWatches.pending(profile).first { it.isNotEmpty() }
                        try {
                            if (offlineWatches.deliver(profile)) projection.refreshConnected(TrackingRefreshIntent.INVALIDATED)
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { android.util.Log.w("OfflineHistory", "Delivery deferred (${e.javaClass.simpleName})") }
                        kotlinx.coroutines.delay(60_000)
                    }
                }
            }
        }
        lifecycleScope.launch {
            var hadPlayer = false
            com.nuvio.tv.core.player.PlayerSessionTracker.isSessionOpen.collectLatest { open ->
                if (open) hadPlayer = true
                else if (hadPlayer) {
                    hadPlayer = false
                    kotlinx.coroutines.delay(750)
                    sync.requestNavigationSync()
                    projection.refreshConnected(TrackingRefreshIntent.INVALIDATED)
                }
            }
        }
        externalPlayer.activityLauncher = externalLauncher
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        PluginRuntimeHooks.onActivityCreate(this)
        setContent {
            val selection by themes.themeSelection.collectAsStateWithLifecycle(ThemeSelection())
            val animatedCovers by themes.animatedCollectionCovers.collectAsStateWithLifecycle(false)
            val amoled by themes.amoledMode.collectAsStateWithLifecycle(false)
            val surfaces by themes.amoledSurfacesMode.collectAsStateWithLifecycle(false)
            val font by themes.selectedFont.collectAsStateWithLifecycle(AppFont.Default)
            NuvioTheme(appFont = font, appTheme = selection.theme ?: AppTheme.WHITE, customThemeColors = selection.customColors,
                amoledMode = amoled, amoledSurfacesMode = surfaces) {
                MaterialTheme(colorScheme = mobileColorScheme(NuvioTheme.colors)) {
                    val active by profileManager.activeProfileId.collectAsStateWithLifecycle()
                    val locks by profileLocks.pinEnabled.collectAsStateWithLifecycle(initialValue = null)
                    var unlockedProfile by remember { mutableStateOf<Int?>(null) }
                    MobileStartup(freshLaunch = savedInstanceState == null, ready = locks != null) {
                        key(active) {
                            val locked = locks?.get(active) == true
                            when {
                                locks == null -> CircularProgressIndicator()
                                locked && unlockedProfile != active -> ProfileUnlock(active, unlocked = { unlockedProfile = active })
                                else -> CompositionLocalProvider(LocalSelectedProfile provides { id -> unlockedProfile = id },
                                    LocalAnimatedCollectionCovers provides animatedCovers,
                                    LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                                    ProvidePlaybackServices {
                                        MobileShell(active, sports.get(), sync::requestNavigationSync)
                                        com.nuvio.tv.ui.components.TrackerRegistrationNotice(active, trackerRegistrationHistory)
                                        MobileRewatchPrompt(rewatchConsent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    internal fun ProvidePlaybackServices(content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalCasting provides casting,
            com.nuvio.tv.ui.screens.settings.LocalIsolatedCastControl provides { http, url, headers, player ->
                MobileIsolatedCastButton(http, url, headers, player, casting)
            },
            LocalTrailerNetwork provides trailerNetwork,
            LocalTrailerPlayerPool provides trailerPlayerPool,
            content = content
        )
    }

    override fun onResume() {
        super.onResume()
        if (!ready) return
        val intent = if (firstResume) TrackingRefreshIntent.INVALIDATED else TrackingRefreshIntent.AUTOMATIC
        firstResume = false
        lifecycleScope.launch { projection.refreshConnected(intent) }
    }

    override fun onStart() {
        super.onStart()
        if (!ready) return
        externalPlayer.raiseAutoNextOverlayOnReturn()
        sports.get().setForeground(true)
        sync.requestForegroundSync()
        sync.startPeriodicSurfacePulls()
        reseqCloud.setForeground(true)
    }

    override fun onStop() {
        if (ready) {
            externalPlayer.onExternalPlayerCoveredApp()
            sports.get().setForeground(false)
            sync.stopPeriodicSurfacePulls()
            reseqCloud.setForeground(false)
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (ready && externalPlayer.activityLauncher === externalLauncher) externalPlayer.activityLauncher = null
        if (ready) PluginRuntimeHooks.onActivityDestroy()
        super.onDestroy()
    }
}

@Composable
private fun MobileStartup(freshLaunch: Boolean, ready: Boolean, content: @Composable () -> Unit) {
    // Keep the animation outside the profile key so switching profiles never starts it again.
    val splash = remember { StartupLoadingState() }
    SideEffect { splash.complete = ready }
    val visible = freshLaunch && (splash.animationPlaying != false || !ready)
    val splashAlpha by animateFloatAsState(if (visible) 1f else 0f, tween(300), label = "mobileStartup")
    val skip = { splash.animationPlaying = false }
    Box(Modifier.fillMaxSize()) {
        // Let Home load behind the video without exposing its controls to touch or TalkBack.
        Box(if (splashAlpha > 0f) Modifier.clearAndSetSemantics { } else Modifier) { content() }
        if (splashAlpha > 0f) {
            BackHandler(onBack = skip)
            StartupSplashScreen(
                loadingState = splash,
                modifier = Modifier.graphicsLayer { alpha = splashAlpha }
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        onClickLabel = stringResource(R.string.skip_generic),
                        onClick = skip
                    )
            )
        }
    }
}

internal enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    SEARCH("Search", Icons.Default.Search), LIBRARY("Library", Icons.Default.Bookmarks),
    GUIDE("Live TV", Icons.Default.LiveTv), SPORTS("Sports", Icons.Default.Sports),
    CALENDAR("Calendar", Icons.Default.CalendarMonth), SOURCES("Settings", Icons.Default.Settings)
}

@Composable
private fun MobileShell(profile: Int, sports: com.nuvio.tv.livetv.sports.SportsRepository, onReturnHome: () -> Unit, live: LiveTvViewModel = hiltViewModel()) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    LaunchedEffect(profile) {
        var previous: String? = null
        snapshotFlow { tab.name }.collect { current ->
            if (com.nuvio.tv.core.sync.shouldRefreshWatchStateOnNavigation(previous, current, Tab.HOME.name)) onReturnHome()
            previous = current
        }
    }
    var returnTab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var inVodPlayer by remember { mutableStateOf(false) }
    var liveSetup by rememberSaveable { mutableStateOf(false) }
    val holder = rememberSaveableStateHolder()
    val nativeVm: com.nuvio.tv.ui.components.ConnectViewModel = hiltViewModel()
    val native = nativeVm.controller
    val routing = remember(profile, native) { MobileDestinationRouting(native) }
    val attached by native.attached.collectAsStateWithLifecycle()
    val remoteQueue = attached?.let { tv ->
        com.nuvio.tv.ui.components.QueueDestination(tv.name) { action, next ->
            if (native.attached.value?.session == tv.session) {
                val op = if (next) com.nuvio.tv.core.playbackqueue.RemoteOperation.PLAY_NEXT else com.nuvio.tv.core.playbackqueue.RemoteOperation.ENQUEUE
                native.send(native.command(op, action = action))
            }
        }
    }
    val activity = androidx.activity.compose.LocalActivity.current
    DisposableEffect(profile, native, activity) {
        native.enrollment.enter(profile)
        onDispose { native.leaveSurface(profile, activity?.let { it.isFinishing || it.isChangingConfigurations || it.isDestroyed } == true) }
    }
    val hostContext = androidx.compose.ui.platform.LocalContext.current
    androidx.lifecycle.compose.LifecycleResumeEffect(native, attached != null) {
        if (attached != null) {
            ConnectNotificationService.start(hostContext)
            native.send(native.command(com.nuvio.tv.core.playbackqueue.RemoteOperation.HEARTBEAT))
        } else native.resumeSaved()
        onPauseOrDispose { }
    }
    val cast = LocalCasting.current
    val castState by cast.state.collectAsStateWithLifecycle()
    LaunchedEffect(attached?.session) { if (attached != null && cast.state.value.device != null) cast.detachController() }
    com.nuvio.tv.livetv.ui.KeepScreenAwake(castState.device != null && (castState.loading || castState.item != null))
    castState.error?.let { message ->
        AlertDialog(onDismissRequest = cast::dismissError, title = { Text("Chromecast") }, text = { Text(message) },
            confirmButton = {
                if (castState.compatibilityAvailable) TextButton(onClick = cast::tryCompatibility) { Text("Try compatibility mode") }
                else TextButton(onClick = cast::dismissError) { Text("OK") }
            },
            dismissButton = { if (castState.compatibilityAvailable) TextButton(onClick = cast::dismissError) { Text("Cancel") } })
    }
    var playing by remember { mutableStateOf(false) }
    var multiview by rememberSaveable { mutableStateOf(false) }
    val exitPlayer = { live.playback.stop(); playing = false }
    val watchFixture: WatchFixture = { channel, event ->
        if (channel.sourceId == SportsAddonSource.SOURCE_ID) {
            live.playback.playSportsAddon(channel, event)
            playing = true
        } else routing.live(channel) {
            live.preview(channel)
            live.playback.selectSportsEvent(channel.key, event)
            playing = true
        }
    }
    BackHandler(playing || multiview || tab != Tab.HOME) {
        if (multiview) multiview = false else if (playing) exitPlayer() else tab = if (tab.isLiveSection) returnTab else Tab.HOME
    }
    val c = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().background(c.background).safeDrawingPadding()) {
        val tablet = minOf(maxWidth, maxHeight) >= 600.dp
        val wide = maxWidth > maxHeight
        val tabWidth = if (tablet) 512.dp else maxWidth
        val select: (Tab) -> Unit = { next ->
            if (next.isLiveSection && !tab.isLiveSection) returnTab = tab
            tab = next
        }
        val content: @Composable () -> Unit = {
            holder.SaveableStateProvider(tab.name) {
                when (tab) {
                    Tab.HOME, Tab.SEARCH, Tab.LIBRARY -> MobileCatalog(tab, { inVodPlayer = it })
                    Tab.GUIDE, Tab.SPORTS, Tab.CALENDAR -> Column {
                        if (!inVodPlayer) LiveSectionBar(tab, wide = wide,
                            back = { tab = returnTab }, section = { tab = it }, multiview = { multiview = true })
                        when (tab) {
                            Tab.GUIDE -> MobileCatalog(tab, { inVodPlayer = it }, guideContent = { find ->
                                MobileGuide(live, onTune = { routing.live(it) { live.preview(it); playing = true } }, onReplay = { playing = true },
                                    onSetup = { liveSetup = true; tab = Tab.SOURCES }, onFind = find)
                            })
                            Tab.SPORTS -> MobileSports(onWatch = watchFixture)
                            else -> MobileCatalog(tab, { inVodPlayer = it }, onWatch = watchFixture)
                        }
                    }
                    Tab.SOURCES -> MobileSettings(liveSetup, { liveSetup = false })
                }
            }
        }
        CompositionLocalProvider(LocalDestinationRouting provides routing) {
        if (multiview) Box(Modifier.fillMaxSize()) {
            MobileMultiview({ multiview = false })
            Box(Modifier.align(Alignment.TopEnd)) { MobileCastButton() }
        }
        else if (playing) MobilePlayer(live, exitPlayer)
        else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!inVodPlayer && (tab == Tab.HOME || tab == Tab.SOURCES)) MobileUpdatePrompt()
            val tabs: @Composable () -> Unit = {
                Row(Modifier.widthIn(max = tabWidth).fillMaxWidth().background(c.surface)) {
                    listOf(Tab.HOME, Tab.SEARCH, Tab.LIBRARY, Tab.GUIDE, Tab.SOURCES).forEach {
                        NavItem(it, if (tab in listOf(Tab.SPORTS, Tab.CALENDAR)) Tab.GUIDE else tab, Modifier.weight(1f), select)
                    }
                    Box(Modifier.align(Alignment.CenterVertically)) { MobileCastButton() }
                }
            }
            if (tablet && !inVodPlayer && !tab.isLiveSection) tabs()
            Box(Modifier.fillMaxWidth().weight(1f)) {
                CompositionLocalProvider(LocalMobileReplay provides { replay ->
                    val channel = live.channelByKey(replay.channelKey)
                    (channel != null && live.playCatchup(channel, replay.program)).also { if (it) playing = true }
                }, com.nuvio.tv.ui.components.LocalQueueDestination provides remoteQueue) { content() }
            }
            MobileNativeBar(routing, live)
            MobileCastBar(cast, castState, sources = { video -> tab = Tab.HOME; cast.requestedSources.value = video },
                channels = { tab = Tab.GUIDE })
            if (!tablet && !inVodPlayer && !tab.isLiveSection) tabs()
        }
        MobileDestinationPrompt(routing)
        com.nuvio.tv.ui.components.ConnectPairDialog(native.enrollment, "TV")
        }
        MobileReminders(profile, sports) { channel ->
            tab = Tab.GUIDE
            multiview = false
            routing.live(channel) { live.preview(channel); playing = true }
        }
    }
}

private val Tab.isLiveSection get() = this == Tab.GUIDE || this == Tab.SPORTS || this == Tab.CALENDAR

@Composable
private fun LiveSectionBar(current: Tab, wide: Boolean, back: () -> Unit, section: (Tab) -> Unit, multiview: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(colors.surface), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) {
            Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, "Leave Live TV", Modifier.size(19.dp))
        }
        LiveSectionTab("Guide", Icons.Default.ViewList, current == Tab.GUIDE, wide) { section(Tab.GUIDE) }
        LiveSectionTab("Sports", Icons.Default.SportsSoccer, current == Tab.SPORTS, wide) { section(Tab.SPORTS) }
        LiveSectionTab("Calendar", Icons.Default.CalendarMonth, current == Tab.CALENDAR, wide) { section(Tab.CALENDAR) }
        LiveSectionTab("Multiview", Icons.Default.GridView, false, wide, multiview)
        MobileCastButton()
    }
}

@Composable
private fun RowScope.LiveSectionTab(label: String, icon: ImageVector, active: Boolean, wide: Boolean, select: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.weight(1f).heightIn(min = 48.dp).selectable(active, role = Role.Tab, onClick = select),
        contentAlignment = Alignment.Center) {
        val glyph: @Composable () -> Unit = { Icon(icon, null, Modifier.size(18.dp), tint = if (active) colors.primary else colors.onSurfaceVariant) }
        val caption: @Composable () -> Unit = { Label(label, small = true, strong = active, lines = 1) }
        if (wide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { glyph(); caption() }
        else Column(horizontalAlignment = Alignment.CenterHorizontally) { glyph(); caption() }
        if (active) Spacer(Modifier.align(Alignment.BottomCenter).size(28.dp, 2.dp).background(colors.primary))
    }
}

@Composable
private fun NavItem(item: Tab, selected: Tab, modifier: Modifier, select: (Tab) -> Unit) {
    val active = selected == item
    val c = MaterialTheme.colorScheme
    Column(modifier.heightIn(min = 56.dp).selectable(active, role = Role.Tab) { select(item) },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(item.icon, null, Modifier.size(21.dp), tint = if (active) c.primary else c.onSurfaceVariant)
        Text(item.label, Modifier.padding(top = 2.dp), color = if (active) c.onSurface else c.onSurfaceVariant,
            fontSize = 12.sp, lineHeight = 15.sp, letterSpacing = 0.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
internal fun Label(text: String, modifier: Modifier = Modifier, small: Boolean = false, strong: Boolean = false,
    lines: Int = Int.MAX_VALUE) {
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurface,
        fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal, maxLines = lines,
        overflow = TextOverflow.Ellipsis, fontSize = if (small) 12.sp else 15.sp,
        lineHeight = if (small) 16.sp else 20.sp, letterSpacing = 0.sp)
}

@Composable
internal fun SectionTitle(text: String) {
    if (LocalSettingsMenu.current) {
        SettingsHeading(text)
        return
    }
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Spacer(Modifier.size(3.dp, 14.dp).background(colors.primary))
        Text(text, Modifier.weight(1f), color = colors.onSurface, fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp, lineHeight = 21.sp, letterSpacing = 0.sp)
    }
}

@Composable
internal fun Action(text: String, modifier: Modifier = Modifier, selected: Boolean? = null, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val action = if (selected == null) Modifier.clickable(role = Role.Button, onClick = onClick)
        else Modifier.selectable(selected, role = Role.Tab, onClick = onClick)
    val settings = LocalSettingsMenu.current
    val face = if (settings) {
        Modifier.background(if (selected == true) c.surfaceVariant else c.surface)
            .then(if (selected == true) Modifier.border(1.dp, c.primary) else Modifier)
    } else Modifier.mediaPanel(selected == true)
    Box(modifier.then(face).then(action)
        .heightIn(min = 48.dp).widthIn(min = 48.dp).padding(horizontal = 10.dp),
        contentAlignment = if (settings) Alignment.CenterStart else Alignment.Center) { Label(text, strong = selected == true) }
}

@Composable
private fun MobileRewatchPrompt(consent: SimklRewatchConsentRepository) {
    val question by consent.question.collectAsStateWithLifecycle()
    question?.let {
        LaunchedEffect(it) { consent.markQuestionShown() }
        AlertDialog(
            onDismissRequest = consent::dismiss,
            title = { Text(stringResource(R.string.rewatch_prompt_title)) },
            text = { Text(stringResource(R.string.rewatch_prompt_subtitle)) },
            confirmButton = { TextButton(onClick = consent::grant) { Text(stringResource(R.string.rewatch_prompt_confirm)) } },
            dismissButton = { TextButton(onClick = consent::decline) { Text(stringResource(R.string.rewatch_prompt_dismiss)) } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TouchSheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    // A modal owns a new window, but can inherit already-consumed padding from the
    // activity. Apply the host's navigation-bar space to the sheet's own content once.
    val hostNavigation = WindowInsets.navigationBarsIgnoringVisibility.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom).asPaddingValues()
    ModalBottomSheet(onDismissRequest = onClose, shape = RectangleShape, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        contentWindowInsets = { BottomSheetDefaults.windowInsets.only(WindowInsetsSides.Top) }) {
        Column(Modifier.fillMaxWidth().padding(hostNavigation).consumeWindowInsets(hostNavigation), content = content)
    }
}
