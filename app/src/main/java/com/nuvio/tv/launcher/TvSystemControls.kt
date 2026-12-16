package com.nuvio.tv.launcher

import android.accessibilityservice.AccessibilityService
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal const val GOOGLE_HOME_TILE = "google_home_panel"
internal const val GOOGLE_HOME_HINT = "Open Google TV quick settings, then select the Google Home tile."

internal fun Context.hasGoogleTvDashboard(): Boolean = runCatching {
    packageManager.getApplicationInfo("com.google.android.apps.tv.launcherx", 0).enabled
}.getOrDefault(false)

// On Google TV the notification panel is the dashboard. The launcher activity itself
// requires STATUS_BAR_SERVICE. Keep both requests on the public Accessibility API.
internal fun openTvDashboard(perform: (Int) -> Boolean): Boolean =
    perform(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) ||
        perform(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)

private fun Context.isRestricted(): Boolean {
    if (Build.VERSION.SDK_INT < 33) return false
    return runCatching {
        val mode = getSystemService(AppOpsManager::class.java)?.unsafeCheckOpNoThrow(
            "android:access_restricted_settings", Process.myUid(), packageName)
        mode == AppOpsManager.MODE_ERRORED || mode == AppOpsManager.MODE_IGNORED
    }.getOrDefault(false)
}

@Composable
internal fun rememberGoogleHomeAction(): () -> Unit {
    val c = LocalContext.current
    var setup by remember { mutableStateOf(false) }
    if (setup) NavigationSetup { setup = false }
    return remember(c) {
        {
            val service = TvKeys.active
            if (service == null) setup = true
            else if (!service.openDashboard()) {
                Toast.makeText(c, "Use the remote’s quick settings button, then choose Google Home.", Toast.LENGTH_LONG).show()
            }
            Unit
        }
    }
}

@Composable
internal fun NavigationSetup(close: () -> Unit) {
    val c = LocalContext.current
    val connected by TvKeys.connected.collectAsStateWithLifecycle()
    var restricted by remember { mutableStateOf(c.isRestricted()) }
    LifecycleResumeEffect(c) {
        restricted = c.isRestricted()
        onPauseOrDispose {}
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("ReSeq TV navigation") },
        text = { Column {
            Text(when {
                connected -> "Connected. Home override and phone navigation have separate switches."
                restricted -> "Android blocked Accessibility. Only allow restricted settings if you trust this copy of ReSeq."
                else -> "Enable ReSeq TV navigation in Accessibility to open quick settings or use optional Home and remote controls. It cannot read screen contents."
            })
            if (!connected) {
                Text("If the switch turns off, open ReSeq app info. Under More, choose Allow restricted settings if available. Then retry Accessibility.")
                Text("If the option is missing, see the TV owner setup guide. Managed TVs may need administrator approval.")
                TextButton({
                    val info = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null))
                    if (!c.openTv(info)) c.tvSettings(Settings.ACTION_APPLICATION_SETTINGS)
                }) { Text("ReSeq app info") }
            }
        } },
        confirmButton = {
            if (!connected) TextButton({ c.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }) { Text("Open Accessibility") }
            else TextButton(close) { Text("Done") }
        },
        dismissButton = { if (!connected) TextButton(close) { Text("Close") } }
    )
}
