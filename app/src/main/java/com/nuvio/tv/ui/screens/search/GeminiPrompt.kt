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
import com.nuvio.tv.core.gemini.AiProvider
import com.nuvio.tv.core.gemini.AiAccount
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
            NuvioDialog(title = "AI provider and key", scrollOnTouch = true, onDismiss = { keyDialog = false }) {
                AiKeyEditor(service.settings) { keyDialog = false }
            }
        } else SportsGeminiKeyDialog(service.settings) { keyDialog = false }
        return
    }
    val colors = NuvioTheme.colors
    val accent = accentColor ?: colors.MutedAccent
    NuvioDialog(title = title, subtitle = description, onDismiss = onDismiss, width = 560.dp, scrollOnTouch = true,
        containerBrush = panelBrush ?: Brush.linearGradient(listOf(colors.TintedPanel, colors.BackgroundElevated)), containerBorderColor = accent.copy(alpha = .55f)) {
        if (!configured) {
            DiscoveryButton("Set up AI provider", primary = true, onClick = { keyDialog = true })
        } else if (missingTmdbKey && onConfigureTmdb != null) {
            Text("Add a TMDB API key for this profile to look up the suggested titles.", color = colors.TextPrimary)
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
                                    "Could not reach the AI provider. Check your connection and try again."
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
                        catch (failure: Exception) {
                            android.util.Log.w("AdvancedDiscover", "Request failed: ${failure.javaClass.simpleName}")
                            error = "Could not finish the AI search. Please try again."
                        }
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
internal fun AiKeyEditor(account: AiAccount = hiltViewModel<GeminiDiscovery>().settings, onDone: () -> Unit) {
    val active by account.activeProfile.collectAsState()
    val revision by account.revisions.collectAsState()
    val current = remember(active, revision) { account.provider(active) }
    var provider by remember(active, current) { mutableStateOf(current) }
    val configured = remember(active, revision, provider) { account.hasKey(active, provider) }
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var value by remember(active, provider) { mutableStateOf("") }
    var busy by remember(active) { mutableStateOf(false) }
    var message by remember(active, provider) { mutableStateOf<String?>(null) }

    fun save(remove: Boolean) {
        if (busy) return
        busy = true
        val owner = active
        val choice = provider
        val key = value.trim()
        scope.launch {
            try {
                account.configure(owner, choice, key, remove)
                value = ""
                if (remove) message = "Key removed." else onDone()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = "Unable to save the provider settings on this device."
            } finally {
                busy = false
            }
        }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AiProvider.entries.forEach { choice ->
            DiscoveryButton(choice.label, primary = choice == provider, enabled = !busy) { provider = choice }
        }
    }
    Text("Discovery, Flick Pick, TV Mix and Sports Hub use the selected provider’s API allowance.",
        color = NuvioTheme.colors.TextSecondary)
    OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), enabled = !busy,
        label = { Text("${provider.label} API key", color = NuvioTheme.colors.TextSecondary) }, singleLine = true,
        placeholder = { if (configured) Text("Key saved", color = NuvioTheme.colors.TextSecondary) },
        visualTransformation = PasswordVisualTransformation())
    message?.let { Text(it, color = NuvioTheme.colors.TextPrimary) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DiscoveryButton("Use ${provider.label}", primary = true, enabled = (configured || value.isNotBlank()) && !busy) { save(false) }
        if (configured) DiscoveryButton("Remove key", enabled = !busy) { save(true) }
        if (LocalTouchSettings.current) DiscoveryButton("Get API key", enabled = !busy) { uri.openUri(provider.keyUrl) }
        DiscoveryButton("Done", enabled = !busy, onClick = onDone)
    }
}
