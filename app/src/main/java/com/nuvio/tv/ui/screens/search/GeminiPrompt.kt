package com.nuvio.tv.ui.screens.search

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import com.nuvio.tv.ui.theme.NuvioTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Text
import com.nuvio.tv.core.gemini.GeminiDiscovery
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
    submit: suspend (GeminiDiscovery, String, Int) -> Unit
) {
    val owner = remember { service.profile.value }
    val active by service.profile.collectAsState()
    if (owner != active) {
        LaunchedEffect(active) { onDismiss() }
        return
    }
    val revision by service.keyChanges.collectAsState()
    val configured = remember(owner, revision) { service.settings.configured() }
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
        SportsGeminiKeyDialog(service.settings) { keyDialog = false }
        return
    }
    val colors = NuvioTheme.colors
    val accent = accentColor ?: colors.MutedAccent
    NuvioDialog(title = title, subtitle = description, onDismiss = onDismiss, width = 560.dp,
        containerBrush = panelBrush ?: Brush.linearGradient(listOf(colors.TintedPanel, colors.BackgroundElevated)), containerBorderColor = accent.copy(alpha = .55f)) {
        if (!configured) {
            DiscoveryButton("Set Gemini API key", primary = true, onClick = { keyDialog = true })
        } else if (busy) {
            Text("Finding a match…")
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(question, { question = it.take(500) }, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text(example, color = colors.TextSecondary) },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = colors.TextPrimary, unfocusedTextColor = colors.TextPrimary,
                        cursorColor = accent, focusedBorderColor = accent, unfocusedBorderColor = colors.Border))
                androidx.tv.material3.Button(onClick = {
                val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                try { speech.launch(intent) }
                catch (_: android.content.ActivityNotFoundException) { error = "Voice input is unavailable. Enter your request using the keyboard." }
                }) { Icon(Icons.Default.Mic, "Speak", tint = accent) }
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
                        catch (failure: IOException) { error = failure.localizedMessage ?: "Request failed. Try again." }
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
