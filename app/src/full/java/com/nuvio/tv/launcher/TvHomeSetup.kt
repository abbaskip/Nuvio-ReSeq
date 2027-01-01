package com.nuvio.tv.launcher

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nuvio.tv.core.profile.ProfileManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Receives explicit setup requests from the authorised ADB shell. */
@AndroidEntryPoint
class TvHomeSetup : BroadcastReceiver() {
    @Inject lateinit var profiles: ProfileManager

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (!isOrderedBroadcast) return
        if (action == NAVIGATION_STATUS) {
            resultData = if (TvKeys.connected.value) CONNECTED else DISCONNECTED
            resultCode = Activity.RESULT_OK
            return
        }
        if (action !in setOf(CHECK, ENABLE, OVERRIDE)) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                when (withTimeoutOrNull(3_000) { profiles.currentPersistedActiveProfileId() }) {
                    1 -> {
                        when (action) {
                            CHECK -> when {
                                !context.flag(NOTIFICATION_PILL, true) -> pending.resultData = PILL_HIDDEN
                                context.flag("home") -> pending.resultData = HOME_ACTIVE
                            }
                            ENABLE -> HomeMode.enable(context, 1)
                            OVERRIDE -> context.flagSet("override", true)
                        }
                        pending.resultCode = Activity.RESULT_OK
                    }
                    null -> Unit
                    else -> pending.resultCode = 1
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        internal const val PILL_HIDDEN = "RESEQ_PILL_HIDDEN"
        internal const val HOME_ACTIVE = "RESEQ_HOME_ACTIVE"
        internal const val NAVIGATION_STATUS = "com.nuvio.tv.action.TV_NAVIGATION_STATUS"
        internal const val CONNECTED = "RESEQ_CONNECTED"
        internal const val DISCONNECTED = "RESEQ_DISCONNECTED"
        internal const val CHECK = "com.nuvio.tv.action.CHECK_TV_HOME_SETUP"
        internal const val ENABLE = "com.nuvio.tv.action.ENABLE_TV_HOME"
        internal const val OVERRIDE = "com.nuvio.tv.action.ENABLE_TV_HOME_OVERRIDE"
    }
}
