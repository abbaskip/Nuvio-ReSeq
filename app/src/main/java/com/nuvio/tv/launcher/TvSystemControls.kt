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
import kotlinx.coroutines.launch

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
internal fun NavigationSetup(repair: Boolean = false, close: () -> Unit) {
    val c = LocalContext.current
    val connected by TvKeys.connected.collectAsStateWithLifecycle()
    var restricted by remember { mutableStateOf(c.isRestricted()) }
    var useLocalSetup by remember { mutableStateOf(false) }
    LifecycleResumeEffect(c) {
        restricted = c.isRestricted()
        onPauseOrDispose {}
    }
    if (useLocalSetup) {
        LocalNavigationSetup { allowed ->
            useLocalSetup = false
            restricted = c.isRestricted()
            if (allowed) c.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        }
        return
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
                if (BuildConfig.FLAVOR == "full" && Build.VERSION.SDK_INT >= 33 &&
                    c.packageName == "io.github.abbaskip.nuvioreseq"
                ) {
                    TextButton({ useLocalSetup = true }) { Text("Allow from this TV") }
                }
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

internal fun needsHomeRepair(home: Boolean, overrideRequested: Boolean, dismissed: Boolean,
    resolvesToReSeq: Boolean, serviceEnabled: Boolean): Boolean =
    home && overrideRequested && !dismissed && !resolvesToReSeq && !serviceEnabled

/** Only the owner who opted into the override gets a repair prompt. Do not interrupt
 * loading, playback, other profiles or an already enabled service that is still binding. */
@Composable
internal fun HomeOverrideRecovery() {
    val context = LocalContext.current
    val connected by TvKeys.connected.collectAsStateWithLifecycle()
    var show by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(context, connected) {
        val check = if (connected) null else scope.launch {
            show = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val home = context.flag("home")
                val requested = context.flag("override")
                val dismissed = context.flag(HOME_REPAIR_DISMISSED)
                if (!home || !requested || dismissed) return@withContext false
                val service = android.content.ComponentName(context, TvKeys::class.java)
                // Do not mistake an inaccessible list or a slow connection for revoked consent.
                val enabled = try {
                    Settings.Secure.getString(context.contentResolver,
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':')
                        .any { android.content.ComponentName.unflattenFromString(it) == service }
                } catch (_: SecurityException) {
                    return@withContext false
                }
                needsHomeRepair(home, requested, dismissed, HomeMode.current(context) == context.packageName, enabled)
            }
        }
        onPauseOrDispose {
            check?.cancel()
            show = false
        }
    }
    if (show && !connected) NavigationSetup(repair = true) {
        show = false
        if (TvKeys.active == null) context.flagSet(HOME_REPAIR_DISMISSED, true)
    }
}
