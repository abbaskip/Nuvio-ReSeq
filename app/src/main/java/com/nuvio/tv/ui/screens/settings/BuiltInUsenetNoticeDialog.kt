package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.dialogPageScroll
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme

/** Shown before built-in Usenet is first turned on in a profile: where it connects, and what that means. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun BuiltInUsenetNoticeDialog(onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    // At its own width (the platform default is narrower) the notice fits a TV screen. With a large system text size
    // it can still be taller than the dialog: it then scrolls in its own area, so the buttons always stay on screen.
    NuvioDialog(title = stringResource(R.string.usenet_title), onDismiss = onDismiss,
        usePlatformDefaultWidth = false) {
        val scroll = rememberScrollState()
        // The focus stays on the buttons, which sit in one row: up and down scroll the notice while there is more
        // to read. A focusable notice would open scrolled away from its start (TV scrolls a focused item to a pivot).
        Column(Modifier.weight(1f, fill = false).dialogPageScroll(scroll), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)) {
            Text(text = stringResource(R.string.usenet_notice_body), style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary, modifier = Modifier.weight(1f, fill = false).verticalScroll(scroll))
            SettingsDialogActionRow {
                SettingsDialogActionButton(text = stringResource(R.string.action_cancel), onClick = onDismiss)
                SettingsDialogActionButton(text = stringResource(R.string.usenet_notice_turn_on), primary = true, onClick = onTurnOn)
            }
        }
    }
}
