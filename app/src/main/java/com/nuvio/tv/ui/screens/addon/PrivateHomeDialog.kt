@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.addon

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import com.nuvio.tv.ui.theme.LocalTouchSettings
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.usenet.NewznabClient
import com.nuvio.tv.core.usenet.UsenetSettings
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import com.nuvio.tv.data.privatehome.PrivateUsenet
import com.nuvio.tv.data.local.PrivateChange
import com.nuvio.tv.data.local.PrivateHomeStore
import com.nuvio.tv.data.local.PrivatePinLocked
import com.nuvio.tv.data.local.WrongPrivatePin
import com.nuvio.tv.data.privatehome.privateRequest
import com.nuvio.tv.data.repository.AddonRepositoryImpl
import com.nuvio.tv.data.repository.TrackingAddonPermissions
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.ui.screens.ambient.AmbientDialogEffect
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** No session data on the back stack, in a SavedStateHandle or in this ViewModel. */
@HiltViewModel
internal class PrivateHomeViewModel @Inject constructor(
    val profiles: ProfileManager,
    val store: PrivateHomeStore,
    private val sources: UsenetSourceSettings,
    private val settings: UsenetSettings,
    private val indexers: NewznabClient,
    private val permissions: TrackingAddonPermissions,
    private val repository: AddonRepositoryImpl
) : ViewModel() {
    suspend fun usenet(owner: Int): PrivateUsenet? = withContext(kotlinx.coroutines.Dispatchers.IO) {
        privateRequest {
            sources.read(owner).takeIf { it.ready || it.nzbIndexReady }?.let { PrivateUsenet(it, settings.settings.value, indexers) }
        }
    }

    suspend fun change(owner: Int, pin: String, change: PrivateChange, url: String, setup: Boolean = false) =
        withContext(NonCancellable) {
            val urls = store.access(owner, pin, setup, change, url, repository::onPublicSourcesChanged)
            if (change != PrivateChange.REMOVE) permissions.revoke(owner, url)
            urls
        }
}

internal class PrivateSession(val pin: String, urls: List<String>) {
    var urls by mutableStateOf(urls)
}

@Composable
internal fun PrivateButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    if (LocalTouchSettings.current) {
        androidx.compose.material3.FilledTonalButton(onClick, modifier.heightIn(min = 48.dp), enabled = enabled,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
            CompositionLocalProvider(androidx.tv.material3.LocalContentColor provides androidx.compose.material3.LocalContentColor.current) {
                content()
            }
        }
    } else androidx.tv.material3.Button(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
}

@Composable
internal fun PrivateWindow(onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = SecureFlagPolicy.SecureOn
        )
    ) {
        AmbientDialogEffect(onClose)
        Box(
            Modifier.fillMaxSize().background(NuvioTheme.colors.Background).then(
                if (LocalTouchSettings.current) Modifier.safeDrawingPadding().imePadding().padding(14.dp)
                else Modifier.padding(32.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (LocalTouchSettings.current) {
                CompositionLocalProvider(androidx.tv.material3.LocalContentColor provides NuvioTheme.colors.TextPrimary,
                    content = content)
            } else content()
        }
    }
}

@Composable
internal fun PrivateHomeDialog(
    moving: Addon?,
    onMoved: () -> Unit,
    onClose: () -> Unit,
    vm: PrivateHomeViewModel = hiltViewModel()
) {
    val owner = remember { vm.profiles.activeProfileId.value }
    val current by vm.profiles.activeProfileId.collectAsState()
    val profiles by vm.profiles.profiles.collectAsState()
    val ready by vm.profiles.activeProfileReady.collectAsState()
    val profile = profiles.find { it.id == current }
    if (!ready || current != owner || profile == null || AddonManagementAccess.isReadOnly(profile)) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onClose() }
    var unlocked by remember { mutableStateOf<PrivateSession?>(null) }
    PrivateWindow(onClose) {
        val session = unlocked
        if (session == null) {
            PrivateGate(
                moving = moving,
                configured = { vm.store.configured(owner) },
                authenticate = { pin, create ->
                    if (moving == null) vm.store.access(owner, pin, setup = create)
                    else vm.change(owner, pin, PrivateChange.ADD, moving.baseUrl, create)
                },
                close = onClose
            ) {
                if (moving != null) onMoved()
                unlocked = it
            }
        } else {
            val usenet by produceState<PrivateUsenet?>(null, session) { value = vm.usenet(owner) }
            PrivateBrowser(session, onClose, usenet) { change, url ->
                session.urls = vm.change(owner, session.pin, change, url)
            }
        }
    }
}

@Composable
internal fun PrivateGate(
    moving: Addon?,
    configured: suspend () -> Boolean,
    authenticate: suspend (String, Boolean) -> List<String>,
    close: () -> Unit,
    open: (PrivateSession) -> Unit
) {
    val touch = LocalTouchSettings.current
    var setup by remember { mutableStateOf<Boolean?>(null) }
    var firstPin by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        setup = privateRequest { !configured() }
        if (setup == null) error = R.string.private_failed
        if (!touch) focus.requestFocusAfterFrames()
    }
    LaunchedEffect(pin) {
        if (pin.length != 4) return@LaunchedEffect
        val create = setup ?: return@LaunchedEffect
        if (create && firstPin == null) {
            firstPin = pin
        } else if (create && firstPin != pin) {
            firstPin = null
            error = R.string.private_mismatch
        } else {
            val urls = privateRequest {
                try {
                    authenticate(pin, create)
                } catch (e: WrongPrivatePin) {
                    error = R.string.private_wrong
                    null
                } catch (e: PrivatePinLocked) {
                    error = R.string.private_locked
                    null
                }
            }
            if (urls != null) {
                open(PrivateSession(pin, urls))
                return@LaunchedEffect
            }
            if (error == null) error = R.string.private_failed
        }
        pin = ""
    }
    fun digit(value: Int) {
        if (setup != null && pin.length < 4) {
            error = null
            pin += value
        }
    }
    Column(
        Modifier.width(if (touch) 390.dp else 580.dp)
            .then(if (touch) Modifier.verticalScroll(rememberScrollState()) else Modifier).onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            val number = key.keyCode - android.view.KeyEvent.KEYCODE_0
            if (number !in 0..9) false else {
                if (key.action == android.view.KeyEvent.ACTION_DOWN && key.repeatCount == 0) digit(number)
                true
            }
        },
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            if (moving == null) stringResource(R.string.private_home)
            else stringResource(R.string.private_confirm_move, moving.displayName),
            style = MaterialTheme.typography.headlineSmall, maxLines = if (touch) 3 else 1
        )
        Text(stringResource(if (moving == null) R.string.private_session_info else R.string.private_move_info),
            style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
        val padWidth = if (touch) Modifier.fillMaxWidth() else Modifier
        if (setup != null) {
            Text(stringResource(when {
                firstPin != null -> R.string.private_repeat
                setup == true -> R.string.private_setup
                else -> R.string.private_unlock
            }))
            Text("●  ".repeat(pin.length) + "○  ".repeat(4 - pin.length))
            repeat(3) { row ->
                Row(padWidth, horizontalArrangement = Arrangement.spacedBy(if (touch) 6.dp else 14.dp)) {
                    repeat(3) { col ->
                        val number = row * 3 + col + 1
                        PrivateButton(
                            onClick = { digit(number) },
                            modifier = (if (touch) Modifier.weight(1f) else Modifier.width(110.dp)).then(if (number == 1) Modifier.focusRequester(focus) else Modifier)
                        ) { Text(number.toString()) }
                    }
                }
            }
        }
        Row(padWidth, horizontalArrangement = Arrangement.spacedBy(if (touch) 6.dp else 14.dp)) {
            PrivateButton(onClick = close, modifier = (if (touch) Modifier.weight(1f) else Modifier.width(110.dp)).then(if (setup == null) Modifier.focusRequester(focus) else Modifier)) {
                Text(stringResource(R.string.action_cancel))
            }
            if (setup != null) {
                PrivateButton(onClick = { digit(0) }, modifier = (if (touch) Modifier.weight(1f) else Modifier.width(110.dp))) { Text("0") }
                PrivateButton(onClick = { if (pin.length < 4) pin = pin.dropLast(1) }, modifier = (if (touch) Modifier.weight(1f) else Modifier.width(110.dp))) {
                    Text(stringResource(R.string.private_erase))
                }
            }
        }
        error?.let { Text(stringResource(it), color = NuvioTheme.colors.Error) }
    }
}
