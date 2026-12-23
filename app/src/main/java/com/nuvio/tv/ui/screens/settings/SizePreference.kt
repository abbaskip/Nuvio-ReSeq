package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.LocalTouchSettings

private val sizePresets = listOf(60, 75, 90, 100, 110, 125)

@Composable
internal fun SizePreference(title: String, subtitle: String, percent: Int, save: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    SettingsActionRow(title, subtitle, value = "$percent%", onClick = { open = true })
    if (!open) return

    var custom by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableIntStateOf(percent.coerceIn(60, 125)) }
    fun select(value: Int) {
        if (value != percent) save(value)
        open = false
    }
    fun adjust(delta: Int) {
        draft = (draft + delta).coerceIn(60, 125)
    }
    val customTitle = stringResource(R.string.layout_custom_size)
    NuvioDialog(
        onDismiss = { if (custom) custom = false else open = false },
        title = if (custom) "$title · $draft%" else title,
        subtitle = if (custom) stringResource(R.string.layout_custom_size_hint) else subtitle,
        width = 400.dp
    ) {
        val focus = remember(custom) { FocusRequester() }
        val touch = LocalTouchSettings.current
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (custom) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingsDialogActionButton("-1%", { adjust(-1) }, modifier = Modifier.weight(1f))
                    SettingsDialogActionButton("+1%", { adjust(1) }, modifier = Modifier.weight(1f))
                }
                SettingsDialogActionButton(
                    stringResource(R.string.action_save), { select(draft) }, primary = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { event ->
                        when (event.key) {
                            Key.DirectionLeft, Key.DirectionRight -> {
                                if (event.type == KeyEventType.KeyDown) {
                                    adjust(if (event.key == Key.DirectionLeft) -1 else 1)
                                }
                                true
                            }
                            else -> false
                        }
                    }
                )
                SettingsDialogActionButton(stringResource(R.string.action_cancel), { open = false },
                    modifier = Modifier.fillMaxWidth())
            } else {
                sizePresets.forEach { value ->
                    val selected = value == percent
                    SettingsDialogActionButton(
                        if (selected) "✓  $value%" else "$value%", { select(value) },
                        modifier = Modifier.fillMaxWidth().then(if (selected) Modifier.focusRequester(focus) else Modifier)
                    )
                }
                val selected = percent !in sizePresets
                SettingsDialogActionButton(
                    if (selected) "✓  $customTitle · $percent%" else customTitle,
                    { draft = percent.coerceIn(60, 125); custom = true },
                    modifier = Modifier.fillMaxWidth().then(if (selected) Modifier.focusRequester(focus) else Modifier)
                )
            }
        }
        LaunchedEffect(focus) { if (!touch) focus.requestFocus() }
    }
}
