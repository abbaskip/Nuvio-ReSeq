package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.core.sync.ReSeqCloudSync
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
internal class ReSeqCloudViewModel @Inject constructor(val cloud: ReSeqCloudSync) : ViewModel()

private enum class CloudAction(val title: String, val message: String, val label: String) {
    ENABLE("Enable ReSeq Cloud?",
        "Sync all matching profiles’ TVDB, TMDB, AI, Usenet and Tvheadend credentials, playlists (including Xtream), guides, source order and playback setup. Your Nuvio server and anyone with sync access can read them. Google Drive stays separate.",
        "Enable"),
    DEVICE("Replace the cloud copy?", "Use this device’s setup for all profiles. Other devices may receive these changes.", "Replace"),
    CLOUD("Replace this device’s setup?", "Restore all synced fields from Nuvio. Local changes to these fields will be lost.", "Restore")
}

@Composable
internal fun ReSeqCloudSettings(viewModel: ReSeqCloudViewModel = hiltViewModel()) {
    val cloud = viewModel.cloud
    val state by cloud.state.collectAsStateWithLifecycle()
    var dialog by remember(state.available, state.enabled) { mutableStateOf<CloudAction?>(null) }
    Column {
        SettingsActionRow(
            if (state.enabled) "ReSeq Cloud · Sync now" else "Enable ReSeq Cloud",
            state.message, enabled = state.available && !state.busy,
            onClick = { if (state.enabled) cloud.syncNow() else dialog = CloudAction.ENABLE }
        )
        if (state.conflict) {
            SettingsActionRow("Keep this device’s setup", onClick = { dialog = CloudAction.DEVICE })
            SettingsActionRow("Keep the cloud setup", onClick = { dialog = CloudAction.CLOUD })
        }
        if (state.enabled) SettingsActionRow("Turn off ReSeq Cloud",
            "Stop syncing here. The saved copy stays in Nuvio.", enabled = !state.busy, onClick = cloud::disable)
    }
    dialog?.let { action ->
        ConfirmDeleteDialog(action.title, action.message, onDismiss = { dialog = null }, onConfirm = {
            dialog = null
            when (action) {
                CloudAction.ENABLE -> cloud.enable()
                CloudAction.DEVICE -> cloud.useDevice()
                CloudAction.CLOUD -> cloud.useCloud()
            }
        }, confirmLabel = action.label)
    }
}
