package com.nuvio.tv.ui.screens.search

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.LocalTouchSettings
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Text
import com.nuvio.tv.core.gemini.GeminiDiscovery
import com.nuvio.tv.core.gemini.GeminiAccount
import com.nuvio.tv.data.repository.DiscoveryException
import com.nuvio.tv.data.repository.DiscoveryFailure
import com.nuvio.tv.livetv.sports.SportsGeminiKeyDialog
import com.nuvio.tv.ui.components.NuvioDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

@Composable
internal fun GeminiPrompt(
    title: String, description: String, example: String, onDismiss: () -> Unit,
    service: GeminiDiscovery = hiltViewModel(), panelBrush: Brush? = null,
    accentColor: androidx.compose.ui.graphics.Color? = null, options: @Composable () -> Unit = {},
    onConfigureTmdb: (() -> Unit)? = null,
    submit: suspend (GeminiDiscovery, String, Int) -> Unit
) {
    val touch = LocalTouchSettings.current
    val owner = remember { service.profile.value }
    val active by service.profile.collectAsState()
    if (owner != active) {
        LaunchedEffect(active) { onDismiss() }
        return
    }
    val revision by service.keyChanges.collectAsState()
    val configured = remember(owner, revision) { service.settings.configured() }
    val missingTmdbKey = if (onConfigureTmdb != null) {
        val tmdbRevision by service.tmdbKeyChanges.collectAsState()
        remember(owner, tmdbRevision) { !service.hasTmdbKey(owner) }
    } else false
    var keyDialog by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val speech = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK && owner == service.profile.value) {
            result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()?.let { question = it.take(500) }
        }
    }

    if (keyDialog) {
        if (touch) {
            NuvioDialog(title = "Gemini API key", scrollOnTouch = true, onDismiss = { keyDialog = false }) {
                TouchGeminiKeyEditor(service.settings) { keyDialog = false }
            }
        } else SportsGeminiKeyDialog(service.settings) { keyDialog = false }
        return
    }
    val colors = NuvioTheme.colors
    val accent = accentColor ?: colors.MutedAccent
    NuvioDialog(title = title, subtitle = description, onDismiss = onDismiss, width = 560.dp, scrollOnTouch = true,
        containerBrush = panelBrush ?: Brush.linearGradient(listOf(colors.TintedPanel, colors.BackgroundElevated)), containerBorderColor = accent.copy(alpha = .55f)) {
        if (!configured) {
            DiscoveryButton("Set Gemini API key", primary = true, onClick = { keyDialog = true })
        } else if (missingTmdbKey && onConfigureTmdb != null) {
            Text("Add a TMDB API key for this profile to look up the titles Gemini suggests.", color = colors.TextPrimary)
            DiscoveryButton("Set TMDB API key", primary = true) {
                onDismiss()
                onConfigureTmdb()
            }
        } else if (busy) {
            Text("Finding a match…")
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(question, { question = it.take(500) }, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text(example, color = colors.TextSecondary) },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = colors.TextPrimary, unfocusedTextColor = colors.TextPrimary,
                        cursorColor = accent, focusedBorderColor = accent, unfocusedBorderColor = colors.Border))
                val speak = {
                    val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    try { speech.launch(intent) }
                    catch (_: android.content.ActivityNotFoundException) { error = "Voice input is unavailable. Enter your request using the keyboard." }
                }
                if (touch) {
                    androidx.compose.material3.IconButton(onClick = speak) {
                        androidx.compose.material3.Icon(Icons.Default.Mic, "Speak", tint = accent)
                    }
                } else androidx.tv.material3.Button(onClick = speak) { Icon(Icons.Default.Mic, "Speak", tint = accent) }
            }
            options()
            error?.let { Text(it) }
            DiscoveryButton(if (title.startsWith("Pick")) "Pick me a flick!" else if (title.contains("mix", true)) "Find my shows" else "Find matches", primary = true, primaryColor = accent, enabled = question.isNotBlank(), onClick = {
                if (!busy) {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            submit(service, question.trim(), owner)
                            onDismiss()
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (failure: IOException) {
                            error = when (failure) {
                                is java.net.UnknownHostException, is java.net.ConnectException ->
                                    "Could not reach Gemini. Check your connection and try again."
                                else -> failure.localizedMessage ?: "Request failed. Try again."
                            }
                        }
                        catch (failure: DiscoveryException) {
                            error = when (failure.failure) {
                                DiscoveryFailure.CONFIGURATION -> "Check your TMDB key in Settings to search the catalog."
                                DiscoveryFailure.RATE_LIMIT -> "TMDB is receiving too many requests. Try again shortly."
                                DiscoveryFailure.NETWORK -> "Could not reach the movie catalog. Try again."
                            }
                        }
                        catch (_: Exception) { error = "Could not read Gemini’s answer. Edit your request or try again." }
                        finally { busy = false }
                    }
                }
            })
        }
        DiscoveryButton("Cancel", onClick = onDismiss)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TouchGeminiKeyEditor(account: GeminiAccount = hiltViewModel<GeminiDiscovery>().settings, onDone: () -> Unit) {
    val active by account.activeProfile.collectAsState()
    val revision by account.revisions.collectAsState()
    val configured = remember(active, revision) { account.configured() }
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var value by remember(active) { mutableStateOf("") }
    var busy by remember(active) { mutableStateOf(false) }
    var message by remember(active) { mutableStateOf<String?>(null) }

    fun save(key: String?) {
        if (busy) return
        busy = true
        val owner = active
        scope.launch {
            try {
                account.save(key, owner)
                value = ""
                if (key == null) message = "Key removed." else onDone()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = "Unable to save the key on this device."
            } finally {
                busy = false
            }
        }
    }

    androidx.compose.material3.Text(
        if (configured) "A key is saved for this profile." else "No key saved for this profile."
    )
    androidx.compose.material3.Text("Use your Gemini key for Flick Pick, Advanced Discover, and Sports Hub.")
    androidx.compose.material3.TextButton(onClick = { uri.openUri("https://aistudio.google.com/apikey") }) {
        androidx.compose.material3.Text("Get a key in Google AI Studio")
    }
    OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), enabled = !busy,
        label = { androidx.compose.material3.Text("Gemini API key") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation())
    message?.let { androidx.compose.material3.Text(it) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DiscoveryButton("Save key", primary = true, enabled = value.isNotBlank() && !busy) { save(value.trim()) }
        if (configured) DiscoveryButton("Remove key", enabled = !busy) { save(null) }
        DiscoveryButton("Done", enabled = !busy, onClick = onDone)
    }
}
