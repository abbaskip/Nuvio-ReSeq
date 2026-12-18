package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.stash.StashAddressFailure
import com.nuvio.tv.data.stash.StashAuthFailure
import com.nuvio.tv.data.stash.StashClient
import com.nuvio.tv.data.stash.StashConnection
import com.nuvio.tv.data.stash.StashPage
import com.nuvio.tv.data.stash.StashQuery
import com.nuvio.tv.data.stash.StashResponseFailure
import com.nuvio.tv.data.stash.StashStore
import com.nuvio.tv.data.stash.stashAddress
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.LocalTouchSettings
import androidx.compose.foundation.layout.FlowRow
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class StashSignIn(val label: Int) {
    PASSWORD(R.string.stash_password_sign_in), KEY(R.string.stash_key), NONE(R.string.stash_no_sign_in)
}

internal class StashSettings(private val profileId: Int?, private val store: StashStore) {
    var loaded by mutableStateOf(false)
    var readFailed by mutableStateOf(false)
    var connection by mutableStateOf<StashConnection?>(null)
    var browsing by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var firstPage: StashPage? = null
    var verifiedClient: StashClient? = null

    suspend fun load() {
        if (profileId == null) return
        try {
            store.observe(profileId).collect { saved ->
                if (saved?.hasSameSettings(connection) != true && (saved != null || connection != null)) {
                    browsing = false
                    firstPage = null
                    verifiedClient = null
                    connection = saved
                }
                loaded = true
                readFailed = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            readFailed = true
        }
        loaded = true
    }

    suspend fun save(value: StashConnection?, client: StashClient?, page: StashPage?) {
        store.save(checkNotNull(profileId), value)
        connection = value
        readFailed = false
        editing = false
        firstPage = page
        verifiedClient = client
        browsing = value != null
    }
}

@Composable
internal fun rememberStashSettings(profileId: Int?, store: StashStore): StashSettings {
    val state = remember(profileId) { StashSettings(profileId, store) }
    LaunchedEffect(state) { state.load() }
    return state
}

internal fun stashError(error: Exception) = when (error) {
    is CancellationException -> throw error
    is StashAddressFailure, is IllegalArgumentException -> R.string.stash_invalid
    is StashAuthFailure -> R.string.stash_auth_error
    is StashResponseFailure -> R.string.stash_response_error
    else -> R.string.servers_error_unreachable
}

@Composable
internal fun StashDialogs(state: StashSettings) {
    val touch = LocalTouchSettings.current
    val saved = state.connection
    if (state.browsing && saved != null) {
        androidx.compose.runtime.key(saved) {
            StashBrowser(
                client = remember(saved) { state.verifiedClient ?: StashClient(saved) },
                initialPage = state.firstPage,
                onManage = { state.editing = true },
                onClose = {
                    state.browsing = false
                    state.firstPage = null
                    state.verifiedClient = null
                }
            )
        }
    }
    if (!state.editing) return
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var address by remember { mutableStateOf(saved?.address.orEmpty()) }
    var apiKey by remember { mutableStateOf(saved?.apiKey.orEmpty()) }
    var username by remember { mutableStateOf(saved?.username.orEmpty()) }
    var password by remember { mutableStateOf(saved?.password.orEmpty()) }
    var method by remember {
        mutableStateOf(when {
            saved == null || saved.username.isNotEmpty() -> StashSignIn.PASSWORD
            saved.apiKey.isNotEmpty() -> StashSignIn.KEY
            else -> StashSignIn.NONE
        })
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    val ready = address.isNotBlank() && when (method) {
        StashSignIn.PASSWORD -> username.isNotBlank() && password.isNotEmpty()
        StashSignIn.KEY -> apiKey.isNotBlank()
        StashSignIn.NONE -> true
    }

    fun submit(remove: Boolean = false) {
        if (busy || (!remove && !ready)) return
        busy = true
        error = null
        scope.launch {
            try {
                val candidate = if (remove) null else {
                    val url = stashAddress(address).toString()
                    when (method) {
                        StashSignIn.PASSWORD -> StashConnection(url, username = username.trim(), password = password)
                        StashSignIn.KEY -> StashConnection(url, apiKey = apiKey.trim())
                        StashSignIn.NONE -> StashConnection(url)
                    }
                }
                val client = candidate?.let(::StashClient)
                val page = client?.browse(StashQuery())
                try {
                    state.save(candidate, client, page)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    error = R.string.stash_storage_error
                }
            } catch (e: Exception) {
                error = stashError(e)
            } finally {
                busy = false
            }
        }
    }

    NuvioDialog(
        onDismiss = { if (!busy) state.editing = false },
        title = stringResource(R.string.stash_name),
        subtitle = stringResource(R.string.stash_setup),
        width = 640.dp,
        contentSpacing = 8.dp,
        scrollOnTouch = true
    ) {
        LaunchedEffect(Unit) { if (!touch) focus.requestFocusAfterFrames() }
        Text(stringResource(R.string.servers_address), color = NuvioTheme.colors.TextSecondary)
        LibraryInput(
            value = address,
            onValueChange = {
                if (address != it && address == saved?.address) {
                    apiKey = ""
                    username = ""
                    password = ""
                }
                address = it
            },
            placeholder = stringResource(R.string.stash_address_hint),
            keyboardType = KeyboardType.Uri,
            imeAction = if (method == StashSignIn.NONE) ImeAction.Done else ImeAction.Next,
            onImeAction = { if (method == StashSignIn.NONE) submit() },
            modifier = Modifier.fillMaxWidth().focusRequester(focus)
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StashSignIn.entries.forEach { option ->
                LibraryChoice(stringResource(option.label), option == method, {
                    if (!busy) {
                        method = option
                        error = null
                    }
                })
            }
        }
        if (method == StashSignIn.PASSWORD) {
            LibraryInput(
                value = username, onValueChange = { username = it },
                placeholder = stringResource(R.string.servers_username),
                imeAction = ImeAction.Next, modifier = Modifier.fillMaxWidth()
            )
        }
        if (method != StashSignIn.NONE) {
            val useKey = method == StashSignIn.KEY
            LibraryInput(
                value = if (useKey) apiKey else password,
                onValueChange = { if (useKey) apiKey = it else password = it },
                placeholder = stringResource(if (useKey) R.string.stash_key_hint else R.string.servers_password),
                keyboardType = KeyboardType.Password,
                isPassword = true,
                onImeAction = { submit() },
                modifier = Modifier.fillMaxWidth()
            )
        }
        error?.let { Text(stringResource(it), color = NuvioTheme.colors.Error) }
        SettingsDialogActionRow {
            if (saved != null) {
                SettingsDialogActionButton(stringResource(R.string.servers_remove), { confirmRemove = true }, enabled = !busy)
            }
            SettingsDialogActionButton(stringResource(R.string.action_cancel), { state.editing = false }, enabled = !busy)
            SettingsDialogActionButton(
                stringResource(if (busy) R.string.servers_connecting else R.string.servers_connect),
                { submit() }, primary = true, enabled = !busy && ready
            )
        }
    }
    if (confirmRemove) {
        NuvioDialog(
            onDismiss = { confirmRemove = false },
            title = stringResource(R.string.servers_remove_confirm_title),
            subtitle = stringResource(R.string.stash_forget)
        ) {
            SettingsDialogActionRow {
                SettingsDialogActionButton(stringResource(R.string.action_cancel), { confirmRemove = false })
                SettingsDialogActionButton(stringResource(R.string.servers_remove), {
                    confirmRemove = false
                    submit(remove = true)
                })
            }
        }
    }
}
