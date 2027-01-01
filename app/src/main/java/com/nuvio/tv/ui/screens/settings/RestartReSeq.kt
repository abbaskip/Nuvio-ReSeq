package com.nuvio.tv.ui.screens.settings

import android.content.ComponentName
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.LocalTouchSettings

// A fresh task rebuilds the activity and its ViewModels. Keep Android's bound TV
// services running and never replay the previous deep link or playback extras.
internal fun restartTaskIntent(entry: ComponentName, mobile: Boolean): Intent =
    Intent(Intent.ACTION_MAIN).apply {
        component = entry
        addCategory(if (mobile) Intent.CATEGORY_LAUNCHER else Intent.CATEGORY_LEANBACK_LAUNCHER)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
    }

@Composable
internal fun RestartReSeqRow() {
    val activity = LocalActivity.current ?: return
    val touch = LocalTouchSettings.current
    var confirm by remember { mutableStateOf(false) }
    SettingsActionRow(
        title = stringResource(R.string.restart_reseq),
        subtitle = stringResource(R.string.restart_reseq_summary),
        trailingIcon = Icons.Default.RestartAlt,
        onClick = { confirm = true }
    )
    if (!confirm) return
    val cancel = remember { FocusRequester() }
    NuvioDialog(
        onDismiss = { confirm = false },
        title = stringResource(R.string.restart_reseq_question),
        subtitle = stringResource(R.string.restart_reseq_message),
        suppressFirstKeyUp = false
    ) {
        if (!touch) LaunchedEffect(Unit) { cancel.requestFocusAfterFrames() }
        SettingsDialogActionRow {
            SettingsDialogActionButton(stringResource(R.string.action_cancel), { confirm = false },
                modifier = Modifier.focusRequester(cancel))
            SettingsDialogActionButton(stringResource(R.string.restart_reseq), primary = true, onClick = {
                confirm = false
                val mobile = BuildConfig.FLAVOR == "mobile"
                val launcher = if (mobile) activity.packageManager.getLaunchIntentForPackage(activity.packageName)
                    else activity.packageManager.getLeanbackLaunchIntentForPackage(activity.packageName)
                val entry = launcher?.component ?: activity.componentName
                runCatching { activity.startActivity(restartTaskIntent(entry, mobile)) }
                    .onFailure { Toast.makeText(activity, R.string.restart_reseq_failed, Toast.LENGTH_LONG).show() }
            })
        }
    }
}
