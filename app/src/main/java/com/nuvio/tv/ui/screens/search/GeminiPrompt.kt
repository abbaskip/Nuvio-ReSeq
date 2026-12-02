package com.nuvio.tv.ui.screens.search

import androidx.compose.runtime.*
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Button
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
    service: GeminiDiscovery = hiltViewModel(),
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
    NuvioDialog(title = title, subtitle = description, onDismiss = onDismiss) {
        if (!configured) {
            Button(onClick = { keyDialog = true }) { Text("Set Gemini API key") }
        } else if (busy) {
            Text("Finding a match…")
        } else {
            DiscoveryField("In your own words", question, placeholder = example) { question = it.take(500) }
            Button(onClick = {
                val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                try { speech.launch(intent) }
                catch (_: android.content.ActivityNotFoundException) { error = "Voice input is unavailable. Enter your request using the keyboard." }
            }) { Text("Speak") }
            error?.let { Text(it) }
            Button(enabled = question.isNotBlank(), onClick = {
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
            }) { Text("Ask Gemini") }
        }
        Button(onClick = onDismiss) { Text("Cancel") }
    }
}
