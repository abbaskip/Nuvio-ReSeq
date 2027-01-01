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
import com.nuvio.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val GOOGLE_HOME_TILE = "google_home_panel"
internal const val GOOGLE_HOME_HINT = "Open Google TV quick settings, then select the Google Home tile."

internal const val GOOGLE_TV_LAUNCHER = "com.google.android.apps.tv.launcherx"

internal fun Context.hasGoogleTvDashboard(): Boolean = runCatching {
    packageManager.getApplicationInfo(GOOGLE_TV_LAUNCHER, 0).enabled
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
internal fun NavigationSetup(repair: Boolean = false, close: () -> Unit) {
    val c = LocalContext.current
    if (BuildConfig.FLAVOR == "full" && c.packageName == "io.github.abbaskip.nuvioreseq") {
        LocalNavigationSetup(repair, close)
        return
    }
    val connected by TvKeys.connected.collectAsStateWithLifecycle()
    var restricted by remember { mutableStateOf(c.isRestricted()) }
    LifecycleResumeEffect(c) {
        restricted = c.isRestricted()
        onPauseOrDispose {}
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (repair) "Restore ReSeq Home" else "ReSeq TV navigation") },
        text = { Column {
            Text(when {
                connected -> "Connected. Home override and phone navigation have separate switches."
                restricted -> "Android blocked Accessibility. Only allow restricted settings if you trust this copy of ReSeq."
                repair -> "Your Home override is on, but ReSeq TV navigation is off in Android. Enable it in Accessibility to restore the Home button and startup redirect."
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

internal const val HOME_REPAIR_DISMISSED = "home_repair_dismissed"

internal enum class HomeRepair { Enable, Reconnect }

internal fun homeRepair(c: Context): HomeRepair? {
    if (!c.flag("home") || !c.flag("override") || c.flag("restore") || c.flag(HOME_REPAIR_DISMISSED) ||
        TvKeys.active != null || HomeMode.current(c) == c.packageName) return null
    return when (HomeMode.navigationEnabled(c)) {
        true -> HomeRepair.Reconnect
        false -> HomeRepair.Enable
        null -> null // Android did not allow us to inspect the setting.
    }
}

// An enabled service may still be binding after replacement. If Android removed
// the grant on Force Stop, waiting for that callback won't bring it back.
internal suspend fun pendingHomeRepair(check: () -> HomeRepair?): HomeRepair? {
    when (check()) {
        null -> return null
        HomeRepair.Enable -> return HomeRepair.Enable
        HomeRepair.Reconnect -> delay(10_000)
    }
    return check()
}

/** Called only on the owner's idle TV Home screen. */
@Composable
internal fun HomeOverrideRecovery() {
    val context = LocalContext.current
    val connected by TvKeys.connected.collectAsStateWithLifecycle()
    var repair by remember { mutableStateOf<HomeRepair?>(null) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(context, connected) {
        val check = if (connected) null else scope.launch {
            repair = withContext(Dispatchers.IO) { pendingHomeRepair { homeRepair(context) } }
        }
        onPauseOrDispose {
            check?.cancel()
            repair = null
        }
    }
    fun dismiss() {
        repair = null
        if (TvKeys.active == null) context.flagSet(HOME_REPAIR_DISMISSED, true)
    }
    if (!connected && repair != null) {
        var setup by remember { mutableStateOf(false) }
        if (setup) NavigationSetup(repair = true, close = { setup = false })
        else AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text("Restore ReSeq Home") },
            text = { Text(if (repair == HomeRepair.Enable)
                "Android turned off ReSeq TV navigation. In Accessibility, turn it on to make the Home button open ReSeq again."
                else "Android still shows ReSeq TV navigation as enabled, but it hasn’t connected. In Accessibility, turn ReSeq TV navigation off and back on, then press Home.") },
            confirmButton = {
                TextButton({ context.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }) {
                    Text("Open Accessibility")
                }
            },
            dismissButton = {
                androidx.compose.foundation.layout.Row {
                    TextButton(::dismiss) { Text("Dismiss") }
                    if (repair == HomeRepair.Enable) TextButton({ setup = true }) { Text("More options") }
                }
            }
        )
    }
}
