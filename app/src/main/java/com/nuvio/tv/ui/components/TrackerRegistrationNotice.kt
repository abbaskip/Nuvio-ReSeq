package com.nuvio.tv.ui.components

import android.app.AlertDialog
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.mdblist.MdbListAuthStore
import com.nuvio.tv.data.simkl.AndroidSimklAuthStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R

internal fun needsTrackerRegistrationNotice(version: String, acknowledged: Boolean): Boolean =
    !acknowledged && (version == "1.0.0-rc.6" || version == "0.1.0-beta.3.4")

class TrackerRegistrationHistory @Inject constructor(
    private val trakt: TraktAuthDataStore,
    private val simkl: AndroidSimklAuthStorage,
    private val mdbList: MdbListAuthStore
) {
    suspend fun wasConnected(profileId: Int): Boolean =
        trakt.hadPreviousRegistration(profileId) || simkl.hadPreviousRegistration(profileId) ||
            mdbList.hadPreviousRegistration(profileId)
}

@Composable
fun TrackerRegistrationNotice(profileId: Int, history: dagger.Lazy<TrackerRegistrationHistory>) = key(profileId) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("release_notices", Context.MODE_PRIVATE) }
    val seenKey = "rc6_tracker_registrations_checked.p$profileId"
    val eligible by produceState(false, context, profileId) {
        try {
            value = withContext(Dispatchers.IO) {
                if (!needsTrackerRegistrationNotice(BuildConfig.VERSION_NAME, prefs.getBoolean(seenKey, false))) {
                    false
                } else {
                    val connected = history.get().wasConnected(profileId)
                    if (!connected) prefs.edit().putBoolean(seenKey, true).apply()
                    connected
                }
            }
        } catch (e: java.io.IOException) {
            android.util.Log.w("TrackerRegistration", "Tracker history is temporarily unavailable")
        }
    }
    DisposableEffect(context, eligible) {
        val dialog = if (eligible && !prefs.getBoolean(seenKey, false)) {
            AlertDialog.Builder(context)
                .setMessage(R.string.rc6_tracker_registration_notice)
                .setPositiveButton(android.R.string.ok, null)
                .show()
                .also { prefs.edit().putBoolean(seenKey, true).apply() }
        } else null
        onDispose { dialog?.dismiss() }
    }
}
